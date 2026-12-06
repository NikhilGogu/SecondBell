import { CARDS, DESK_INSTRUCTIONS, cardPrompt } from "./cards";
import type { DeskProvider } from "./provider";
import { signAwsRequest, type AwsCredentials } from "./sigv4";

/** Output cap per call. A four-order desk needs well under half of it. */
export const MAX_OUTPUT_TOKENS = 256;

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

interface MessagesReply {
  content?: { type?: string; name?: string; input?: unknown }[];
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
  const url = new URL(`https://bedrock-runtime.${region}.amazonaws.com/model/${encodeURIComponent(modelId)}/invoke`);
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
      const response = await send(url, { method: "POST", headers, body, signal });
      if (!response.ok) throw new Error(`Bedrock answered ${response.status}`);
      const reply = (await response.json()) as MessagesReply;
      const call = reply.content?.find((block) => block.type === "tool_use" && block.name === SUBMIT_DESK.name);
      if (!call) throw new Error("Bedrock replied without a desk");
      return JSON.stringify(call.input ?? null);
    },
  };
}
