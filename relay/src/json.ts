/**
 * A strict JSON reader that mirrors the app's (app/src/main/java/phd/nikhil/secondbell/news/core/Json.kt),
 * so the relay accepts exactly the JSON that Android accepts. Unlike JSON.parse it refuses repeated
 * field names, keeps each number's literal, so 1, 1.0 and 1e0 stay distinct, and records where each
 * value sits in the source text.
 */

type JsonNode =
  | { kind: "object"; fields: ReadonlyMap<string, JsonValue> }
  | { kind: "array"; items: readonly JsonValue[] }
  | { kind: "string"; value: string }
  | { kind: "number"; literal: string }
  | { kind: "boolean"; value: boolean }
  | { kind: "null" };

/** A parsed value and its span in the source: `text.slice(start, end)` is its exact spelling. */
export type JsonValue = JsonNode & { start: number; end: number };

const MAX_DEPTH = 16;
const WHITESPACE = " \t\n\r";
const NUMBER_CHARS = "+-.0123456789eE";
const NUMBER = /^-?(0|[1-9][0-9]*)(\.[0-9]+)?([eE][+-]?[0-9]+)?$/;
const WHOLE_NUMBER = /^-?(0|[1-9][0-9]*)$/;
const HEX_DIGITS = /^[0-9A-Fa-f]{4}$/;
const ESCAPES = new Map([
  ['"', '"'],
  ["\\", "\\"],
  ["/", "/"],
  ["b", "\b"],
  ["f", "\f"],
  ["n", "\n"],
  ["r", "\r"],
  ["t", "\t"],
]);
const KEYWORDS: [string, JsonNode][] = [
  ["true", { kind: "boolean", value: true }],
  ["false", { kind: "boolean", value: false }],
  ["null", { kind: "null" }],
];

/**
 * Parses `text` as exactly one RFC 8259 value, or returns undefined. Like the app's reader it
 * refuses comments, trailing commas, repeated field names, a byte order mark, content after the
 * value and nesting deeper than 16 levels.
 */
export function parseStrictJson(text: string): JsonValue | undefined {
  try {
    return new StrictParser(text).document();
  } catch (error) {
    if (error instanceof MalformedJson) return undefined;
    throw error;
  }
}

export function field(value: JsonValue | undefined, name: string): JsonValue | undefined {
  return value?.kind === "object" ? value.fields.get(name) : undefined;
}

export function stringOf(value: JsonValue | undefined): string | undefined {
  return value?.kind === "string" ? value.value : undefined;
}

/** The value of a number written as a plain integer, as the app reads it; undefined for 1.0 or 1e0. */
export function wholeNumberOf(value: JsonValue | undefined): number | undefined {
  return value?.kind === "number" && WHOLE_NUMBER.test(value.literal) ? Number(value.literal) : undefined;
}

class MalformedJson extends Error {}

class StrictParser {
  private position = 0;

  constructor(private readonly text: string) {}

  document(): JsonValue {
    const value = this.value(1);
    this.skipWhitespace();
    if (this.position < this.text.length) throw new MalformedJson();
    return value;
  }

  private value(depth: number): JsonValue {
    if (depth > MAX_DEPTH) throw new MalformedJson();
    this.skipWhitespace();
    const start = this.position;
    const node = this.node(depth);
    return { ...node, start, end: this.position };
  }

  private node(depth: number): JsonNode {
    const first = this.text.charAt(this.position);
    if (first === "{") return this.object(depth);
    if (first === "[") return this.array(depth);
    if (first === '"') return { kind: "string", value: this.string() };
    if (first === "-" || (first >= "0" && first <= "9")) return { kind: "number", literal: this.number() };
    return this.keyword();
  }

  private object(depth: number): JsonNode {
    this.position++;
    const fields = new Map<string, JsonValue>();
    if (!this.consumeIf("}")) {
      do {
        this.skipWhitespace();
        if (this.text.charAt(this.position) !== '"') throw new MalformedJson();
        const name = this.string();
        if (fields.has(name)) throw new MalformedJson();
        this.expect(":");
        fields.set(name, this.value(depth + 1));
      } while (this.consumeIf(","));
      this.expect("}");
    }
    return { kind: "object", fields };
  }

  private array(depth: number): JsonNode {
    this.position++;
    const items: JsonValue[] = [];
    if (!this.consumeIf("]")) {
      do {
        items.push(this.value(depth + 1));
      } while (this.consumeIf(","));
      this.expect("]");
    }
    return { kind: "array", items };
  }

  /** Reads a string from its opening quote, which the caller has seen. */
  private string(): string {
    this.position++;
    let out = "";
    while (true) {
      if (this.position >= this.text.length) throw new MalformedJson();
      const char = this.text.charAt(this.position++);
      if (char === '"') return out;
      if (char === "\\") out += this.escaped();
      else if (char.charCodeAt(0) < 0x20) throw new MalformedJson();
      else out += char;
    }
  }

  private escaped(): string {
    const code = this.text.charAt(this.position++);
    if (code === "u") return this.unicodeEscape();
    const char = ESCAPES.get(code);
    if (char === undefined) throw new MalformedJson();
    return char;
  }

  private unicodeEscape(): string {
    const digits = this.text.slice(this.position, this.position + 4);
    if (!HEX_DIGITS.test(digits)) throw new MalformedJson();
    this.position += 4;
    return String.fromCharCode(parseInt(digits, 16));
  }

  private number(): string {
    const start = this.position;
    while (this.position < this.text.length && NUMBER_CHARS.includes(this.text.charAt(this.position))) this.position++;
    const literal = this.text.slice(start, this.position);
    if (!NUMBER.test(literal)) throw new MalformedJson();
    return literal;
  }

  private keyword(): JsonNode {
    for (const [word, node] of KEYWORDS) {
      if (this.text.startsWith(word, this.position)) {
        this.position += word.length;
        return node;
      }
    }
    throw new MalformedJson();
  }

  /** Skips whitespace, then consumes `char` if it comes next. */
  private consumeIf(char: string): boolean {
    this.skipWhitespace();
    if (this.text.charAt(this.position) !== char) return false;
    this.position++;
    return true;
  }

  private expect(char: string): void {
    if (!this.consumeIf(char)) throw new MalformedJson();
  }

  private skipWhitespace(): void {
    while (this.position < this.text.length && WHITESPACE.includes(this.text.charAt(this.position))) this.position++;
  }
}
