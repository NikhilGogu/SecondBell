import { CARDS } from "./cards";
import { MAX_REQUEST_BYTES, parseDeskRequest, validateDesk, type Desk } from "./desk";
import { sha256Hex } from "./hash";
import type { DeskProvider } from "./provider";
import type { Reservation } from "./quota";

const DESK_PATH = "/v1/desk";
const NO_STORE = { "Cache-Control": "no-store" };

/** The quota ledger as the Worker reaches it: one atomic reservation before each provider call. */
export interface QuotaGate {
  reserve(client: string): Promise<Reservation>;
  release(leaseId: string): Promise<void>;
}

/** What a Live request needs. It is built only once the kill switch reads on. */
export interface LiveRelay {
  provider: DeskProvider;
  quota: QuotaGate;
  timeoutMs: number;
}

/**
 * Serves `POST /v1/desk` under the frozen contract. `openLive` returns undefined while Live is off
 * and throws when the Live settings are unusable; either way the answer is 503, given before the
 * body is read, a counter is touched or a provider is called.
 */
export async function handleDeskRequest(request: Request, openLive: () => LiveRelay | undefined): Promise<Response> {
  if (new URL(request.url).pathname !== DESK_PATH) return refusal(404, "not_found");
  if (request.method !== "POST") return refusal(405, "method_not_allowed", { Allow: "POST" });

  const live = openOrStayClosed(openLive);
  if (!live) return refusal(503, "live_unavailable");

  const cardId = await readCardId(request);
  if (cardId === undefined) return refusal(400, "bad_request");
  if (!CARDS.has(cardId)) return refusal(404, "unknown_card");

  const reservation = await reserveOrStayClosed(live.quota, await clientKey(request));
  if (!reservation) return refusal(503, "quota_unavailable");
  if (!reservation.granted) return refusal(429, "rate_limited");
  try {
    return await deskFromProvider(live, cardId);
  } finally {
    await releaseLease(live.quota, reservation.leaseId);
  }
}

function openOrStayClosed(openLive: () => LiveRelay | undefined): LiveRelay | undefined {
  try {
    return openLive();
  } catch (error) {
    console.error("Live settings unusable, staying closed:", errorMessage(error));
    return undefined;
  }
}

async function readCardId(request: Request): Promise<string | undefined> {
  const body = await readCapped(request, MAX_REQUEST_BYTES);
  if (body === undefined) return undefined;
  const parsed = parseDeskRequest(body);
  return parsed.ok ? parsed.value : undefined;
}

/** Reads the body up to maxBytes; undefined when the client sends more. */
async function readCapped(request: Request, maxBytes: number): Promise<string | undefined> {
  if (Number(request.headers.get("Content-Length")) > maxBytes) return undefined;
  if (!request.body) return "";
  const bytes = new Uint8Array(maxBytes);
  let length = 0;
  for await (const chunk of request.body) {
    if (length + chunk.byteLength > maxBytes) return undefined;
    bytes.set(chunk, length);
    length += chunk.byteLength;
  }
  return new TextDecoder().decode(bytes.subarray(0, length));
}

/** A pseudonymous key per client address, so the ledger never stores the address itself. */
function clientKey(request: Request): Promise<string> {
  return sha256Hex(request.headers.get("CF-Connecting-IP") ?? "unknown");
}

async function reserveOrStayClosed(quota: QuotaGate, client: string): Promise<Reservation | undefined> {
  try {
    return await quota.reserve(client);
  } catch (error) {
    console.error("Quota ledger unavailable, staying closed:", errorMessage(error));
    return undefined;
  }
}

async function releaseLease(quota: QuotaGate, leaseId: string): Promise<void> {
  try {
    await quota.release(leaseId);
  } catch {
    // The ledger reclaims the lease by itself shortly after the provider deadline.
  }
}

async function deskFromProvider(live: LiveRelay, cardId: string): Promise<Response> {
  let reply: string;
  try {
    reply = await withDeadline(live.timeoutMs, (signal) => live.provider.generate(cardId, signal));
  } catch (error) {
    if (error instanceof DeadlineExceeded) return refusal(504, "provider_timeout");
    console.error("Provider failed:", errorMessage(error));
    return refusal(502, "provider_failed");
  }
  const desk = validateDesk(cardId, reply);
  if (!desk.ok) {
    console.error("Provider reply rejected:", desk.reason);
    return refusal(502, "invalid_reply");
  }
  return deskResponse(desk.value);
}

class DeadlineExceeded extends Error {}

/** Runs the task with an abort signal and stops waiting after `ms`, whether or not the task listens. */
async function withDeadline<T>(ms: number, task: (signal: AbortSignal) => Promise<T>): Promise<T> {
  const controller = new AbortController();
  const deadline = Promise.withResolvers<never>();
  const timer = setTimeout(() => {
    deadline.reject(new DeadlineExceeded());
    controller.abort();
  }, ms);
  try {
    return await Promise.race([task(controller.signal), deadline.promise]);
  } finally {
    clearTimeout(timer);
  }
}

function errorMessage(error: unknown): string {
  return error instanceof Error ? error.message : "unknown error";
}

function deskResponse(desk: Desk): Response {
  return Response.json(desk, { headers: NO_STORE });
}

function refusal(status: number, error: string, headers: Record<string, string> = {}): Response {
  return Response.json({ error }, { status, headers: { ...NO_STORE, ...headers } });
}
