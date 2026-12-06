import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { CARDS } from "../src/cards";
import type { Env } from "../src/config";
import worker from "../src/index";
import { QuotaLedger } from "../src/quota";
import { cutOff, desk, deskRequest, rpcGate, testEnv } from "./support/harness";
import { sqliteState } from "./support/sqlite-state";

const [CARD] = CARDS.keys();
const REQUEST = { v: 1, cardId: CARD };
const LOCAL = { url: "http://localhost:8787/v1/desk" };
const BEDROCK: Partial<Env> = {
  PROVIDER: "bedrock",
  BEDROCK_REGION: "eu-west-2",
  BEDROCK_MODEL_ID: "eu.anthropic.claude-haiku-4-5-20251001-v1:0",
  AWS_ACCESS_KEY_ID: "AKIDEXAMPLE",
  AWS_SECRET_ACCESS_KEY: "secret-example",
};

/** A deployed environment whose QUOTA namespace holds one real ledger and counts every lookup. */
function deployedEnv(overrides: Partial<Env>) {
  const env = testEnv(overrides);
  const gate = rpcGate(new QuotaLedger(sqliteState(), env));
  const quota = { idFromName: vi.fn((name: string) => name), get: vi.fn(() => gate) };
  return { env: { ...env, QUOTA: quota as unknown as Env["QUOTA"] }, quota, gate };
}

let network: ReturnType<typeof vi.spyOn<typeof globalThis, "fetch">>;

beforeEach(() => {
  network = vi.spyOn(globalThis, "fetch");
  vi.spyOn(console, "error").mockImplementation(() => {});
});

afterEach(() => {
  vi.restoreAllMocks();
});

describe("Worker", () => {
  it.each(["off", "ON", "true", undefined])("keeps Live closed for LIVE=%s without the ledger or the network", async (value) => {
    const { env, quota } = deployedEnv({ ...BEDROCK, LIVE: value });
    expect((await worker.fetch(deskRequest(REQUEST), env)).status).toBe(503);
    expect(quota.get).not.toHaveBeenCalled();
    expect(network).not.toHaveBeenCalled();
  });

  it("stays closed while Bedrock settings or secrets are missing", async () => {
    for (const missing of ["BEDROCK_REGION", "BEDROCK_MODEL_ID", "AWS_ACCESS_KEY_ID", "AWS_SECRET_ACCESS_KEY"]) {
      const { env, quota } = deployedEnv({ ...BEDROCK, [missing]: "" });
      expect((await worker.fetch(deskRequest(REQUEST), env)).status).toBe(503);
      expect(quota.get).not.toHaveBeenCalled();
    }
    expect(network).not.toHaveBeenCalled();
  });

  it("never lets the fake provider answer a deployed hostname", async () => {
    const { env } = deployedEnv({ PROVIDER: "fake" });
    expect((await worker.fetch(deskRequest(REQUEST), env)).status).toBe(503);
  });

  it("serves the fake desk end to end on a local run, counted by the ledger", async () => {
    const { env } = deployedEnv({ PROVIDER: "fake", GLOBAL_LIMIT: "1" });
    const response = await worker.fetch(deskRequest(REQUEST, LOCAL), env);

    expect(await response.json()).toEqual(desk(CARD));
    expect((await worker.fetch(deskRequest(REQUEST, LOCAL), env)).status).toBe(429);
    expect(network).not.toHaveBeenCalled();
  });

  it("makes one signed Bedrock call per granted request and returns the validated desk", async () => {
    const proposed = desk(CARD, [{ side: "sell", lots: 2, offsetTicks: -1 }]);
    network.mockResolvedValue(Response.json({ content: [{ type: "tool_use", name: "submit_desk", input: proposed }] }));
    const response = await worker.fetch(deskRequest(REQUEST), deployedEnv(BEDROCK).env);

    expect(response.status).toBe(200);
    expect(await response.json()).toEqual(proposed);
    expect(network).toHaveBeenCalledOnce();
    expect(String(network.mock.calls[0][0])).toMatch(/^https:\/\/bedrock-runtime\.eu-west-2\.amazonaws\.com\/model\//);
  });

  it("keeps the slot when Bedrock's reply is cut off after its headers, since the call may not be over", async () => {
    network.mockImplementation(async () => new Response(cutOff('{"content":[')));
    const { env, gate } = deployedEnv({ ...BEDROCK, MAX_IN_FLIGHT: "1" });

    expect((await worker.fetch(deskRequest(REQUEST), env)).status).toBe(502);
    expect(console.error).toHaveBeenCalledWith("provider_unreachable");
    expect(gate.release).not.toHaveBeenCalled();
    expect((await worker.fetch(deskRequest(REQUEST), env)).status).toBe(429);
    expect(network).toHaveBeenCalledOnce();
  });
});
