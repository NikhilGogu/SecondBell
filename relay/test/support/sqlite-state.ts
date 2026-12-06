import { DatabaseSync, type SQLInputValue } from "node:sqlite";

/**
 * The slice of a Durable Object's state that QuotaLedger uses, backed by Node's built-in SQLite so
 * the ledger's real SQL runs in tests. Passing the same database twice models a restart.
 */
export function sqliteState(db = new DatabaseSync(":memory:")) {
  return {
    storage: {
      sql: {
        exec(query: string, ...bindings: SQLInputValue[]) {
          const rows = run(db, query, bindings);
          return {
            toArray: () => rows,
            one() {
              if (rows.length !== 1) throw new Error(`Expected one row, got ${rows.length}`);
              return rows[0];
            },
          };
        },
      },
      transactionSync<T>(closure: () => T): T {
        db.exec("BEGIN");
        try {
          const result = closure();
          db.exec("COMMIT");
          return result;
        } catch (error) {
          db.exec("ROLLBACK");
          throw error;
        }
      },
    },
  };
}

function run(db: DatabaseSync, query: string, bindings: SQLInputValue[]): unknown[] {
  if (/^\s*select/i.test(query)) return db.prepare(query).all(...bindings);
  if (bindings.length > 0) db.prepare(query).run(...bindings);
  else db.exec(query); // may hold several statements, like the schema
  return [];
}
