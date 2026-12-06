import { readBoundedText } from "./body";
import { CARDS, DESK_INSTRUCTIONS, cardPrompt } from "./cards";
import { field, parseStrictJson, stringOf, type JsonValue } from "./json";
import { UnusableAnswer, type DeskProvider } from "./provider";
import { signAwsRequest, type AwsCredentials } from "./sigv4";

/** Output cap per call. A four-order desk needs well under half of it. */
export const MAX_OUTPUT_TOKENS = 256;
/** Cap on Bedrock's whole reply, counted before parsing. A 4 KiB desk and its envelope fit well within it. */
export const MAX_REPLY_BYTES = 16 * 1024;

export interface BedrockSettings {
  region: string;
  /** A model or inference profile ID, such as eu.anthropic.claude-haiku-4-5-20251001-v1:0. */
  modelId: string;
  credentials: AwsCredentials;
}

const INTENT_SCHEMA = {
  type: "object",
  properties: {
    side: { type: "string", enum: ["buy", "sell"] },
    lots: { type: "integer", minimum: 1, maximum: 3 },
    offsetTicks: { type: "integer", minimum: -2, maximum: 2 },
  },
  required: ["side", "lots", "offsetTicks"],
  additionalProperties: false,
};

const SUBMIT_DESK = {
  name: "submit_desk",
  description: "Submit the desk's orders for the news card.",
  input_schema: {
    type: "object",
    properties: {
      v: { type: "integer", enum: [1] },
      cardId: { type: "string" },
      intents: { type: "array", minItems: 1, maxItems: 4, items: INTENT_SCHEMA },
    },
    required: ["v", "cardId", "intents"],
    additionalProperties: false,
  },
};

/** The InvokeModel endpoint, with the model ID as one encoded path segment, so a colon travels as %3A. */
export function invokeModelUrl(region: string, modelId: string): URL {
  return new URL(`https://bedrock-runtime.${region}.amazonaws.com/model/${encodeURIComponent(modelId)}/invoke`);
}

/**
 * Claude on Amazon Bedrock through InvokeModel. Forcing the submit_desk tool makes the reply a
 * JSON object, which the relay still validates. One attempt per call: nothing here retries.
 */
export function bedrockProvider(
  settings: BedrockSettings,
  send: typeof fetch = (input, init) => fetch(input, init),
): DeskProvider {
  const { region, modelId, credentials } = settings;
  const url = invokeModelUrl(region, modelId);
  return {
    async generate(cardId, signal) {
      const card = CARDS.get(cardId);
      if (!card) throw new Error(`No prompt for card ${cardId}`);
      const body = JSON.stringify({
        anthropic_version: "bedrock-2023-05-31",
        max_tokens: MAX_OUTPUT_TOKENS,
        system: DESK_INSTRUCTIONS,
        messages: [{ role: "user", content: cardPrompt(card) }],
        tools: [SUBMIT_DESK],
        tool_choice: { type: "tool", name: SUBMIT_DESK.name },
      });
      const headers = await signAwsRequest({
        method: "POST",
        url,
        headers: { accept: "application/json", "content-type": "application/json" },
        body,
        region,
        service: "bedrock",
        credentials,
        date: new Date(),
      });
      // A followed redirect would carry the signature and session token to another host.
      const response = await send(url, { method: "POST", headers, body, signal, redirect: "error" });
      if (!response.ok) throw new UnusableAnswer("status", response.status);
      return readDeskInput(response);
    },
  };
}

/**
 * The input of the reply's one submit_desk call, as the exact text Bedrock sent, so the relay
 * validates what the model wrote rather than a reparsed copy. A connection lost partway through the
 * reply is no answer at all, so its error propagates unchanged and the relay keeps the call's slot.
 */
async function readDeskInput(response: Response): Promise<string> {
  const text = await readBoundedText(response, MAX_REPLY_BYTES);
  const reply = text === undefined ? undefined : parseStrictJson(text);
  if (text === undefined || reply === undefined) throw new UnusableAnswer("unreadable");
  const input = onlyDeskInput(reply);
  if (!input) throw new UnusableAnswer("not_one_desk");
  return text.slice(input.start, input.end);
}

/** The input of the reply's only tool call, provided there is exactly one and it is submit_desk. */
function onlyDeskInput(reply: JsonValue): JsonValue | undefined {
  const content = field(reply, "content");
  if (content?.kind !== "array") return undefined;
  const calls = content.items.filter((block) => stringOf(field(block, "type")) === "tool_use");
  if (calls.length !== 1 || stringOf(field(calls[0], "name")) !== SUBMIT_DESK.name) return undefined;
  return field(calls[0], "input");
}
