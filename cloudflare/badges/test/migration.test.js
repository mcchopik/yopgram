import assert from "node:assert/strict";
import { test } from "node:test";
import { applyMigration, migrations, SqliteD1 } from "./helpers/sqlite-d1.js";

test("all three shards apply the same migrations and have no legacy plaintext columns", (t) => {
  for (let shard = 0; shard < 3; shard++) {
    const db = new SqliteD1();
    t.after(() => db.close());
    const tables = db.sqlite.prepare("SELECT name, sql FROM sqlite_schema WHERE type = 'table'").all();
    assert.deepEqual(tables.map(({ name }) => name).sort(), [
      "badge_audit", "badge_records", "badge_requests", "request_rate_limits", "sqlite_sequence", "storage_metadata",
    ]);
    for (const { sql } of tables) {
      assert.doesNotMatch(sql, /telegram_user_id|badge_id|label|color|awarded_by|is_public/);
    }
    const insert = db.sqlite.prepare("INSERT INTO badge_records (user_key, badge_key, payload) VALUES (?, ?, ?)");
    const valid = ["a".repeat(64), "b".repeat(64), `1.${"x".repeat(16)}.${"x".repeat(32)}`];
    insert.run(...valid);
    assert.throws(() => insert.run(...valid), /UNIQUE constraint/);
    for (const [index, value] of [[0, "123456789"], [0, "z".repeat(64)], [1, "supporter"], [2, "Supporter"], [2, "x".repeat(16385)]]) {
      const row = [...valid];
      row[index] = value;
      assert.throws(() => insert.run(...row), /CHECK constraint/);
    }
  }
});

test("upgrade refuses to discard a populated legacy database and rolls back", (t) => {
  const db = new SqliteD1({ migrate: false });
  t.after(() => db.close());
  applyMigration(db.sqlite, migrations[0]);
  db.sqlite.prepare(`INSERT INTO badge_assignments (telegram_user_id, badge_id, label, color)
    VALUES (?, ?, ?, ?)`).run("123456789", "supporter", "Supporter", "#16A34A");
  assert.throws(() => applyMigration(db.sqlite, migrations[1]), /CHECK constraint/);
  assert.equal(db.sqlite.prepare("SELECT count(*) AS n FROM badge_assignments").get().n, 1);
  assert.equal(db.sqlite.prepare("SELECT count(*) AS n FROM sqlite_schema WHERE name = 'legacy_badges_must_be_migrated'").get().n, 0);
  assert.equal(db.sqlite.prepare("SELECT count(*) AS n FROM sqlite_schema WHERE name = 'badge_records'").get().n, 0);
});
