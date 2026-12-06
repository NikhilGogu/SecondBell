import { bedrockProvider, type BedrockSettings } from "./bedrock";
import { fakeProvider, type DeskProvider } from "./provider";
import type { QuotaLedger } from "./quota";

/** Bindings from wrangler.jsonc. Every value arrives as text; the AWS secrets exist only after Gate 2 (RUNBOOK.md). */
export interface Env {
  /** The Live kill switch: only the exact value "on" lets a request reach a provider. */
  LIVE?: string;
  PROVIDER?: string;
  CLIENT_LIMIT?: string;
  CLIENT_WINDOW_SECONDS?: string;
  GLOBAL_LIMIT?: string;
  MAX_IN_FLIGHT?: string;
  PROVIDER_TIMEOUT_MS?: string;
  BEDROCK_REGION?: string;
  BEDROCK_MODEL_ID?: string;
  AWS_ACCESS_KEY_ID?: string;
  AWS_SECRET_ACCESS_KEY?: string;
  AWS_SESSION_TOKEN?: string;
  QUOTA: DurableObjectNamespace<QuotaLedger>;
}

/** Live settings are missing or out of range, so the relay stays closed. */
export class ConfigError extends Error {}

export interface Limits {
  clientLimit: number;
  clientWindowMs: number;
  globalLimit: number;
  maxInFlight: number;
  providerTimeoutMs: number;
}

type LimitName = "CLIENT_LIMIT" | "CLIENT_WINDOW_SECONDS" | "GLOBAL_LIMIT" | "MAX_IN_FLIGHT" | "PROVIDER_TIMEOUT_MS";

// The Android emulator reaches its host's loopback at 10.0.2.2.
const LOCAL_HOSTS = new Set(["localhost", "127.0.0.1", "[::1]", "10.0.2.2"]);

export function isLive(env: Env): boolean {
  return env.LIVE === "on";
}

/** Reads the operator's limits. Values outside these hard ceilings are refused, never clamped. */
export function readLimits(env: Env): Limits {
  return {
    clientLimit: boundedInteger(env, "CLIENT_LIMIT", 1, 20),
    clientWindowMs: boundedInteger(env, "CLIENT_WINDOW_SECONDS", 60, 86_400) * 1000,
    globalLimit: boundedInteger(env, "GLOBAL_LIMIT", 1, 500),
    maxInFlight: boundedInteger(env, "MAX_IN_FLIGHT", 1, 4),
    providerTimeoutMs: boundedInteger(env, "PROVIDER_TIMEOUT_MS", 1000, 20_000),
  };
}

/** The provider PROVIDER names. The fake answers local runs only, so a deployed relay cannot pass it off as Live. */
export function createProvider(env: Env, hostname: string): DeskProvider {
  if (env.PROVIDER === "bedrock") return bedrockProvider(readBedrockSettings(env));
  if (env.PROVIDER === "fake" && LOCAL_HOSTS.has(hostname)) return fakeProvider;
  throw new ConfigError("PROVIDER must be bedrock, or fake on a local run");
}

function readBedrockSettings(env: Env): BedrockSettings {
  const { BEDROCK_REGION: region, BEDROCK_MODEL_ID: modelId } = env;
  const { AWS_ACCESS_KEY_ID: accessKeyId, AWS_SECRET_ACCESS_KEY: secretAccessKey, AWS_SESSION_TOKEN: sessionToken } = env;
  if (!region || !/^[a-z]{2}(-[a-z]+)+-\d+$/.test(region)) throw new ConfigError("BEDROCK_REGION must be an AWS region");
  if (!modelId || !accessKeyId || !secretAccessKey) {
    throw new ConfigError("Bedrock needs BEDROCK_MODEL_ID, AWS_ACCESS_KEY_ID and AWS_SECRET_ACCESS_KEY");
  }
  return { region, modelId, credentials: { accessKeyId, secretAccessKey, sessionToken: sessionToken || undefined } };
}

function boundedInteger(env: Env, name: LimitName, min: number, max: number): number {
  const raw = env[name] ?? "";
  const value = Number(raw);
  if (!/^\d+$/.test(raw) || value < min || value > max) {
    throw new ConfigError(`${name} must be a whole number from ${min} to ${max}`);
  }
  return value;
}
