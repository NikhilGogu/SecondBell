import { vi } from "vitest";
import type { Env } from "../../src/config";
import type { QuotaLedger } from "../../src/quota";

export const BUY_ONE = { side: "buy", lots: 1, offsetTicks: 0 };

/** Live settings for tests: on, with the committed limits unless a test overrides them. */
export function testEnv(overrides: Partial<Env> = {}): Env {
  return {
    LIVE: "on",
    PROVIDER: "fake",
    CLIENT_LIMIT: "3",
    CLIENT_WINDOW_SECONDS: "600",
    GLOBAL_LIMIT: "40",
    MAX_IN_FLIGHT: "2",
    PROVIDER_TIMEOUT_MS: "8000",
    QUOTA: undefined as never,
    ...overrides,
  };
}

/** The ledger behind an asynchronous boundary, as Durable Object RPC presents it, with spies. */
export function rpcGate(ledger: QuotaLedger) {
  return {
    reserve: vi.fn(async (client: string) => ledger.reserve(client)),
    release: vi.fn(async (leaseId: string) => ledger.release(leaseId)),
  };
}

export function desk(cardId: string, intents: unknown[] = [BUY_ONE]) {
  return { v: 1, cardId, intents };
}

/** A body that delivers its first chunk and then fails, as a connection lost mid-reply does. */
export function cutOff(firstChunk: string, error: Error = new TypeError("Network connection lost.")): ReadableStream<Uint8Array> {
  return new ReadableStream({
    start: (controller) => controller.enqueue(new TextEncoder().encode(firstChunk)),
    pull: (controller) => controller.error(error),
  });
}

interface RequestOptions {
  ip?: string;
  url?: string;
  method?: string;
}

export function deskRequest(
  body: unknown,
  { ip = "203.0.113.7", url = "https://second-bell-relay.example.workers.dev/v1/desk", method = "POST" }: RequestOptions = {},
): Request {
  return new Request(url, {
    method,
    headers: { "CF-Connecting-IP": ip, "Content-Type": "application/json" },
    body: method === "POST" ? (typeof body === "string" ? body : JSON.stringify(body)) : undefined,
  });
}
