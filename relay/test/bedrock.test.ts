import { describe, expect, it, vi } from "vitest";
import { bedrockProvider, MAX_OUTPUT_TOKENS } from "../src/bedrock";
import { CARDS } from "../src/cards";
import { desk } from "./support/harness";

const [CARD] = CARDS.keys();
const SETTINGS = {
  region: "eu-west-2",
  modelId: "eu.anthropic.claude-haiku-4-5-20251001-v1:0",
  credentials: { accessKeyId: "AKIDEXAMPLE", secretAccessKey: "secret-example", sessionToken: "session-example" },
};

function toolReply(input: unknown): Response {
  return Response.json({ content: [{ type: "tool_use", id: "toolu_01", name: "submit_desk", input }], stop_reason: "tool_use" });
}

function recordingSend(reply: () => Response) {
  return vi.fn(async (_url: RequestInfo | URL, _init?: RequestInit) => reply());
}

describe("bedrockProvider", () => {
  it("makes one signed InvokeModel call with the card's fixed prompt and returns the tool input", async () => {
    const send = recordingSend(() => toolReply(desk(CARD)));
    const signal = new AbortController().signal;
    const reply = await bedrockProvider(SETTINGS, send).generate(CARD, signal);

    expect(JSON.parse(reply)).toEqual(desk(CARD));
    expect(send).toHaveBeenCalledOnce();
    const [url, init] = send.mock.calls[0];
    expect(String(url)).toBe(
      "https://bedrock-runtime.eu-west-2.amazonaws.com/model/eu.anthropic.claude-haiku-4-5-20251001-v1%3A0/invoke",
    );
    expect(init?.signal).toBe(signal);
    const headers = init?.headers as Record<string, string>;
    expect(headers.authorization).toMatch(
      /^AWS4-HMAC-SHA256 Credential=AKIDEXAMPLE\/\d{8}\/eu-west-2\/bedrock\/aws4_request, SignedHeaders=accept;content-type;host;x-amz-date;x-amz-security-token, Signature=[0-9a-f]{64}$/,
    );
    expect(headers["x-amz-security-token"]).toBe("session-example");
    const body = JSON.parse(String(init?.body));
    expect(body).toMatchObject({
      anthropic_version: "bedrock-2023-05-31",
      max_tokens: MAX_OUTPUT_TOKENS,
      tool_choice: { type: "tool", name: "submit_desk" },
    });
    expect(body.messages).toEqual([{ role: "user", content: expect.stringContaining(CARDS.get(CARD)!.headline) }]);
    expect(String(init?.body)).not.toContain("secret-example");
  });

  it.each([
    ["an error status", () => new Response("AccessDeniedException", { status: 403 }), /Bedrock answered 403/],
    ["a reply without the tool call", () => Response.json({ content: [{ type: "text", text: "Buy two lots." }] }), /without a desk/],
  ])("fails on %s", async (_, reply, message) => {
    const provider = bedrockProvider(SETTINGS, recordingSend(reply));
    await expect(provider.generate(CARD, new AbortController().signal)).rejects.toThrow(message);
  });

  it("keeps every card's request body within the 4 KiB the runbook budgets for", async () => {
    for (const cardId of CARDS.keys()) {
      const send = recordingSend(() => toolReply(desk(cardId)));
      await bedrockProvider(SETTINGS, send).generate(cardId, new AbortController().signal);
      expect(new TextEncoder().encode(String(send.mock.calls[0][1]?.body)).byteLength).toBeLessThanOrEqual(4096);
    }
  });
});
