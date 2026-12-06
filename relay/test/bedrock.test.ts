import { describe, expect, it, vi } from "vitest";
import { bedrockProvider, MAX_OUTPUT_TOKENS, MAX_REPLY_BYTES } from "../src/bedrock";
import { CARDS } from "../src/cards";
import { UnusableAnswer } from "../src/provider";
import { cutOff, desk } from "./support/harness";

const [CARD] = CARDS.keys();
const SETTINGS = {
  region: "eu-west-2",
  modelId: "eu.anthropic.claude-haiku-4-5-20251001-v1:0",
  credentials: { accessKeyId: "AKIDEXAMPLE", secretAccessKey: "secret-example", sessionToken: "session-example" },
};

function toolUse(input: unknown, name = "submit_desk") {
  return { type: "tool_use", id: "toolu_01", name, input };
}

function toolReply(input: unknown): Response {
  return Response.json({ content: [toolUse(input)], stop_reason: "tool_use" });
}

function streamed(...chunks: string[]): ReadableStream<Uint8Array> {
  return new ReadableStream({
    start(controller) {
      for (const chunk of chunks) controller.enqueue(new TextEncoder().encode(chunk));
      controller.close();
    },
  });
}

function recordingSend(reply: () => Response) {
  return vi.fn(async (_url: RequestInfo | URL, _init?: RequestInit) => reply());
}

function generateFrom(reply: () => Response): Promise<string> {
  return bedrockProvider(SETTINGS, recordingSend(reply)).generate(CARD, new AbortController().signal);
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
    expect(init?.redirect).toBe("error");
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

  it("returns the desk input exactly as Bedrock spelled it, so the relay validates the raw text", async () => {
    const input = `{ "v":1, "cardId":"${CARD}", "intents":[{"side":"buy","lots":1.0,"offsetTicks":0e0}] }`;
    const reply = new Response(`{"content":[{"type":"tool_use","id":"toolu_01","name":"submit_desk","input":${input}}]}`);
    await expect(generateFrom(() => reply)).resolves.toBe(input);
  });

  it("reports an error status as a finished but unusable answer", async () => {
    const failure = generateFrom(() => new Response("AccessDeniedException", { status: 403 }));
    await expect(failure).rejects.toBeInstanceOf(UnusableAnswer);
    await expect(failure).rejects.toMatchObject({ problem: "status", status: 403 });
  });

  it("fails a reply cut off after its headers as the transport did, not as an unusable answer", async () => {
    const lost = new TypeError("Network connection lost.");
    await expect(generateFrom(() => new Response(cutOff('{"content":[', lost)))).rejects.toBe(lost);
  });

  it.each<[string, () => Response]>([
    ["two submit_desk calls", () => Response.json({ content: [toolUse(desk(CARD)), toolUse(desk(CARD))] })],
    ["a second, different tool call", () => Response.json({ content: [toolUse(desk(CARD)), toolUse({}, "other_tool")] })],
    ["text and no tool call", () => Response.json({ content: [{ type: "text", text: "Buy two lots." }] })],
    ["a call without input", () => Response.json({ content: [{ type: "tool_use", name: "submit_desk" }] })],
  ])("refuses a reply with %s", async (_, reply) => {
    await expect(generateFrom(reply)).rejects.toMatchObject({ problem: "not_one_desk" });
  });

  it.each<[string, () => Response]>([
    ["a declared length over the cap", () => new Response("{}", { headers: { "Content-Length": String(MAX_REPLY_BYTES + 1) } })],
    ["a streamed body over the cap", () => new Response(streamed(JSON.stringify({ content: [toolUse(desk(CARD))] }), " ".repeat(MAX_REPLY_BYTES)))],
    ["bytes that are not UTF-8", () => new Response(new Uint8Array([0x7b, 0x22, 0xff, 0x22, 0x3a, 0x31, 0x7d]))],
    ["a repeated field inside the desk", () => new Response(`{"content":[{"type":"tool_use","name":"submit_desk","input":{"v":1,"v":1}}]}`)],
    ["text that is not JSON", () => new Response("<html>Service Unavailable</html>")],
  ])("refuses %s before looking for a desk", async (_, reply) => {
    await expect(generateFrom(reply)).rejects.toMatchObject({ problem: "unreadable" });
  });

  it("keeps every card's request body within the 4 KiB the runbook budgets for", async () => {
    for (const cardId of CARDS.keys()) {
      const send = recordingSend(() => toolReply(desk(cardId)));
      await bedrockProvider(SETTINGS, send).generate(cardId, new AbortController().signal);
      expect(new TextEncoder().encode(String(send.mock.calls[0][1]?.body)).byteLength).toBeLessThanOrEqual(4096);
    }
  });
});
