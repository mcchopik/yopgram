import { createVault, shardFor } from "./crypto.js";
import { HttpError, unavailable } from "./errors.js";

function checked(result) {
  if (!result?.success) throw new Error("D1 operation failed");
  return result;
}

function rows(result) {
  checked(result);
  if (!Array.isArray(result.results)) throw new Error("D1 query failed");
  return result.results;
}

async function batch(db, statements) {
  const results = await db.batch(statements);
  if (!Array.isArray(results) || results.length !== statements.length) throw new Error("D1 batch failed");
  results.forEach(checked);
  return results;
}

export async function createStore(env) {
  const vault = await createVault(env);
  const databases = [env.DB_0, env.DB_1, env.DB_2];
  if (databases.some((db) => !db || typeof db.prepare !== "function" || typeof db.batch !== "function")
      || new Set(databases).size !== 3) throw unavailable();
  const store = new Store(databases, vault);
  // Authenticate both storage keys on all shards before serving even an empty lookup.
  // This prevents a wrong HMAC key from silently appearing to erase every badge.
  await Promise.all(databases.map((_, shard) => store.checkKeys(shard)));
  return store;
}

class Store {
  constructor(databases, vault) {
    this.databases = databases;
    this.vault = vault;
  }

  async checkKeys(shard) {
    const db = this.databases[shard];
    let records = rows(await db.prepare("SELECT payload FROM storage_metadata WHERE id = 1").all());
    const indexCheck = await this.vault.lookup("key-check", String(shard));
    if (records.length === 0) {
      const payload = await this.vault.encrypt("metadata", shard, [], { index_check: indexCheck });
      checked(await db.prepare("INSERT INTO storage_metadata (id, payload) VALUES (1, ?) ON CONFLICT (id) DO NOTHING").bind(payload).run());
      records = rows(await db.prepare("SELECT payload FROM storage_metadata WHERE id = 1").all());
    }
    if (records.length !== 1) throw new Error("Storage key check failed");
    const data = await this.vault.decrypt("metadata", shard, [], records[0].payload);
    if (data.index_check !== indexCheck) throw new Error("Storage key check failed");
  }

  async userContext(userId) {
    const userKey = await this.vault.lookup("user", userId);
    const shard = shardFor(userKey);
    return { userKey, shard, db: this.databases[shard] };
  }

  async auditStatement(db, shard, data, condition = null) {
    const eventKey = await this.vault.lookup("audit", crypto.randomUUID());
    const payload = await this.vault.encrypt("audit", shard, [eventKey], data);
    if (condition) {
      return db.prepare(`
        INSERT INTO badge_audit (event_key, payload) SELECT ?, ?
        WHERE EXISTS (SELECT 1 FROM badge_requests WHERE user_key = ? AND payload = ?)
      `).bind(eventKey, payload, ...condition);
    }
    return db.prepare("INSERT INTO badge_audit (event_key, payload) VALUES (?, ?)").bind(eventKey, payload);
  }

  async publicBadges(userId) {
    const { userKey, shard, db } = await this.userContext(userId);
    const records = rows(await db.prepare("SELECT badge_key, payload FROM badge_records WHERE user_key = ?").bind(userKey).all());
    const now = Math.floor(Date.now() / 1000);
    const badges = [];
    for (const record of records) {
      const data = await this.vault.decrypt("badge", shard, [userKey, record.badge_key], record.payload);
      if (data.telegram_user_id !== userId || !data.badge
          || await this.vault.lookup("badge", userId, data.badge.id) !== record.badge_key) {
        throw new Error("Invalid badge record");
      }
      const badge = data.badge;
      if (badge.is_public !== true || (badge.expires_at !== null && badge.expires_at <= now)) continue;
      // Deliberate whitelist: neither account IDs, internal attestations nor extra
      // fields in a future encrypted payload become part of the public API.
      badges.push({
        id: badge.id, label: badge.label, color: badge.color,
        awarded_by: badge.awarded_by, expires_at: badge.expires_at,
      });
    }
    return badges.sort((a, b) => a.id < b.id ? -1 : a.id > b.id ? 1 : 0);
  }

  async award(userId, badge) {
    const { userKey, shard, db } = await this.userContext(userId);
    const badgeKey = await this.vault.lookup("badge", userId, badge.id);
    const now = Math.floor(Date.now() / 1000);
    const payload = await this.vault.encrypt("badge", shard, [userKey, badgeKey], {
      telegram_user_id: userId, badge, identity_verified: true, updated_at: now,
    });
    await batch(db, [
      db.prepare(`
        INSERT INTO badge_records (user_key, badge_key, payload) VALUES (?, ?, ?)
        ON CONFLICT (user_key, badge_key) DO UPDATE SET payload = excluded.payload
      `).bind(userKey, badgeKey, payload),
      await this.auditStatement(db, shard, {
        action: "award", telegram_user_id: userId, badge, identity_verified: true, occurred_at: now,
      }),
    ]);
  }

  async revoke(userId, badgeId) {
    const { userKey, shard, db } = await this.userContext(userId);
    const badgeKey = await this.vault.lookup("badge", userId, badgeId);
    await batch(db, [
      db.prepare("DELETE FROM badge_records WHERE user_key = ? AND badge_key = ?").bind(userKey, badgeKey),
      await this.auditStatement(db, shard, {
        action: "revoke", telegram_user_id: userId, badge_id: badgeId, occurred_at: Math.floor(Date.now() / 1000),
      }),
    ]);
  }

  async consumeRequestBudget(source, now) {
    const sourceKey = await this.vault.lookup("request-source", source);
    const db = this.databases[shardFor(sourceKey)];
    const hour = Math.floor(now / 3600) * 3600;
    const day = Math.floor(now / 86400) * 86400;
    const results = await batch(db, [
      // Bound cleanup work. Only keyed source counters and timing metadata persist.
      db.prepare(`DELETE FROM request_rate_limits WHERE source_key IN (
        SELECT source_key FROM request_rate_limits WHERE expires_at <= ? LIMIT 100
      )`).bind(now),
      db.prepare(`
        INSERT INTO request_rate_limits (source_key, hour_start, hour_count, day_start, day_count, expires_at)
        VALUES (?, ?, 1, ?, 1, ?)
        ON CONFLICT (source_key) DO UPDATE SET
          hour_start = excluded.hour_start,
          hour_count = CASE WHEN hour_start = excluded.hour_start THEN hour_count + 1 ELSE 1 END,
          day_start = excluded.day_start,
          day_count = CASE WHEN day_start = excluded.day_start THEN day_count + 1 ELSE 1 END,
          expires_at = excluded.expires_at
        WHERE (hour_start != excluded.hour_start OR hour_count < 5)
          AND (day_start != excluded.day_start OR day_count < 20)
      `).bind(sourceKey, hour, day, day + 86400),
    ]);
    if (results[1].meta?.changes !== 1) {
      throw new HttpError(429, "rate_limited", "Too many badge requests. Try again later.", { "Retry-After": "3600" });
    }
  }

  async submitRequest(request, source) {
    const now = Math.floor(Date.now() / 1000);
    // Charge every valid submission, including duplicates, on the source's shard.
    // A later target-shard failure consumes budget rather than allowing a bypass.
    await this.consumeRequestBudget(source, now);
    const { userKey, shard, db } = await this.userContext(request.telegram_user_id);
    const payload = await this.vault.encrypt("request", shard, [userKey], {
      ...request, status: "pending", identity_verified: false, submitted_at: now,
    });
    checked(await db.prepare(`
      INSERT INTO badge_requests (user_key, payload, next_allowed_at) VALUES (?, ?, NULL)
      ON CONFLICT (user_key) DO UPDATE SET payload = excluded.payload, next_allowed_at = NULL
      WHERE badge_requests.next_allowed_at IS NOT NULL AND badge_requests.next_allowed_at <= ?
    `).bind(userKey, payload, now).run());
  }

  async reviewRequest(userId, review) {
    const { userKey, shard, db } = await this.userContext(userId);
    const records = rows(await db.prepare("SELECT payload FROM badge_requests WHERE user_key = ?").bind(userKey).all());
    if (records.length === 0) throw new HttpError(404, "not_found", "Request not found.");
    const original = records[0].payload;
    const data = await this.vault.decrypt("request", shard, [userKey], original);
    if (data.telegram_user_id !== userId) throw new Error("Invalid request record");
    if (data.status !== "pending") throw new HttpError(409, "request_not_pending", "This request has already been reviewed.");
    const now = Math.floor(Date.now() / 1000);
    const updated = { ...data, ...review, reviewed_at: now };
    const payload = await this.vault.encrypt("request", shard, [userKey], updated);
    const results = await batch(db, [
      db.prepare(`UPDATE badge_requests SET payload = ?, next_allowed_at = ?
        WHERE user_key = ? AND payload = ?`).bind(payload, now + 86400, userKey, original),
      await this.auditStatement(db, shard, {
        action: "review_request", telegram_user_id: userId, badge_id: data.badge_id,
        ...review, occurred_at: now,
      }, [userKey, payload]),
    ]);
    if (results[0].meta?.changes !== 1) throw new HttpError(409, "request_changed", "The request changed. Reload it before reviewing.");
    return updated;
  }

  async list(kind, { shard, limit, cursor }) {
    const db = this.databases[shard];
    const isRequests = kind === "requests";
    const records = rows(await (isRequests
      ? db.prepare("SELECT user_key, payload FROM badge_requests WHERE user_key > ? ORDER BY user_key LIMIT ?")
      : db.prepare("SELECT seq, event_key, payload FROM badge_audit WHERE seq > ? ORDER BY seq LIMIT ?")
    ).bind(cursor, limit + 1).all());
    const page = records.slice(0, limit);
    const data = await Promise.all(page.map((record) => this.vault.decrypt(
      isRequests ? "request" : "audit", shard, [isRequests ? record.user_key : record.event_key], record.payload,
    )));
    const last = page.at(-1);
    return {
      shard, [kind]: data,
      next_cursor: records.length > limit ? String(isRequests ? last.user_key : last.seq) : null,
    };
  }
}
