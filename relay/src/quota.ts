import { DurableObject } from "cloudflare:workers";
import { readLimits, type Env } from "./config";

export type Reservation =
  | { granted: true; leaseId: string }
  | { granted: false; reason: "allowance" | "client" | "busy" };

/**
 * How long a lease outlives the provider deadline. A call the relay stopped waiting for keeps its
 * slot until then, which limits relay attempts in flight; it does not prove the provider stopped.
 */
const LEASE_GRACE_MS = 5_000;

const SCHEMA = `
  CREATE TABLE IF NOT EXISTS calls (client TEXT NOT NULL, at INTEGER NOT NULL);
  CREATE INDEX IF NOT EXISTS calls_by_client ON calls (client, at);
  CREATE TABLE IF NOT EXISTS leases (id TEXT PRIMARY KEY, expires_at INTEGER NOT NULL);
  CREATE TABLE IF NOT EXISTS allowance (id INTEGER PRIMARY KEY CHECK (id = 1), used INTEGER NOT NULL);
  INSERT OR IGNORE INTO allowance (id, used) VALUES (1, 0);
`;

/**
 * The one record of Live usage: a sliding window per client, a lifetime allowance for the whole
 * demo and a cap on relay attempts in flight. The allowance is spent at reservation and never
 * refunded. A Durable Object runs one call at a time, and each reservation checks and records in a
 * single synchronous transaction, so two requests can never both take the last slot.
 */
export class QuotaLedger extends DurableObject<Env> {
  private readonly sql: SqlStorage;

  constructor(ctx: DurableObjectState, env: Env) {
    super(ctx, env);
    this.sql = ctx.storage.sql;
    this.sql.exec(SCHEMA);
  }

  /** Throws when the limits are misconfigured, which the Worker treats as closed. */
  reserve(client: string): Reservation {
    const limits = readLimits(this.env);
    const now = Date.now();
    return this.ctx.storage.transactionSync((): Reservation => {
      this.sql.exec("DELETE FROM calls WHERE at <= ?", now - limits.clientWindowMs);
      this.sql.exec("DELETE FROM leases WHERE expires_at <= ?", now);
      if (this.count("SELECT used AS n FROM allowance") >= limits.globalLimit) return denied("allowance");
      if (this.count("SELECT COUNT(*) AS n FROM calls WHERE client = ?", client) >= limits.clientLimit) {
        return denied("client");
      }
      if (this.count("SELECT COUNT(*) AS n FROM leases") >= limits.maxInFlight) return denied("busy");
      const leaseId = crypto.randomUUID();
      this.sql.exec("INSERT INTO calls (client, at) VALUES (?, ?)", client, now);
      this.sql.exec("UPDATE allowance SET used = used + 1");
      this.sql.exec(
        "INSERT INTO leases (id, expires_at) VALUES (?, ?)",
        leaseId,
        now + limits.providerTimeoutMs + LEASE_GRACE_MS,
      );
      return { granted: true, leaseId };
    });
  }

  /** Frees a slot before its lease expires, once the relay knows the provider call is over. */
  release(leaseId: string): void {
    this.sql.exec("DELETE FROM leases WHERE id = ?", leaseId);
  }

  private count(query: string, ...bindings: SqlStorageValue[]): number {
    return this.sql.exec<{ n: number }>(query, ...bindings).one().n;
  }
}

function denied(reason: "allowance" | "client" | "busy"): Reservation {
  return { granted: false, reason };
}
