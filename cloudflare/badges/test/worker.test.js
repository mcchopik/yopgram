import assert from "node:assert/strict";
import { test } from "node:test";
import worker from "../src/worker.js";
import { createVault, shardFor } from "../src/crypto.js";
import { SqliteD1 } from "./helpers/sqlite-d1.js";

// Public fixtures, never deployment credentials.
const TEST_TOKEN = "unit-test-only-token-with-at-least-32-characters";
const TEST_INDEX_KEY = "11".repeat(32);
const TEST_ENCRYPTION_KEY = "22".repeat(32);
const USER_ID = "123456789";
const COLLECTION = `/v1/badges/${USER_ID}`;
const AUTH = { Authorization: `Bearer ${TEST_TOKEN}` };
const BADGE = { id: "supporter", label: "Supporter", color: "#16a34a", awarded_by: "Yopgram team", identity_verified: true };

function fixture(t) {
  const shards = Array.from({ length: 3 }, () => new SqliteD1());
  t.after(() => shards.forEach((db) => db.close()));
  const env = {
    DB_0: shards[0], DB_1: shards[1], DB_2: shards[2], BADGE_ADMIN_TOKEN: TEST_TOKEN,
    BADGE_INDEX_KEY: TEST_INDEX_KEY, BADGE_ENCRYPTION_KEY: TEST_ENCRYPTION_KEY,
  };
  const request = (path = COLLECTION, options = {}, bindings = env) => {
    return worker.fetch(new Request(`https://badges.example${path}`, options), bindings);
  };
  const post = (badge = BADGE, path = COLLECTION, options = {}, bindings = env) => request(path, {
    method: "POST", body: JSON.stringify(badge), ...options,
    headers: { ...AUTH, "Content-Type": "application/json", ...options.headers },
  }, bindings);
  const submit = (userId = USER_ID, badgeId = "supporter", options = {}, bindings = env) => request("/v1/requests", {
    method: "POST", body: JSON.stringify({ telegram_user_id: userId, badge_id: badgeId }), ...options,
    headers: { "Content-Type": "application/json", "CF-Connecting-IP": "192.0.2.1", ...options.headers },
  }, bindings);
  const adminGet = (path) => request(path, { headers: AUTH });
  return { shards, env, request, post, submit, adminGet };
}

function allRows(shards, table) {
  return shards.flatMap((db) => db.sqlite.prepare(`SELECT * FROM ${table}`).all());
}

function allCalls(shards) {
  return shards.flatMap((db) => db.calls);
}

async function errorResponse(response, status, code) {
  assert.equal(response.status, status);
  assert.equal(response.headers.get("Content-Type"), "application/json; charset=utf-8");
  assert.equal(response.headers.get("Cache-Control"), "no-store");
  const body = await response.json();
  assert.equal(body.error.code, code);
  assert.equal(typeof body.error.message, "string");
  return body;
}

async function badgeRecord(env, userId = USER_ID, badgeId = "supporter") {
  const vault = await createVault(env);
  const userKey = await vault.lookup("user", userId);
  const badgeKey = await vault.lookup("badge", userId, badgeId);
  const shard = shardFor(userKey);
  const db = env[`DB_${shard}`];
  const row = db.sqlite.prepare("SELECT payload FROM badge_records WHERE user_key = ? AND badge_key = ?").get(userKey, badgeKey);
  return { vault, userKey, badgeKey, shard, db, row };
}

async function editBadge(env, badgeId, edit) {
  const { vault, userKey, badgeKey, shard, db, row } = await badgeRecord(env, USER_ID, badgeId);
  const data = await vault.decrypt("badge", shard, [userKey, badgeKey], row.payload);
  edit(data);
  const payload = await vault.encrypt("badge", shard, [userKey, badgeKey], data);
  db.sqlite.prepare("UPDATE badge_records SET payload = ? WHERE user_key = ? AND badge_key = ?").run(payload, userKey, badgeKey);
}

test("public GET returns only badges, works without admin credentials, and never registers a user", async (t) => {
  const { env, shards, request } = fixture(t);
  const response = await request(COLLECTION, {}, { ...env, BADGE_ADMIN_TOKEN: undefined });
  assert.equal(response.status, 200);
  assert.deepEqual(await response.json(), { badges: [] });
  assert.equal(response.headers.get("Access-Control-Allow-Origin"), "*");
  assert.equal(response.headers.get("X-Content-Type-Options"), "nosniff");
  assert.equal(allRows(shards, "badge_records").length, 0);
  assert.equal(allRows(shards, "badge_requests").length, 0);
  assert.equal(allRows(shards, "badge_audit").length, 0);
  assert.equal(allRows(shards, "storage_metadata").length, 3);
});

test("admin awards and updates badges with public attribution and user isolation", async (t) => {
  const { shards, post, request, adminGet, env } = fixture(t);
  const response = await post();
  assert.equal(response.status, 200);
  assert.equal(response.headers.get("Access-Control-Allow-Origin"), null);
  const normalized = { id: "supporter", label: "Supporter", color: "#16A34A", awarded_by: "Yopgram team", is_public: true, expires_at: null };
  assert.deepEqual(await response.json(), { badge: normalized });
  assert.equal((await post({ ...BADGE, label: "Updated" })).status, 200);
  assert.equal((await post({ ...BADGE, label: "Other user" }, "/v1/badges/2")).status, 200);
  assert.deepEqual(await (await request()).json(), {
    badges: [{ id: "supporter", label: "Updated", color: "#16A34A", awarded_by: "Yopgram team", expires_at: null }],
  });
  assert.equal(allRows(shards, "badge_records").length, 2);
  assert.equal(allRows(shards, "badge_audit").length, 3);
  const { shard } = await badgeRecord(env);
  const auditResponse = await adminGet(`/v1/admin/audit?shard=${shard}`);
  assert.equal(auditResponse.headers.get("Access-Control-Allow-Origin"), null);
  const body = await auditResponse.json();
  const audit = body.audit.find((entry) => entry.telegram_user_id === USER_ID);
  assert.equal(audit.action, "award");
  assert.equal(audit.identity_verified, true);
  assert.equal(audit.badge.awarded_by, "Yopgram team");
});

test("public responses filter private, expired, internal and account/profile fields", async (t) => {
  const { env, post, request } = fixture(t);
  const now = Math.floor(Date.now() / 1000);
  for (const badge of [
    { ...BADGE, id: "zeta", expires_at: now + 3600 },
    { ...BADGE, id: "alpha" }, { ...BADGE, id: "private", is_public: false },
    { ...BADGE, id: "expired" }, { ...BADGE, id: "boundary" },
  ]) assert.equal((await post(badge)).status, 200);
  await editBadge(env, "expired", (data) => { data.badge.expires_at = now - 1; });
  await editBadge(env, "boundary", (data) => { data.badge.expires_at = now; });
  await editBadge(env, "alpha", (data) => {
    data.profile = { phone: "+15555555555", first_name: "Private Name", username: "private_account" };
    data.badge.account_profile = data.profile;
    data.badge.telegram_user_id = USER_ID;
    data.badge.identity_verified = true;
    data.badge.admin_note = "secret verification note";
  });
  const body = await (await request()).json();
  assert.deepEqual(Object.keys(body), ["badges"]);
  assert.deepEqual(body.badges.map((badge) => badge.id), ["alpha", "zeta"]);
  assert.deepEqual(Object.keys(body.badges[0]).sort(), ["awarded_by", "color", "expires_at", "id", "label"]);
  for (const privateValue of [USER_ID, "Private Name", "private_account", "+15555555555", "secret verification note"]) {
    assert.ok(!JSON.stringify(body).includes(privateValue));
  }
  assert.equal((await post({ ...BADGE, id: "alpha", is_public: false })).status, 200);
  assert.equal((await post({ ...BADGE, id: "private", is_public: true })).status, 200);
  assert.deepEqual((await (await request()).json()).badges.map((badge) => badge.id), ["private", "zeta"]);
});

test("DELETE is idempotent, isolates users and records encrypted revocation audits", async (t) => {
  const { shards, request, post } = fixture(t);
  await post();
  await post(BADGE, "/v1/badges/2");
  for (let attempt = 0; attempt < 2; attempt++) {
    const response = await request(`${COLLECTION}/supporter`, { method: "DELETE", headers: AUTH });
    assert.equal(response.status, 200);
    assert.deepEqual(await response.json(), { ok: true });
    assert.equal(response.headers.get("Access-Control-Allow-Origin"), null);
  }
  assert.deepEqual((await (await request()).json()).badges, []);
  assert.equal((await (await request("/v1/badges/2")).json()).badges.length, 1);
  assert.equal(allRows(shards, "badge_audit").length, 4);
});

test("IDs, badge fields, request contents, attribution and IPs never appear in SQL rows or bound values", async (t) => {
  const { shards, post, submit, adminGet, env } = fixture(t);
  const label = "x'); DROP TABLE badge_records; --";
  assert.equal((await post({ ...BADGE, label })).status, 200);
  assert.equal((await submit()).status, 202);
  const { shard } = await badgeRecord(env);
  assert.equal((await adminGet(`/v1/admin/requests?shard=${shard}`)).status, 200);
  const stored = JSON.stringify(["badge_records", "badge_requests", "badge_audit", "request_rate_limits", "storage_metadata"]
    .flatMap((table) => allRows(shards, table)));
  const calls = JSON.stringify(allCalls(shards));
  for (const cleartext of [USER_ID, "supporter", label, "#16A34A", BADGE.awarded_by, "192.0.2.1", TEST_TOKEN, TEST_INDEX_KEY, TEST_ENCRYPTION_KEY]) {
    assert.ok(!stored.includes(cleartext), `SQL rows exposed ${cleartext}`);
    assert.ok(!calls.includes(cleartext), `SQL statement/parameters exposed ${cleartext}`);
  }
  for (const row of allRows(shards, "badge_records")) {
    assert.match(row.user_key, /^[0-9a-f]{64}$/);
    assert.match(row.badge_key, /^[0-9a-f]{64}$/);
    assert.match(row.payload, /^1\.[A-Za-z0-9_-]{16}\.[A-Za-z0-9_-]+$/);
  }
});

test("user records route deterministically across three independent databases", async (t) => {
  const { shards, env, post, submit, request } = fixture(t);
  const vault = await createVault(env);
  const targets = new Map();
  for (let id = 1; targets.size < 3; id++) {
    const userId = String(id);
    const userKey = await vault.lookup("user", userId);
    targets.set(shardFor(userKey), { userId, userKey });
  }
  for (const [shard, { userId, userKey }] of targets) {
    assert.equal((await post(BADGE, `/v1/badges/${userId}`)).status, 200);
    assert.equal((await submit(userId)).status, 202);
    assert.equal((await (await request(`/v1/badges/${userId}`)).json()).badges.length, 1);
    for (let other = 0; other < 3; other++) {
      for (const table of ["badge_records", "badge_requests"]) {
        const count = shards[other].sqlite.prepare(`SELECT count(*) AS n FROM ${table} WHERE user_key = ?`).get(userKey).n;
        assert.equal(count, other === shard ? 1 : 0);
      }
    }
  }
  assert.deepEqual(shards.map((db) => db.sqlite.prepare("SELECT count(*) AS n FROM badge_audit").get().n), [1, 1, 1]);
});

test("ciphertext tampering and wrong AES or HMAC keys fail closed without leaking data", async (t) => {
  const { env, post, request } = fixture(t);
  t.mock.method(console, "error", () => {});
  await post();
  for (const bindings of [
    { ...env, BADGE_ENCRYPTION_KEY: "33".repeat(32) },
    { ...env, BADGE_INDEX_KEY: "44".repeat(32) },
  ]) await errorResponse(await request(COLLECTION, {}, bindings), 500, "internal_error");
  const { userKey, badgeKey, db, row } = await badgeRecord(env);
  const [version, iv, ciphertext] = row.payload.split(".");
  const tampered = `${version}.${iv}.${ciphertext[0] === "A" ? "B" : "A"}${ciphertext.slice(1)}`;
  db.sqlite.prepare("UPDATE badge_records SET payload = ? WHERE user_key = ? AND badge_key = ?").run(tampered, userKey, badgeKey);
  const error = await errorResponse(await request(), 500, "internal_error");
  for (const value of [USER_ID, "Supporter", row.payload, TEST_TOKEN]) assert.ok(!JSON.stringify(error).includes(value));
});

test("storage secrets require distinct canonical raw 256-bit hex or unpadded base64url keys", async (t) => {
  const { env, shards, request } = fixture(t);
  for (const key of ["BADGE_INDEX_KEY", "BADGE_ENCRYPTION_KEY"]) {
    for (const invalid of [undefined, null, 42, "", "11".repeat(31), "11".repeat(33), "gg".repeat(32), `${"11".repeat(32)}\n`,
      "A".repeat(42), "A".repeat(44), `${"A".repeat(43)}=`, `${"A".repeat(42)}B`, "A".repeat(42) + "+", " A".repeat(32)]) {
      await errorResponse(await request(COLLECTION, {}, { ...env, [key]: invalid }), 503, "service_unavailable");
    }
  }
  await errorResponse(await request(COLLECTION, {}, { ...env, BADGE_INDEX_KEY: TEST_ENCRYPTION_KEY }), 503, "service_unavailable");
  await errorResponse(await request(COLLECTION, {}, { ...env, BADGE_ADMIN_TOKEN: TEST_INDEX_KEY }), 503, "service_unavailable");
  assert.equal(allCalls(shards).length, 0);
  const base64Env = {
    ...env, BADGE_INDEX_KEY: Buffer.from(TEST_INDEX_KEY, "hex").toString("base64url"),
    BADGE_ENCRYPTION_KEY: Buffer.from(TEST_ENCRYPTION_KEY, "hex").toString("base64url"),
  };
  assert.equal((await request(COLLECTION, {}, base64Env)).status, 200);
  assert.equal((await request(COLLECTION, {}, { ...env, BADGE_INDEX_KEY: TEST_INDEX_KEY.toUpperCase() })).status, 200);
});

test("all admin mutation and listing routes authenticate before reading bodies or accessing storage", async (t) => {
  const { shards, request } = fixture(t);
  const routes = [
    ["POST", COLLECTION], ["DELETE", `${COLLECTION}/supporter`],
    ["GET", "/v1/admin/requests?shard=0"], ["GET", "/v1/admin/audit?shard=0"],
    ["POST", `/v1/admin/requests/${USER_ID}`],
  ];
  for (const [method, path] of routes) {
    for (const authorization of [null, "Basic dGVzdA==", "Bearer wrong", `Bearer ${"x".repeat(TEST_TOKEN.length)}`, `Bearer ${TEST_TOKEN} extra`]) {
      const response = await request(path, {
        method, headers: authorization === null ? {} : { Authorization: authorization },
        ...(method === "POST" ? { body: "not json" } : {}),
      });
      await errorResponse(response, 401, "unauthorized");
      assert.equal(response.headers.get("WWW-Authenticate"), 'Bearer realm="badges-admin"');
      assert.equal(response.headers.get("Access-Control-Allow-Origin"), null);
    }
  }
  await errorResponse(await request(`${COLLECTION}?token=${TEST_TOKEN}`, {
    method: "POST", body: JSON.stringify({ ...BADGE, token: TEST_TOKEN }), headers: { "Content-Type": "application/json" },
  }), 401, "unauthorized");
  assert.equal(allCalls(shards).length, 0);
});

test("missing or invalid admin configuration fails closed, and bearer scheme is case-insensitive", async (t) => {
  const { env, shards, request, post } = fixture(t);
  for (const secret of [undefined, "", "short", " ".repeat(40), "x".repeat(257), `${TEST_TOKEN}\n`]) {
    for (const [method, path] of [["POST", COLLECTION], ["DELETE", `${COLLECTION}/supporter`], ["GET", "/v1/admin/audit?shard=0"]]) {
      await errorResponse(await request(path, { method, headers: AUTH }, { ...env, BADGE_ADMIN_TOKEN: secret }), 503, "service_unavailable");
    }
  }
  assert.equal(allCalls(shards).length, 0);
  assert.equal((await post(BADGE, COLLECTION, { headers: { Authorization: `bearer ${TEST_TOKEN}` } })).status, 200);
});

test("public badge requests stay unverified, do not award badges and disclose no stored request state", async (t) => {
  const { env, shards, submit, request, adminGet } = fixture(t);
  const first = await submit();
  assert.equal(first.status, 202);
  assert.equal(first.headers.get("Access-Control-Allow-Origin"), "*");
  const receipt = await first.json();
  assert.equal(receipt.identity_verified, false);
  assert.match(receipt.message, /unverified/);
  assert.match(receipt.message, /admin must independently verify identity/i);
  assert.match(receipt.message, /do not grant badges/);
  assert.ok(!JSON.stringify(receipt).includes(USER_ID));
  for (const badgeId of ["supporter", "other_badge"]) {
    const duplicate = await submit(USER_ID, badgeId);
    assert.equal(duplicate.status, 202);
    assert.deepEqual(await duplicate.json(), receipt);
  }
  assert.equal(allRows(shards, "badge_requests").length, 1);
  assert.equal(allRows(shards, "badge_records").length, 0);
  assert.deepEqual(await (await request()).json(), { badges: [] });
  await errorResponse(await request("/v1/requests"), 405, "method_not_allowed");
  await errorResponse(await request(`/v1/requests/${USER_ID}`), 404, "not_found");
  const vault = await createVault(env);
  const shard = shardFor(await vault.lookup("user", USER_ID));
  const listing = await adminGet(`/v1/admin/requests?shard=${shard}`);
  assert.equal(listing.headers.get("Access-Control-Allow-Origin"), null);
  const body = await listing.json();
  assert.equal(body.requests.length, 1);
  assert.deepEqual(body.requests[0], {
    telegram_user_id: USER_ID, badge_id: "supporter", status: "pending", identity_verified: false,
    submitted_at: body.requests[0].submitted_at,
  });
});

test("requests enforce per-source limits across target shards and count duplicate attempts", async (t) => {
  const { submit, env, shards } = fixture(t);
  const vault = await createVault(env);
  const targets = new Map();
  for (let id = 1; targets.size < 3; id++) targets.set(shardFor(await vault.lookup("user", String(id))), String(id));
  const ids = [...targets.values()];
  for (let i = 0; i < 5; i++) assert.equal((await submit(ids[i % 3])).status, 202);
  const blocked = await submit("999");
  await errorResponse(blocked, 429, "rate_limited");
  assert.equal(blocked.headers.get("Retry-After"), "3600");
  assert.equal(allRows(shards, "badge_requests").length, 3);
  assert.equal(allRows(shards, "request_rate_limits").length, 1);
  assert.equal((await submit("999", "supporter", { headers: { "CF-Connecting-IP": "2001:db8::1" } })).status, 202);
});

test("concurrent requests cannot exceed a source budget or replace a pending request", async (t) => {
  const { submit, shards } = fixture(t);
  const responses = await Promise.all(Array.from({ length: 12 }, (_, i) => submit(String(1000 + i))));
  assert.equal(responses.filter((response) => response.status === 202).length, 5);
  assert.equal(responses.filter((response) => response.status === 429).length, 7);
  assert.equal(allRows(shards, "badge_requests").length, 5);
  const duplicates = await Promise.all(Array.from({ length: 10 }, (_, i) => submit(USER_ID, `badge_${i}`, {
    headers: { "CF-Connecting-IP": `192.0.2.${i + 10}` },
  })));
  for (const response of duplicates) assert.equal(response.status, 202);
  assert.equal(allRows(shards, "badge_requests").length, 6);
  assert.equal(allRows(shards, "badge_records").length, 0);
});

test("tampered request and audit payloads fail closed on admin listings and review", async (t) => {
  const { env, shards, post, submit, adminGet } = fixture(t);
  t.mock.method(console, "error", () => {});
  await post();
  await submit();
  const { shard } = await badgeRecord(env);
  for (const [table, kind] of [["badge_requests", "requests"], ["badge_audit", "audit"]]) {
    const original = shards[shard].sqlite.prepare(`SELECT payload FROM ${table}`).get().payload;
    const [version, iv, ciphertext] = original.split(".");
    const tampered = `${version}.${iv}.${ciphertext[0] === "A" ? "B" : "A"}${ciphertext.slice(1)}`;
    shards[shard].sqlite.prepare(`UPDATE ${table} SET payload = ?`).run(tampered);
    const body = await errorResponse(await adminGet(`/v1/admin/${kind}?shard=${shard}`), 500, "internal_error");
    assert.ok(!JSON.stringify(body).includes(USER_ID));
    assert.ok(!JSON.stringify(body).includes(original));
    if (kind === "requests") {
      await errorResponse(await post({ status: "reviewed", identity_verified: true }, `/v1/admin/requests/${USER_ID}`), 500, "internal_error");
    }
    shards[shard].sqlite.prepare(`UPDATE ${table} SET payload = ?`).run(original);
  }
});

test("daily request budgets persist across hourly windows and reset on the next day", async (t) => {
  const { submit, shards } = fixture(t);
  let milliseconds = Date.UTC(2026, 11, 6, 0, 10);
  t.mock.method(Date, "now", () => milliseconds);
  for (let hour = 0; hour < 4; hour++) {
    for (let i = 0; i < 5; i++) assert.equal((await submit()).status, 202);
    milliseconds += 3600 * 1000;
  }
  await errorResponse(await submit(), 429, "rate_limited");
  assert.equal(allRows(shards, "badge_requests").length, 1);
  milliseconds += 86400 * 1000;
  assert.equal((await submit()).status, 202);
  assert.equal(allRows(shards, "request_rate_limits")[0].day_count, 1);
});

test("admin review requires verification, never grants a badge, and enforces a 24-hour resubmission cooldown", async (t) => {
  const { env, shards, submit, post, request } = fixture(t);
  let milliseconds = Date.UTC(2026, 11, 6, 0, 10);
  t.mock.method(Date, "now", () => milliseconds);
  await submit();
  await errorResponse(await post({ status: "reviewed", identity_verified: false }, `/v1/admin/requests/${USER_ID}`), 400, "identity_verification_required");
  assert.equal((await post({ status: "reviewed", identity_verified: true }, `/v1/admin/requests/${USER_ID}`)).status, 200);
  assert.equal(allRows(shards, "badge_records").length, 0);
  assert.equal(allRows(shards, "badge_audit").length, 1);
  await errorResponse(await post({ status: "reviewed", identity_verified: true }, `/v1/admin/requests/${USER_ID}`), 409, "request_not_pending");
  const previous = allRows(shards, "badge_requests")[0].payload;
  const duringCooldown = await submit(USER_ID, "different");
  assert.equal(duringCooldown.status, 202);
  assert.equal(allRows(shards, "badge_requests")[0].payload, previous);
  milliseconds += 86400 * 1000;
  assert.equal((await submit(USER_ID, "different")).status, 202);
  assert.notEqual(allRows(shards, "badge_requests")[0].payload, previous);
  assert.equal((await post({ status: "rejected", identity_verified: false }, `/v1/admin/requests/${USER_ID}`)).status, 200);
  await errorResponse(await post({ ...BADGE, identity_verified: false }), 400, "identity_verification_required");
  const unverified = { ...BADGE };
  delete unverified.identity_verified;
  await errorResponse(await post(unverified), 400, "identity_verification_required");
  assert.equal((await post()).status, 200);
  assert.equal((await (await request()).json()).badges.length, 1);
  const { shard } = await badgeRecord(env);
  const audit = await (await request(`/v1/admin/audit?shard=${shard}`, { headers: AUTH })).json();
  assert.deepEqual(audit.audit.map(({ action }) => action), ["review_request", "review_request", "award"]);
});

test("admin request and audit listings paginate and validate bounded shard/cursor parameters", async (t) => {
  const { submit, post, adminGet, env } = fixture(t);
  const vault = await createVault(env);
  const ids = [];
  for (let id = 1; ids.length < 3; id++) {
    if (shardFor(await vault.lookup("user", String(id))) === 0) ids.push(String(id));
  }
  for (const userId of ids) { await submit(userId); await post(BADGE, `/v1/badges/${userId}`); }
  for (const kind of ["requests", "audit"]) {
    let cursor = "";
    const entries = [];
    do {
      const response = await adminGet(`/v1/admin/${kind}?shard=0&limit=1${cursor ? `&cursor=${cursor}` : ""}`);
      assert.equal(response.status, 200);
      const body = await response.json();
      assert.equal(body[kind].length, 1);
      entries.push(...body[kind]);
      cursor = body.next_cursor;
    } while (cursor);
    assert.deepEqual(entries.map(({ telegram_user_id }) => telegram_user_id).sort(), [...ids].sort());
    for (const query of ["", "?shard=3", "?shard=00", "?shard=0&limit=0", "?shard=0&limit=101", "?shard=0&limit=01",
      "?shard=0&cursor=bad", "?shard=0&extra=x", "?shard=0&shard=1"]) {
      await errorResponse(await adminGet(`/v1/admin/${kind}${query}`), 400, "invalid_request");
    }
  }
});

test("request input allows no profile, contact, proof, visibility or auto-award fields", async (t) => {
  const { submit, shards } = fixture(t);
  for (const body of [null, [], {}, true,
    { telegram_user_id: 123, badge_id: "supporter" }, { telegram_user_id: "01", badge_id: "supporter" },
    { telegram_user_id: USER_ID, badge_id: "Upper" },
    ...["username", "phone", "profile", "proof", "identity_verified", "is_public", "label", "awarded_by", "message", "auto_grant"]
      .map((field) => ({ telegram_user_id: USER_ID, badge_id: "supporter", [field]: "unexpected" })),
  ]) {
    const response = await submit(USER_ID, "supporter", { body: JSON.stringify(body) });
    assert.equal(response.status, 400);
  }
  for (const headers of [{ "CF-Connecting-IP": "" }, { "CF-Connecting-IP": "untrusted" },
    { "CF-Connecting-IP": "", "X-Forwarded-For": "192.0.2.2" }]) {
    await errorResponse(await submit(USER_ID, "supporter", { headers }), 503, "service_unavailable");
  }
  assert.equal(allCalls(shards).length, 0);
});

test("Telegram IDs must be canonical positive decimal strings within 52 bits", async (t) => {
  const { shards, request, post } = fixture(t);
  for (const id of ["0", "-1", "+1", "01", "1.5", "1e3", "alice", "%31", "4503599627370496", "9".repeat(50)]) {
    await errorResponse(await request(`/v1/badges/${id}`), 400, "invalid_user_id");
    await errorResponse(await post(BADGE, `/v1/badges/${id}`), 400, "invalid_user_id");
    await errorResponse(await request(`/v1/badges/${id}/supporter`, { method: "DELETE", headers: AUTH }), 400, "invalid_user_id");
  }
  assert.equal(allCalls(shards).length, 0);
  for (const id of ["1", "4503599627370495"]) {
    assert.equal((await post(BADGE, `/v1/badges/${id}`)).status, 200);
    assert.equal((await request(`/v1/badges/${id}`)).status, 200);
  }
});

test("badge validation rejects unsafe text, invalid types and unknown fields", async (t) => {
  const { shards, post } = fixture(t);
  const invalidText = ["", " ", null, " padded", "padded ", "a".repeat(65), "a\nb", "a\u0000b", "a\u202eb", "a\u2066b", "\ud800"];
  for (const invalid of [null, [], true, "badge", 1, {},
    ...["", 1, "Upper", "a".repeat(33), "a/b", "supporter\n", "supporter\u2028"].map((id) => ({ ...BADGE, id })),
    ...invalidText.flatMap((value) => ["label", "awarded_by"].map((field) => ({ ...BADGE, [field]: value }))),
    ...["red", "#123", "#GG0000", 123456, "#16A34A\n", "#16A34A\r"].map((color) => ({ ...BADGE, color })),
    ...["true", 1, null].map((is_public) => ({ ...BADGE, is_public })),
    ...[0, -1, Math.floor(Date.now() / 1000) - 1, "9999999999", true, 9999999999.5, Number.MAX_SAFE_INTEGER + 1].map((expires_at) => ({ ...BADGE, expires_at })),
    { ...BADGE, admin: true }, { ...BADGE, telegram_user_id: "2" },
  ]) await errorResponse(await post(invalid), 400, "invalid_badge");
  assert.equal(allCalls(shards).length, 0);
  const badge = { ...BADGE, id: `a${"_".repeat(31)}`, label: "🌟".repeat(64), awarded_by: "🌟".repeat(64) };
  assert.equal((await post(badge)).status, 200);
});

test("malformed UTF-8/JSON, media types, compression and invalid lengths are rejected before SQL", async (t) => {
  const { shards, post, submit } = fixture(t);
  for (const send of [post, (_badge, _path, options) => submit(USER_ID, "supporter", options)]) {
    for (const body of ["", "{", '{"id":', '{"id":"test",}', "{} {}", new Uint8Array([0x7b, 0xff, 0x7d])]) {
      await errorResponse(await send(BADGE, COLLECTION, { body }), 400, "invalid_json");
    }
    for (const headers of [{ "Content-Type": "text/plain" }, { "Content-Type": "" },
      { "Content-Type": "application/x-www-form-urlencoded" }, { "Content-Encoding": "gzip" }]) {
      await errorResponse(await send(BADGE, COLLECTION, { headers }), 415, "unsupported_media_type");
    }
    for (const contentLength of ["-1", "invalid", "1.5"]) {
      await errorResponse(await send(BADGE, COLLECTION, { headers: { "Content-Length": contentLength } }), 400, "invalid_request");
    }
  }
  assert.equal(allCalls(shards).length, 0);
  assert.equal((await post(BADGE, COLLECTION, { headers: { "Content-Type": "Application/JSON; charset=utf-8" } })).status, 200);
});

test("admin and public request body bounds apply to declared, actual, multibyte and streaming bytes", async (t) => {
  const { shards, post, submit } = fixture(t);
  for (const [maxBytes, body, send] of [
    [4096, BADGE, (options) => post(BADGE, COLLECTION, options)],
    [512, { telegram_user_id: USER_ID, badge_id: "supporter" }, (options) => submit(USER_ID, "supporter", options)],
  ]) {
    const oversized = JSON.stringify(body) + " ".repeat(maxBytes);
    for (const options of [
      { headers: { "Content-Length": String(maxBytes + 1) } },
      { headers: { "Content-Length": "99999999999999999999999999999" } },
      { body: oversized }, { body: oversized, headers: { "Content-Length": "1" } },
      { body: `"${"🌟".repeat(maxBytes / 2)}"` },
    ]) await errorResponse(await send(options), 413, "payload_too_large");
    let cancelled = false;
    const stream = new ReadableStream({
      pull(controller) { controller.enqueue(new Uint8Array(256).fill(0x20)); },
      cancel() { cancelled = true; },
    });
    await errorResponse(await send({ body: stream, duplex: "half" }), 413, "payload_too_large");
    assert.equal(cancelled, true);
    const broken = new ReadableStream({ start(controller) { controller.error(new Error("private stream detail")); } });
    const error = await errorResponse(await send({ body: broken, duplex: "half" }), 400, "invalid_json");
    assert.ok(!JSON.stringify(error).includes("private stream detail"));
  }
  assert.equal(allCalls(shards).length, 0);
  const exactBadge = `${JSON.stringify(BADGE)}${" ".repeat(4096 - JSON.stringify(BADGE).length)}`;
  assert.equal((await post(BADGE, COLLECTION, { body: exactBadge })).status, 200);
  const data = JSON.stringify({ telegram_user_id: USER_ID, badge_id: "supporter" });
  assert.equal((await submit(USER_ID, "supporter", { body: data + " ".repeat(512 - data.length) })).status, 202);
});

test("CORS grants only public badge GET and request POST, never admin listings or mutations", async (t) => {
  const { shards, request } = fixture(t);
  for (const [path, method] of [[COLLECTION, "GET"], ["/v1/requests", "POST"]]) {
    const response = await request(path, {
      method: "OPTIONS", headers: { Origin: "https://client.example", "Access-Control-Request-Method": method,
        ...(method === "POST" ? { "Access-Control-Request-Headers": "content-type" } : {}) },
    });
    assert.equal(response.status, 200);
    assert.equal(response.headers.get("Access-Control-Allow-Origin"), "*");
    assert.equal(response.headers.get("Access-Control-Allow-Methods"), method);
    assert.equal(response.headers.get("Access-Control-Allow-Headers"), method === "POST" ? "Content-Type" : null);
    assert.equal(response.headers.get("Access-Control-Allow-Credentials"), null);
    await errorResponse(await request(path, {
      method: "OPTIONS", headers: { "Access-Control-Request-Method": method, "Access-Control-Request-Headers": "Authorization" },
    }), 405, "method_not_allowed");
  }
  for (const method of ["POST", "DELETE"]) {
    await errorResponse(await request(COLLECTION, { method: "OPTIONS", headers: { "Access-Control-Request-Method": method } }), 405, "method_not_allowed");
  }
  await errorResponse(await request("/v1/admin/requests?shard=0", { method: "OPTIONS" }), 401, "unauthorized");
  assert.equal(allCalls(shards).length, 0);
});

test("unknown routes and unsupported methods are JSON errors; no client identity-proof flow exists", async (t) => {
  const { shards, request } = fixture(t);
  for (const path of ["/", "/v1/register", "/v1/claim", "/v1/telegram/login", "/v1/badges", `${COLLECTION}/supporter/claim`]) {
    await errorResponse(await request(path, { method: "POST" }), 404, "not_found");
  }
  for (const method of ["PUT", "PATCH", "HEAD"]) {
    const response = await request(COLLECTION, { method });
    assert.equal(response.headers.get("Allow"), "GET, POST, OPTIONS");
    await errorResponse(response, 405, "method_not_allowed");
  }
  const item = await request(`${COLLECTION}/supporter`);
  assert.equal(item.headers.get("Allow"), "DELETE");
  await errorResponse(item, 405, "method_not_allowed");
  for (const id of ["UPPER", "1", "a".repeat(33), "x%27", "x%2Fy"]) {
    await errorResponse(await request(`${COLLECTION}/${id}`, { method: "DELETE", headers: AUTH }), 400, "invalid_badge");
  }
  assert.equal(allCalls(shards).length, 0);
});

test("missing/aliased D1 bindings and storage failures return safe JSON errors", async (t) => {
  const { env, request, post } = fixture(t);
  t.mock.method(console, "error", () => {});
  for (const bindings of [{}, { ...env, DB_2: undefined }, { ...env, DB_2: env.DB_0 }]) {
    await errorResponse(await request(COLLECTION, {}, bindings), 503, "service_unavailable");
  }
  const detail = `SQLITE_ERROR: secret database detail ${TEST_TOKEN}`;
  for (const failure of ["prepare", "execute", "unsuccessful"]) {
    const broken = {
      prepare() {
        if (failure === "prepare") throw new Error(detail);
        const execute = async () => {
          if (failure === "execute") throw new Error(detail);
          return { success: false, error: detail };
        };
        return { all: execute, bind: () => ({ all: execute, run: execute }) };
      },
      batch: async () => { throw new Error(detail); },
    };
    const bindings = { ...env, DB_0: broken };
    for (const response of [await request(COLLECTION, {}, bindings), await post(BADGE, COLLECTION, {}, bindings)]) {
      const body = await errorResponse(response, 500, "internal_error");
      assert.ok(!JSON.stringify(body).includes("SQLITE"));
      assert.ok(!JSON.stringify(body).includes(TEST_TOKEN));
    }
  }
});

test("an audit failure rolls back the badge mutation in the same shard", async (t) => {
  const { env, shards, post } = fixture(t);
  t.mock.method(console, "error", () => {});
  const vault = await createVault(env);
  const shard = shardFor(await vault.lookup("user", USER_ID));
  shards[shard].sqlite.exec("CREATE TRIGGER fail_audit BEFORE INSERT ON badge_audit BEGIN SELECT RAISE(ABORT, 'audit unavailable'); END");
  await errorResponse(await post(), 500, "internal_error");
  assert.equal(allRows(shards, "badge_records").length, 0);
  assert.equal(allRows(shards, "badge_audit").length, 0);
});
