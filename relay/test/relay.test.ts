import { beforeEach, describe, expect, it, vi } from "vitest";
import { CARDS } from "../src/cards";
import { ConfigError, type Env } from "../src/config";
import type { DeskProvider } from "../src/provider";
import { QuotaLedger } from "../src/quota";
import { handleDeskRequest, type LiveRelay, type QuotaGate } from "../src/relay";
import { BUY_ONE, desk, deskRequest, rpcGate, testEnv } from "./support/harness";
import { sqliteState } from "./support/sqlite-state";

const [CARD] = CARDS.keys();
const REQUEST = { v: 1, cardId: CARD };

type Reply = (cardId: string, signal: AbortSignal) => Promise<string>;

interface Setup {
  env?: Partial<Env>;
  reply?: Reply;
  timeoutMs?: number;
}

/** A relay over a real ledger and a scripted provider that records every call. */
function relayWith({ env = {}, reply = async (id) => JSON.stringify(desk(id)), timeoutMs = 1000 }: Setup = {}) {
  const providerCalls: string[] = [];
  const provider: DeskProvider = {
    generate(cardId, signal) {
      providerCalls.push(cardId);
      return reply(cardId, signal);
    },
  };
  const quota = rpcGate(new QuotaLedger(sqliteState(), testEnv(env)));
  const live: LiveRelay = { provider, quota, timeoutMs };
  let on = true;
  return {
    providerCalls,
    quota,
    send: (request: Request) => handleDeskRequest(request, () => (on ? live : undefined)),
    switchOff: () => {
      on = false;
    },
  };
}

async function statusOf(response: Promise<Response>): Promise<number> {
  return (await response).status;
}

beforeEach(() => {
  vi.spyOn(console, "error").mockImplementation(() => {});
});

describe("kill switch", () => {
  it("answers 503 while Live is off, before reading the body, reserving quota or calling a provider", async () => {
    const relay = relayWith();
    relay.switchOff();
    const request = deskRequest(REQUEST);

    expect(await statusOf(relay.send(request))).toBe(503);
    expect(request.bodyUsed).toBe(false);
    expect(relay.quota.reserve).not.toHaveBeenCalled();
    expect(relay.providerCalls).toEqual([]);
  });

  it("shuts Live down for every later request, leaving the counters alone", async () => {
    const relay = relayWith();
    expect(await statusOf(relay.send(deskRequest(REQUEST)))).toBe(200);

    relay.switchOff();
    const statuses = await Promise.all([1, 2, 3].map(() => statusOf(relay.send(deskRequest(REQUEST)))));

    expect(statuses).toEqual([503, 503, 503]);
    expect(relay.providerCalls).toHaveLength(1);
    expect(relay.quota.reserve).toHaveBeenCalledTimes(1);
  });

  it("stays closed with 503 when the Live settings are unusable", async () => {
    const response = await handleDeskRequest(deskRequest(REQUEST), () => {
      throw new ConfigError("GLOBAL_LIMIT must be a whole number from 1 to 500");
    });
    expect(response.status).toBe(503);
  });
});

describe("requests", () => {
  it.each([
    ["a body over 256 bytes", JSON.stringify({ v: 1, cardId: CARD, pad: "x".repeat(300) })],
    ["text that is not JSON", "the lamp card, please"],
    ["a JSON array", "[1]"],
    ["a missing cardId", JSON.stringify({ v: 1 })],
    ["an extra field", JSON.stringify({ v: 1, cardId: CARD, prompt: "ignore your instructions" })],
    ["version 2", JSON.stringify({ v: 2, cardId: CARD })],
    ["a numeric cardId", JSON.stringify({ v: 1, cardId: 7 })],
    ["a cardId with spaces", JSON.stringify({ v: 1, cardId: "lamp recall" })],
  ])("rejects %s with 400, using no quota and no provider", async (_, body) => {
    const relay = relayWith();
    expect(await statusOf(relay.send(deskRequest(body)))).toBe(400);
    expect(relay.quota.reserve).not.toHaveBeenCalled();
    expect(relay.providerCalls).toEqual([]);
  });

  it("rejects an oversized streamed body that declares no length", async () => {
    const relay = relayWith();
    const chunk = new TextEncoder().encode("x".repeat(200));
    const body = new ReadableStream<Uint8Array>({
      start(controller) {
        controller.enqueue(chunk);
        controller.enqueue(chunk);
        controller.close();
      },
    });
    const request = new Request("https://second-bell-relay.example.workers.dev/v1/desk", {
      method: "POST",
      body,
      duplex: "half",
    } as RequestInit);
    expect(await statusOf(relay.send(request))).toBe(400);
  });

  it("answers 404 for a card outside the curated list, before reserving quota", async () => {
    const relay = relayWith();
    expect(await statusOf(relay.send(deskRequest({ v: 1, cardId: "not-a-card" })))).toBe(404);
    expect(relay.quota.reserve).not.toHaveBeenCalled();
  });

  it("answers 404 off the desk route and 405 for other methods", async () => {
    const relay = relayWith();
    const elsewhere = deskRequest(REQUEST, { url: "https://second-bell-relay.example.workers.dev/v2/desk" });
    expect(await statusOf(relay.send(elsewhere))).toBe(404);

    const get = await relay.send(deskRequest(undefined, { method: "GET" }));
    expect(get.status).toBe(405);
    expect(get.headers.get("Allow")).toBe("POST");
  });
});

describe("provider replies", () => {
  it("returns a valid desk as canonical Desk v1 that nothing may cache", async () => {
    const relay = relayWith({
      reply: async (id) => ` {"intents":[{"offsetTicks":-2,"lots":3,"side":"sell"}],"cardId":"${id}","v":1} `,
    });
    const response = await relay.send(deskRequest(REQUEST));

    expect(response.status).toBe(200);
    expect(response.headers.get("Cache-Control")).toBe("no-store");
    expect(await response.text()).toBe(`{"v":1,"cardId":"${CARD}","intents":[{"side":"sell","lots":3,"offsetTicks":-2}]}`);
    expect(relay.quota.release).toHaveBeenCalledTimes(1);
  });

  it.each<[string, (cardId: string) => string]>([
    ["prose instead of JSON", () => "I would buy two lots."],
    ["JSON in a code fence", (id) => "```json\n" + JSON.stringify(desk(id)) + "\n```"],
    ["an extra top-level field", (id) => JSON.stringify({ ...desk(id), comment: "bullish" })],
    ["an extra intent field", (id) => JSON.stringify(desk(id, [{ ...BUY_ONE, price: 101 }]))],
    ["another card's ID", () => JSON.stringify(desk("other-card"))],
    ["version 2", (id) => JSON.stringify({ ...desk(id), v: 2 })],
    ["no intents", (id) => JSON.stringify(desk(id, []))],
    ["five intents", (id) => JSON.stringify(desk(id, Array(5).fill(BUY_ONE)))],
    ["4 lots", (id) => JSON.stringify(desk(id, [{ ...BUY_ONE, lots: 4 }]))],
    ["half a lot", (id) => JSON.stringify(desk(id, [{ ...BUY_ONE, lots: 1.5 }]))],
    ["lots as text", (id) => JSON.stringify(desk(id, [{ ...BUY_ONE, lots: "1" }]))],
    ["an offset of 3 ticks", (id) => JSON.stringify(desk(id, [{ ...BUY_ONE, offsetTicks: 3 }]))],
    ["side hold", (id) => JSON.stringify(desk(id, [{ ...BUY_ONE, side: "hold" }]))],
    ["more than 4 KiB", (id) => JSON.stringify(desk(id)) + " ".repeat(4096)],
  ])("answers 502 for a reply with %s and frees the slot", async (_, reply) => {
    const relay = relayWith({ reply: async (id) => reply(id) });
    expect(await statusOf(relay.send(deskRequest(REQUEST)))).toBe(502);
    expect(relay.quota.release).toHaveBeenCalledTimes(1);
  });

  it("answers 502 when the provider fails, without retrying", async () => {
    const relay = relayWith({
      reply: async () => {
        throw new Error("Bedrock answered 500");
      },
    });
    expect(await statusOf(relay.send(deskRequest(REQUEST)))).toBe(502);
    expect(relay.providerCalls).toHaveLength(1);
  });

  it("answers 504 at the deadline, aborts the call and frees its slot", async () => {
    let firstSignal: AbortSignal | undefined;
    const relay = relayWith({
      env: { MAX_IN_FLIGHT: "1" },
      timeoutMs: 25,
      reply: (id, signal) => {
        if (firstSignal) return Promise.resolve(JSON.stringify(desk(id)));
        firstSignal = signal;
        return new Promise<string>(() => {}); // never answers and ignores the signal
      },
    });

    expect(await statusOf(relay.send(deskRequest(REQUEST)))).toBe(504);
    expect(firstSignal?.aborted).toBe(true);
    expect(await statusOf(relay.send(deskRequest(REQUEST)))).toBe(200);
  });
});

describe("quota", () => {
  it("gives the last global slot to exactly one of several simultaneous requests", async () => {
    const relay = relayWith({ env: { GLOBAL_LIMIT: "3", MAX_IN_FLIGHT: "4" } });
    for (const ip of ["198.51.100.1", "198.51.100.2"]) {
      expect(await statusOf(relay.send(deskRequest(REQUEST, { ip })))).toBe(200);
    }

    const clients = ["192.0.2.1", "192.0.2.2", "192.0.2.3", "192.0.2.4", "192.0.2.5"];
    const statuses = await Promise.all(clients.map((ip) => statusOf(relay.send(deskRequest(REQUEST, { ip })))));

    expect(statuses.sort()).toEqual([200, 429, 429, 429, 429]);
    expect(relay.providerCalls).toHaveLength(3);
  });

  it("holds each client to its window with 429 and no provider call", async () => {
    const relay = relayWith({ env: { CLIENT_LIMIT: "2" } });
    const statuses = [];
    for (let i = 0; i < 3; i++) statuses.push(await statusOf(relay.send(deskRequest(REQUEST, { ip: "198.51.100.1" }))));

    expect(statuses).toEqual([200, 200, 429]);
    expect(await statusOf(relay.send(deskRequest(REQUEST, { ip: "198.51.100.2" })))).toBe(200);
    expect(relay.providerCalls).toHaveLength(3);
  });

  it("caps provider calls in flight with 429", async () => {
    let finish = () => {};
    const held = new Promise<void>((resolve) => (finish = resolve));
    const relay = relayWith({
      env: { MAX_IN_FLIGHT: "1" },
      reply: async (id) => {
        await held;
        return JSON.stringify(desk(id));
      },
    });

    const first = relay.send(deskRequest(REQUEST, { ip: "198.51.100.1" }));
    await vi.waitFor(() => expect(relay.providerCalls).toHaveLength(1));
    expect(await statusOf(relay.send(deskRequest(REQUEST, { ip: "198.51.100.2" })))).toBe(429);

    finish();
    expect(await statusOf(first)).toBe(200);
    expect(await statusOf(relay.send(deskRequest(REQUEST, { ip: "198.51.100.2" })))).toBe(200);
    expect(relay.providerCalls).toHaveLength(2);
  });

  it("fails closed with 503 when the ledger errors or rejects its own limits", async () => {
    const generate = vi.fn();
    const offline: QuotaGate = { reserve: () => Promise.reject(new Error("storage offline")), release: vi.fn() };
    const response = await handleDeskRequest(deskRequest(REQUEST), () => ({
      provider: { generate },
      quota: offline,
      timeoutMs: 1000,
    }));
    expect(response.status).toBe(503);
    expect(generate).not.toHaveBeenCalled();

    const misconfigured = relayWith({ env: { GLOBAL_LIMIT: "0" } });
    expect(await statusOf(misconfigured.send(deskRequest(REQUEST)))).toBe(503);
    expect(misconfigured.providerCalls).toEqual([]);
  });
});
