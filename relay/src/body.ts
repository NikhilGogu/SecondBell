const strictUtf8 = new TextDecoder("utf-8", { fatal: true, ignoreBOM: true });

/**
 * Reads a request or response body as text, or returns undefined once it passes `maxBytes` or when
 * the bytes are not strict UTF-8. A stream that fails rejects, so each caller decides what a body
 * that never fully arrived means. A byte order mark stays in the text, where the JSON reader refuses
 * it, as the app does.
 */
export async function readBoundedText(message: Request | Response, maxBytes: number): Promise<string | undefined> {
  if (Number(message.headers.get("Content-Length")) > maxBytes) return undefined;
  const bytes = await readAtMost(message.body, maxBytes);
  return bytes === undefined ? undefined : decodeStrictUtf8(bytes);
}

function decodeStrictUtf8(bytes: Uint8Array): string | undefined {
  try {
    return strictUtf8.decode(bytes);
  } catch {
    return undefined;
  }
}

/** The stream's bytes, or undefined as soon as they pass `maxBytes`. Leaving the loop early cancels the stream. */
async function readAtMost(stream: ReadableStream<Uint8Array> | null, maxBytes: number): Promise<Uint8Array | undefined> {
  const bytes = new Uint8Array(maxBytes);
  let length = 0;
  if (stream) {
    for await (const chunk of stream) {
      if (length + chunk.byteLength > maxBytes) return undefined;
      bytes.set(chunk, length);
      length += chunk.byteLength;
    }
  }
  return bytes.subarray(0, length);
}
