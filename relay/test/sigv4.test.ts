import { Sha256 } from "@aws-crypto/sha256-js";
import { SignatureV4 } from "@smithy/signature-v4";
import { describe, expect, it } from "vitest";
import { invokeModelUrl } from "../src/bedrock";
import { signAwsRequest } from "../src/sigv4";

// The documented example credentials from AWS's Signature Version 4 test suite.
const CREDENTIALS = { accessKeyId: "AKIDEXAMPLE", secretAccessKey: "wJalrXUtnFEMI/K7MDENG+bPxRfiCYEXAMPLEKEY" };

describe("signAwsRequest", () => {
  it("reproduces the AWS test suite's get-vanilla signature", async () => {
    const headers = await signAwsRequest({
      method: "GET",
      url: new URL("https://example.amazonaws.com/"),
      headers: {},
      body: "",
      region: "us-east-1",
      service: "service",
      credentials: CREDENTIALS,
      date: new Date("2015-08-30T12:36:00Z"),
    });
    expect(headers).toEqual({
      "x-amz-date": "20150830T123600Z",
      authorization:
        "AWS4-HMAC-SHA256 Credential=AKIDEXAMPLE/20150830/us-east-1/service/aws4_request, " +
        "SignedHeaders=host;x-amz-date, Signature=5fa00fa31553b73ebf1942676e86291e8372ff2a2260956d9b8aae1d763fbf31",
    });
  });

  // Computed offline with botocore 1.43.75, the AWS CLI's signer: SigV4Auth(credentials, "bedrock", "eu-west-2")
  // over this request, with its clock fixed at 2026-12-06T12:00:00Z.
  it("matches an independent botocore vector for Bedrock with an encoded model ID and temporary credentials", async () => {
    const url = invokeModelUrl("eu-west-2", "eu.anthropic.claude-haiku-4-5-20251001-v1:0");
    const headers = await signAwsRequest({
      method: "POST",
      url,
      headers: { accept: "application/json", "content-type": "application/json" },
      body: '{"anthropic_version":"bedrock-2023-05-31","max_tokens":256,"messages":[]}',
      region: "eu-west-2",
      service: "bedrock",
      credentials: { ...CREDENTIALS, sessionToken: "session-token-example" },
      date: new Date("2026-12-06T12:00:00Z"),
    });

    expect(url.pathname).toBe("/model/eu.anthropic.claude-haiku-4-5-20251001-v1%3A0/invoke");
    expect(headers).toEqual({
      accept: "application/json",
      "content-type": "application/json",
      "x-amz-date": "20261206T120000Z",
      "x-amz-security-token": "session-token-example",
      authorization:
        "AWS4-HMAC-SHA256 Credential=AKIDEXAMPLE/20261206/eu-west-2/bedrock/aws4_request, " +
        "SignedHeaders=accept;content-type;host;x-amz-date;x-amz-security-token, " +
        "Signature=5f209a4f50274dce7d1907a95017b62336720fafb26e402bff29ea1b408a3bf9",
    });
  });

  it("agrees with the AWS SDK signer on a Bedrock call with a session token and a colon in the model ID", async () => {
    const url = new URL("https://bedrock-runtime.eu-west-2.amazonaws.com/model/eu.anthropic.claude-haiku-4-5-20251001-v1%3A0/invoke");
    const body = JSON.stringify({ anthropic_version: "bedrock-2023-05-31", max_tokens: 256, messages: [] });
    const credentials = { ...CREDENTIALS, sessionToken: "session-token-example" };
    const date = new Date("2026-12-06T12:00:00Z");
    const headers = { accept: "application/json", "content-type": "application/json" };

    const ours = await signAwsRequest({ method: "POST", url, headers, body, region: "eu-west-2", service: "bedrock", credentials, date });
    const sdk = await new SignatureV4({ service: "bedrock", region: "eu-west-2", credentials, sha256: Sha256, applyChecksum: false }).sign(
      { method: "POST", protocol: "https:", hostname: url.hostname, path: url.pathname, query: {}, headers: { ...headers, host: url.hostname }, body },
      { signingDate: date },
    );

    expect(ours.authorization).toBe(sdk.headers.authorization);
    expect(ours["x-amz-security-token"]).toBe("session-token-example");
  });
});
