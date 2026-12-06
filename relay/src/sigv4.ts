import { sha256Hex, toHex, utf8 } from "./hash";

export interface AwsCredentials {
  accessKeyId: string;
  secretAccessKey: string;
  sessionToken?: string;
}

export interface SigningRequest {
  method: string;
  /** The URL as it will be sent: path already percent-encoded, no query string. */
  url: URL;
  /** Further headers to sign and send, with lower-case names. */
  headers: Record<string, string>;
  body: string;
  region: string;
  service: string;
  credentials: AwsCredentials;
  date: Date;
}

/**
 * Signs a request with AWS Signature Version 4 and returns the headers to send with it.
 * Host is signed but not returned, because the runtime sets it from the URL.
 */
export async function signAwsRequest(request: SigningRequest): Promise<Record<string, string>> {
  const { method, url, body, region, service, credentials, date } = request;
  if (url.search) throw new Error("Query strings are not supported");
  const amzDate = date.toISOString().replace(/[-:]|\.\d{3}/g, "");
  const scope = `${amzDate.slice(0, 8)}/${region}/${service}/aws4_request`;
  const sent: Record<string, string> = { ...request.headers, "x-amz-date": amzDate };
  if (credentials.sessionToken) sent["x-amz-security-token"] = credentials.sessionToken;
  const signed: Record<string, string> = { ...sent, host: url.host };
  const names = Object.keys(signed).sort();
  const signedHeaders = names.join(";");
  const canonicalRequest = [
    method,
    canonicalPath(url.pathname),
    "",
    names.map((name) => `${name}:${signed[name].trim().replace(/\s+/g, " ")}\n`).join(""),
    signedHeaders,
    await sha256Hex(body),
  ].join("\n");
  const stringToSign = ["AWS4-HMAC-SHA256", amzDate, scope, await sha256Hex(canonicalRequest)].join("\n");
  const signature = toHex(await hmac(await signingKey(credentials.secretAccessKey, scope), stringToSign));
  return {
    ...sent,
    authorization: `AWS4-HMAC-SHA256 Credential=${credentials.accessKeyId}/${scope}, SignedHeaders=${signedHeaders}, Signature=${signature}`,
  };
}

/** Every service but S3 signs each path segment encoded a second time. */
function canonicalPath(path: string): string {
  return path
    .split("/")
    .map((segment) =>
      encodeURIComponent(segment).replace(/[!'()*]/g, (char) => `%${char.charCodeAt(0).toString(16).toUpperCase()}`),
    )
    .join("/");
}

/** Derives the signing key by chaining HMACs over the scope: date, region, service, aws4_request. */
async function signingKey(secret: string, scope: string): Promise<ArrayBuffer | Uint8Array> {
  let key: ArrayBuffer | Uint8Array = utf8(`AWS4${secret}`);
  for (const part of scope.split("/")) key = await hmac(key, part);
  return key;
}

async function hmac(key: ArrayBuffer | Uint8Array, data: string): Promise<ArrayBuffer> {
  const cryptoKey = await crypto.subtle.importKey("raw", key, { name: "HMAC", hash: "SHA-256" }, false, ["sign"]);
  return crypto.subtle.sign("HMAC", cryptoKey, utf8(data));
}
