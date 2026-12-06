import { createProvider, isLive, readLimits, type Env } from "./config";
import { handleDeskRequest, type LiveRelay } from "./relay";

export { QuotaLedger } from "./quota";

export default {
  fetch(request, env) {
    return handleDeskRequest(request, () => openLive(env, new URL(request.url).hostname));
  },
} satisfies ExportedHandler<Env>;

/** Wires a Live request from the environment. None of this runs while the kill switch is off. */
function openLive(env: Env, hostname: string): LiveRelay | undefined {
  if (!isLive(env)) return undefined;
  const provider = createProvider(env, hostname);
  const timeoutMs = readLimits(env).providerTimeoutMs;
  // One ledger holds every counter, so a single transaction sees them all.
  const ledger = env.QUOTA.get(env.QUOTA.idFromName("demo"));
  return {
    provider,
    timeoutMs,
    quota: {
      reserve: (client) => ledger.reserve(client),
      release: (leaseId) => ledger.release(leaseId),
    },
  };
}
