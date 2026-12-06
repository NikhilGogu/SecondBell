import { describe, expect, it } from "vitest";
import { readBoundedText } from "../src/body";
import { cutOff } from "./support/harness";

function streamOf(...chunks: Uint8Array[]): ReadableStream<Uint8Array> {
  return new ReadableStream({
    start(controller) {
      for (const chunk of chunks) controller.enqueue(chunk);
      controller.close();
    },
  });
}

describe("readBoundedText", () => {
  it("reads a body up to the cap", async () => {
    expect(await readBoundedText(new Response("12345"), 5)).toBe("12345");
  });

  it("refuses a body over the cap, whether declared or streamed", async () => {
    const declared = new Response("1", { headers: { "Content-Length": "6" } });
    const streamed = new Response(streamOf(new TextEncoder().encode("123"), new TextEncoder().encode("456")));
    expect(await readBoundedText(declared, 5)).toBeUndefined();
    expect(await readBoundedText(streamed, 5)).toBeUndefined();
  });

  it("refuses bytes that are not strict UTF-8 instead of replacing them", async () => {
    for (const bytes of [[0x7b, 0xff, 0x7d], [0xc0, 0xaf], [0xed, 0xa0, 0x80]]) {
      expect(await readBoundedText(new Response(new Uint8Array(bytes)), 16)).toBeUndefined();
    }
  });

  it("keeps a byte order mark, so the JSON reader can refuse it", async () => {
    expect(await readBoundedText(new Response(new Uint8Array([0xef, 0xbb, 0xbf, 0x7b, 0x7d])), 16)).toBe("﻿{}");
  });

  it("rejects with the stream's own error when the body is cut off, leaving its meaning to the caller", async () => {
    const lost = new TypeError("Network connection lost.");
    await expect(readBoundedText(new Response(cutOff('{"content":', lost)), 64)).rejects.toBe(lost);
  });
});
