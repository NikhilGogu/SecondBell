import { utf8 } from "./hash";
import { parseStrictJson, stringOf, wholeNumberOf, type JsonValue } from "./json";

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
  if (wholeNumberOf(body.value.get("v")) !== 1) return rejected("v must be 1");
  const cardId = stringOf(body.value.get("cardId"));
  if (cardId === undefined || !CARD_ID.test(cardId)) return rejected("cardId is not a card ID");
  return { ok: true, value: cardId };
}

/**
 * Checks a provider reply against Desk v1 for the requested card and returns a clean copy. It reads
 * the raw text as the app does, so a repeated field or a number spelled 1.0 or 1e0 fails here too.
 */
export function validateDesk(cardId: string, text: string): Checked<Desk> {
  if (utf8(text).byteLength > MAX_DESK_BYTES) return rejected("desk is larger than 4 KiB");
  const body = parseExactObject(text, ["v", "cardId", "intents"]);
  if (!body.ok) return body;
  const fields = body.value;
  if (wholeNumberOf(fields.get("v")) !== 1) return rejected("v must be 1");
  if (stringOf(fields.get("cardId")) !== cardId) return rejected("cardId does not match the requested card");
  const intents = fields.get("intents");
  if (intents?.kind !== "array" || intents.items.length < 1 || intents.items.length > 4) {
    return rejected("intents must hold 1 to 4 entries");
  }
  const checked: DeskIntent[] = [];
  for (const intent of intents.items) {
    const result = checkIntent(intent);
    if (!result.ok) return result;
    checked.push(result.value);
  }
  return { ok: true, value: { v: 1, cardId, intents: checked } };
}

function checkIntent(value: JsonValue): Checked<DeskIntent> {
  const fields = exactFields(value, ["side", "lots", "offsetTicks"]);
  if (!fields) return rejected("an intent needs exactly side, lots and offsetTicks");
  const side = stringOf(fields.get("side"));
  if (side !== "buy" && side !== "sell") return rejected("side must be buy or sell");
  const lots = wholeNumberIn(fields.get("lots"), 1, 3);
  if (lots === undefined) return rejected("lots must be a whole number from 1 to 3");
  const offsetTicks = wholeNumberIn(fields.get("offsetTicks"), -2, 2);
  if (offsetTicks === undefined) return rejected("offsetTicks must be a whole number from -2 to 2");
  return { ok: true, value: { side, lots, offsetTicks } };
}

function parseExactObject(text: string, keys: string[]): Checked<ReadonlyMap<string, JsonValue>> {
  const value = parseStrictJson(text);
  if (value === undefined) return rejected("body is not strict JSON");
  const fields = exactFields(value, keys);
  return fields ? { ok: true, value: fields } : rejected(`body must be an object with exactly ${keys.join(", ")}`);
}

/** The object's fields when it has exactly `keys`. The strict reader has already refused repeated names. */
function exactFields(value: JsonValue, keys: string[]): ReadonlyMap<string, JsonValue> | undefined {
  if (value.kind !== "object") return undefined;
  const { fields } = value;
  return fields.size === keys.length && keys.every((key) => fields.has(key)) ? fields : undefined;
}

function wholeNumberIn(value: JsonValue | undefined, min: number, max: number): number | undefined {
  const number = wholeNumberOf(value);
  return number !== undefined && number >= min && number <= max ? number : undefined;
}

function rejected(reason: string): { ok: false; reason: string } {
  return { ok: false, reason };
}
