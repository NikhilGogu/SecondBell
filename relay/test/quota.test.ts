import { DatabaseSync } from "node:sqlite";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { ConfigError } from "../src/config";
import { QuotaLedger } from "../src/quota";
import { testEnv } from "./support/harness";
import { sqliteState } from "./support/sqlite-state";

/** One quick provider call: reserve, then release at once if granted. */
function call(ledger: QuotaLedger, client: string): string {
  const reservation = ledger.reserve(client);
  if (!reservation.granted) return reservation.reason;
  ledger.release(reservation.leaseId);
  return "granted";
}

describe("QuotaLedger", () => {
  beforeEach(() => {
    vi.useFakeTimers();
    vi.setSystemTime(new Date("2026-12-06T12:00:00Z"));
  });

  afterEach(() => {
    vi.useRealTimers();
  });

  it("slides each client's window", () => {
    const ledger = new QuotaLedger(sqliteState(), testEnv({ CLIENT_LIMIT: "2", CLIENT_WINDOW_SECONDS: "60" }));
    expect([call(ledger, "a"), call(ledger, "a"), call(ledger, "a"), call(ledger, "b")]).toEqual([
      "granted",
      "granted",
      "client",
      "granted",
    ]);

    vi.advanceTimersByTime(60_001);
    expect(call(ledger, "a")).toBe("granted");
  });

  it("never grants more than the lifetime allowance, whatever the client or the day", () => {
    const ledger = new QuotaLedger(sqliteState(), testEnv({ GLOBAL_LIMIT: "3" }));
    expect(["a", "b", "c", "d"].map((client) => call(ledger, client))).toEqual([
      "granted",
      "granted",
      "granted",
      "allowance",
    ]);

    vi.advanceTimersByTime(7 * 86_400_000);
    expect(call(ledger, "e")).toBe("allowance");
  });

  it("caps leases in flight and reclaims one its holder never released", () => {
    const ledger = new QuotaLedger(sqliteState(), testEnv({ MAX_IN_FLIGHT: "1", PROVIDER_TIMEOUT_MS: "8000" }));
    expect(ledger.reserve("a").granted).toBe(true);
    expect(call(ledger, "b")).toBe("busy");

    vi.advanceTimersByTime(8_000 + 5_000);
    expect(call(ledger, "b")).toBe("granted");
  });

  it("keeps its counts when the object restarts", () => {
    const db = new DatabaseSync(":memory:");
    const env = testEnv({ GLOBAL_LIMIT: "2" });
    expect(call(new QuotaLedger(sqliteState(db), env), "a")).toBe("granted");

    const restarted = new QuotaLedger(sqliteState(db), env);
    expect([call(restarted, "b"), call(restarted, "c")]).toEqual(["granted", "allowance"]);
  });

  it.each([{ CLIENT_LIMIT: "lots" }, { GLOBAL_LIMIT: "501" }, { MAX_IN_FLIGHT: undefined }, { PROVIDER_TIMEOUT_MS: "60000" }])(
    "grants nothing when its limits are misconfigured (%o)",
    (overrides) => {
      const ledger = new QuotaLedger(sqliteState(), testEnv(overrides));
      expect(() => ledger.reserve("a")).toThrow(ConfigError);
    },
  );
});
