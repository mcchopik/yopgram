import { readFileSync, readdirSync } from "node:fs";
import { DatabaseSync } from "node:sqlite";

const directory = new URL("../../migrations/", import.meta.url);
export const migrations = readdirSync(directory).filter((name) => name.endsWith(".sql")).sort()
  .map((name) => readFileSync(new URL(name, directory), "utf8"));

export function applyMigration(sqlite, sql) {
  sqlite.exec("BEGIN");
  try {
    sqlite.exec(sql);
    sqlite.exec("COMMIT");
  } catch (error) {
    sqlite.exec("ROLLBACK");
    throw error;
  }
}

// Exercise the real migration and SQL through the subset of D1 used by the Worker.
export class SqliteD1 {
  constructor({ migrate = true } = {}) {
    this.sqlite = new DatabaseSync(":memory:");
    if (migrate) migrations.forEach((sql) => applyMigration(this.sqlite, sql));
    this.calls = [];
  }

  prepare(sql) {
    const statement = this.sqlite.prepare(sql);
    const execute = (parameters) => {
      const perform = (method) => {
        this.calls.push({ sql, parameters, method });
        if (method === "all") return { success: true, results: statement.all(...parameters) };
        const result = statement.run(...parameters);
        return { success: true, results: [], meta: { changes: result.changes } };
      };
      return {
        all: async () => perform("all"),
        run: async () => perform("run"),
        executeBatch: () => perform("run"),
      };
    };
    return { ...execute([]), bind: (...parameters) => execute(parameters) };
  }

  async batch(statements) {
    this.sqlite.exec("BEGIN");
    try {
      const results = statements.map((statement) => statement.executeBatch());
      this.sqlite.exec("COMMIT");
      return results;
    } catch (error) {
      this.sqlite.exec("ROLLBACK");
      throw error;
    }
  }

  close() {
    this.sqlite.close();
  }
}
