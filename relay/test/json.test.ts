import { describe, expect, it } from "vitest";
import { field, parseStrictJson, stringOf, wholeNumberOf, type JsonValue } from "../src/json";

function itemsOf(value: JsonValue | undefined): readonly JsonValue[] {
  return value?.kind === "array" ? value.items : [];
}

describe("parseStrictJson", () => {
  it("keeps each number's literal and each value's exact source text", () => {
    const text = ` {"numbers": [3, 3.0, 3e0, -2], "text" : "x\\u0041\\n", "none":null} `;
    const value = parseStrictJson(text);

    const numbers = itemsOf(field(value, "numbers"));
    expect(numbers.map((item) => text.slice(item.start, item.end))).toEqual(["3", "3.0", "3e0", "-2"]);
    expect(numbers.map(wholeNumberOf)).toEqual([3, undefined, undefined, -2]);
    expect(stringOf(field(value, "text"))).toBe("xA\n");
    expect(field(value, "none")?.kind).toBe("null");
    expect(text.slice(value?.start, value?.end)).toBe(text.trim());
  });

  it.each([
    ["a repeated field name", `{"v":1,"v":2}`],
    ["a field name repeated through an escape", `{"v":1,"\\u0076":1}`],
    ["a byte order mark", `﻿{}`],
    ["a trailing comma", `[1,]`],
    ["a comment", `{} // done`],
    ["content after the value", `{} {}`],
    ["a leading zero", `[01]`],
    ["a bare minus sign", `[-]`],
    ["a raw control character in a string", `["a\tb"]`],
    ["an unknown escape", `["\\x41"]`],
    ["a short unicode escape", `["\\u004"]`],
    ["single quotes", `{'v':1}`],
    ["an unterminated string", `["abc`],
    ["an empty text", ""],
    ["17 levels of nesting", "[".repeat(17) + "]".repeat(17)],
  ])("refuses %s, as the app's reader does", (_, text) => {
    expect(parseStrictJson(text)).toBeUndefined();
  });

  it("accepts 16 levels of nesting, the app's limit", () => {
    expect(parseStrictJson("[".repeat(16) + "]".repeat(16))).toBeDefined();
  });
});
