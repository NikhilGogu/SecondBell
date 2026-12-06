import { utf8 } from "./hash";

/** The largest Desk v1 body anyone may send or accept, as in the app's decoder. */
const MAX_DESK_BYTES = 4096;
/** A desk request is `{"v":1,"cardId":"<id>"}`; anything this big is not one. */
export const MAX_REQUEST_BYTES = 256;

export type DeskSide = "buy" | "sell";

export interface DeskIntent {
  side: DeskSide;
  lots: number;
  offsetTicks: number;
}

/** Desk v1, as frozen in app/src/main/java/phd/nikhil/secondbell/news/NewsContract.kt. */
export interface Desk {
  v: 1;
  cardId: string;
  intents: DeskIntent[];
}

type Checked<T> = { ok: true; value: T } | { ok: false; reason: string };

const CARD_ID = /^[A-Za-z0-9_-]{1,64}$/;

/** Reads `{"v":1,"cardId":"<id>"}` and returns the card ID. Whether the card exists is checked elsewhere. */
export function parseDeskRequest(text: string): Checked<string> {
  const body = parseExactObject(text, ["v", "cardId"]);
  if (!body.ok) return body;
  const { v, cardId } = body.value;
  if (v !== 1) return rejected("v must be 1");
  if (typeof cardId !== "string" || !CARD_ID.test(cardId)) return rejected("cardId is not a card ID");
  return { ok: true, value: cardId };
}

/** Checks a provider reply against Desk v1 for the requested card and returns a clean copy. */
export function validateDesk(cardId: string, text: string): Checked<Desk> {
  if (utf8(text).byteLength > MAX_DESK_BYTES) return rejected("desk is larger than 4 KiB");
  const body = parseExactObject(text, ["v", "cardId", "intents"]);
  if (!body.ok) return body;
  const { v, cardId: replyCardId, intents } = body.value;
  if (v !== 1) return rejected("v must be 1");
  if (replyCardId !== cardId) return rejected("cardId does not match the requested card");
  if (!Array.isArray(intents) || intents.length < 1 || intents.length > 4) {
    return rejected("intents must hold 1 to 4 entries");
  }
  const checked: DeskIntent[] = [];
  for (const intent of intents) {
    const result = checkIntent(intent);
    if (!result.ok) return result;
    checked.push(result.value);
  }
  return { ok: true, value: { v: 1, cardId, intents: checked } };
}

function checkIntent(value: unknown): Checked<DeskIntent> {
  if (!isExactObject(value, ["side", "lots", "offsetTicks"])) {
    return rejected("an intent needs exactly side, lots and offsetTicks");
  }
  const { side, lots, offsetTicks } = value;
  if (side !== "buy" && side !== "sell") return rejected("side must be buy or sell");
  if (!isIntegerIn(lots, 1, 3)) return rejected("lots must be a whole number from 1 to 3");
  if (!isIntegerIn(offsetTicks, -2, 2)) return rejected("offsetTicks must be a whole number from -2 to 2");
  return { ok: true, value: { side, lots, offsetTicks } };
}

function parseExactObject(text: string, keys: string[]): Checked<Record<string, unknown>> {
  let value: unknown;
  try {
    value = JSON.parse(text);
  } catch {
    return rejected("body is not JSON");
  }
  if (!isExactObject(value, keys)) return rejected(`body must be an object with exactly ${keys.join(", ")}`);
  return { ok: true, value };
}

function isExactObject(value: unknown, keys: string[]): value is Record<string, unknown> {
  if (typeof value !== "object" || value === null || Array.isArray(value)) return false;
  const actual = Object.keys(value);
  return actual.length === keys.length && keys.every((key) => actual.includes(key));
}

function isIntegerIn(value: unknown, min: number, max: number): value is number {
  return typeof value === "number" && Number.isInteger(value) && value >= min && value <= max;
}

function rejected(reason: string): { ok: false; reason: string } {
  return { ok: false, reason };
}
