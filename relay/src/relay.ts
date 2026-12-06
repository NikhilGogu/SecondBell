import { readBoundedText } from "./body";
import { CARDS } from "./cards";
import { MAX_REQUEST_BYTES, parseDeskRequest, validateDesk, type Desk } from "./desk";
import { sha256Hex } from "./hash";
import { UnusableAnswer, type AnswerProblem, type DeskProvider } from "./provider";
import type { Reservation } from "./quota";

/** The only route. The relay answers at the root of its origin; no proxy strips a path prefix for it. */
const DESK_PATH = "/v1/desk";
const NO_STORE = { "Cache-Control": "no-store" };
/** JSON's media type, optionally declaring UTF-8, the only encoding JSON allows: bare or quoted on both sides. */
const JSON_MEDIA_TYPE = /^application\/json\s*(?:;\s*charset\s*=\s*(?:"utf-8"|utf-8)\s*)?$/i;

/** Everything the relay ever logs: fixed codes, never text from a request, a reply or an exception. */
type LogEvent =
  | "live_settings_unusable"
  | "quota_unavailable"
  | "provider_timeout"
  | "provider_unreachable"
  | `provider_${AnswerProblem}`
  | "desk_rejected";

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

/** The answer to one provider call, and whether the provider is known to have finished it. */
interface Attempt {
  response: Response;
  finished: boolean;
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
  const attempt = await attemptDesk(live, cardId);
  // After a timeout or an unexplained failure the provider may still be working, so the slot stays
  // taken until the lease expires. That limits relay attempts; it does not prove the provider stopped.
  if (attempt.finished) await releaseLease(live.quota, reservation.leaseId);
  return attempt.response;
}

function openOrStayClosed(openLive: () => LiveRelay | undefined): LiveRelay | undefined {
  try {
    return openLive();
  } catch {
    logEvent("live_settings_unusable");
    return undefined;
  }
}

/**
 * The card ID from a strict `{"v":1,"cardId":"<id>"}` JSON body; undefined for anything else,
 * including a body that fails to arrive.
 */
async function readCardId(request: Request): Promise<string | undefined> {
  if (!JSON_MEDIA_TYPE.test(request.headers.get("Content-Type") ?? "")) return undefined;
  const text = await readBoundedText(request, MAX_REQUEST_BYTES).catch(() => undefined);
  if (text === undefined) return undefined;
  const parsed = parseDeskRequest(text);
  return parsed.ok ? parsed.value : undefined;
}

/** A pseudonymous key per client address, so the ledger never stores the address itself. */
function clientKey(request: Request): Promise<string> {
  return sha256Hex(request.headers.get("CF-Connecting-IP") ?? "unknown");
}

async function reserveOrStayClosed(quota: QuotaGate, client: string): Promise<Reservation | undefined> {
  try {
    return await quota.reserve(client);
  } catch {
    logEvent("quota_unavailable");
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

async function attemptDesk(live: LiveRelay, cardId: string): Promise<Attempt> {
  let reply: string;
  try {
    reply = await withDeadline(live.timeoutMs, (signal) => live.provider.generate(cardId, signal));
  } catch (error) {
    return failedAttempt(error);
  }
  const desk = validateDesk(cardId, reply);
  if (!desk.ok) {
    logEvent("desk_rejected");
    return { response: refusal(502, "invalid_reply"), finished: true };
  }
  return { response: deskResponse(desk.value), finished: true };
}

/** Only an answer from the provider proves its call is over; a timeout or any other failure does not. */
function failedAttempt(error: unknown): Attempt {
  if (error instanceof DeadlineExceeded) {
    logEvent("provider_timeout");
    return { response: refusal(504, "provider_timeout"), finished: false };
  }
  if (error instanceof UnusableAnswer) {
    logEvent(`provider_${error.problem}`, error.status);
    return { response: refusal(502, "provider_failed"), finished: true };
  }
  logEvent("provider_unreachable");
  return { response: refusal(502, "provider_failed"), finished: false };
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

/** Logs a fixed event code, with the provider's status when it is a valid HTTP status number. */
function logEvent(event: LogEvent, status?: number): void {
  console.error(status !== undefined && isHttpStatus(status) ? `${event} ${status}` : event);
}

function isHttpStatus(value: number): boolean {
  return Number.isInteger(value) && value >= 100 && value <= 599;
}

function deskResponse(desk: Desk): Response {
  return Response.json(desk, { headers: NO_STORE });
}

function refusal(status: number, error: string, headers: Record<string, string> = {}): Response {
  return Response.json({ error }, { status, headers: { ...NO_STORE, ...headers } });
}
