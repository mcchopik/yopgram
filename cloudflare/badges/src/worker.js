import { HttpError } from "./errors.js";
import { createStore } from "./storage.js";
import {
  listingOptions, matchesEntirely, readJson, requestSource,
  validateBadge, validateBadgeId, validateRequest, validateReview, validateTelegramId,
} from "./validation.js";

const encoder = new TextEncoder();
const REQUEST_RECEIPT = {
  status: "received",
  identity_verified: false,
  message: "The supplied Telegram user ID is unverified. Requests do not grant badges. An admin must independently verify identity before awarding a badge.",
};

function publicRoute(request) {
  const path = new URL(request.url).pathname;
  return (/^\/v1\/badges\/[^/]+$/.test(path) && ["GET", "OPTIONS"].includes(request.method))
    || (path === "/v1/requests" && ["POST", "OPTIONS"].includes(request.method));
}

function json(request, data, status = 200, extraHeaders = {}) {
  const headers = new Headers({
    "Content-Type": "application/json; charset=utf-8",
    "Cache-Control": "no-store",
    "X-Content-Type-Options": "nosniff",
    ...extraHeaders,
  });
  if (publicRoute(request)) headers.set("Access-Control-Allow-Origin", "*");
  return new Response(JSON.stringify(data), { status, headers });
}

async function requireAdmin(request, env) {
  const secret = env.BADGE_ADMIN_TOKEN;
  if (!matchesEntirely(/^[\x21-\x7e]{32,256}$/, secret)) {
    throw new HttpError(503, "service_unavailable", "Admin access is not configured.");
  }
  const match = /^Bearer ([\x21-\x7e]{1,256})$/i.exec(request.headers.get("Authorization") ?? "");
  let authorized = false;
  if (match) {
    const key = await crypto.subtle.importKey(
      "raw", encoder.encode(secret), { name: "HMAC", hash: "SHA-256" }, false, ["sign", "verify"],
    );
    const signature = await crypto.subtle.sign("HMAC", key, encoder.encode(secret));
    authorized = await crypto.subtle.verify("HMAC", key, signature, encoder.encode(match[1]));
  }
  if (!authorized) {
    throw new HttpError(401, "unauthorized", "A valid admin bearer token is required.", {
      "WWW-Authenticate": 'Bearer realm="badges-admin"',
    });
  }
}

function methodNotAllowed(allow) {
  throw new HttpError(405, "method_not_allowed", "This method is not supported for this resource.", { Allow: allow });
}

function preflight(request, method) {
  const requestedMethod = request.headers.get("Access-Control-Request-Method");
  const requestedHeaders = (request.headers.get("Access-Control-Request-Headers") ?? "")
    .split(",").map((header) => header.trim().toLowerCase()).filter(Boolean);
  if ((requestedMethod && requestedMethod !== method)
      || requestedHeaders.some((header) => method !== "POST" || header !== "content-type")) {
    methodNotAllowed(method);
  }
  return json(request, { ok: true }, 200, {
    "Access-Control-Allow-Methods": method,
    ...(method === "POST" ? { "Access-Control-Allow-Headers": "Content-Type" } : {}),
  });
}

async function handle(request, env) {
  const url = new URL(request.url);
  if (url.pathname === "/v1/requests") {
    if (request.method === "OPTIONS") return preflight(request, "POST");
    if (request.method !== "POST") methodNotAllowed("POST, OPTIONS");
    const data = validateRequest(await readJson(request, 512));
    const source = requestSource(request);
    await (await createStore(env)).submitRequest(data, source);
    // Identical receipt for new, pending and cooldown-suppressed submissions.
    return json(request, REQUEST_RECEIPT, 202);
  }

  const listing = /^\/v1\/admin\/(requests|audit)$/.exec(url.pathname);
  const review = /^\/v1\/admin\/requests\/([^/]+)$/.exec(url.pathname);
  if (listing || review) {
    await requireAdmin(request, env);
    if (listing) {
      if (request.method !== "GET") methodNotAllowed("GET");
      const options = listingOptions(url, listing[1]);
      return json(request, await (await createStore(env)).list(listing[1], options));
    }
    if (request.method !== "POST") methodNotAllowed("POST");
    const userId = validateTelegramId(review[1]);
    const data = validateReview(await readJson(request, 512));
    return json(request, { request: await (await createStore(env)).reviewRequest(userId, data) });
  }

  const route = /^\/v1\/badges\/([^/]+)(?:\/([^/]+))?$/.exec(url.pathname);
  if (!route) throw new HttpError(404, "not_found", "Resource not found.");
  if (request.method === "POST" || request.method === "DELETE") await requireAdmin(request, env);
  const userId = validateTelegramId(route[1]);
  const badgeId = route[2];
  if (badgeId !== undefined) {
    if (request.method !== "DELETE") methodNotAllowed("DELETE");
    validateBadgeId(badgeId);
    await (await createStore(env)).revoke(userId, badgeId);
    return json(request, { ok: true });
  }
  if (request.method === "OPTIONS") return preflight(request, "GET");
  if (request.method === "GET") {
    return json(request, { badges: await (await createStore(env)).publicBadges(userId) });
  }
  if (request.method === "POST") {
    const badge = validateBadge(await readJson(request));
    await (await createStore(env)).award(userId, badge);
    return json(request, { badge });
  }
  methodNotAllowed("GET, POST, OPTIONS");
}

export default {
  async fetch(request, env) {
    try {
      return await handle(request, env);
    } catch (error) {
      if (error instanceof HttpError) {
        return json(request, { error: { code: error.code, message: error.message } }, error.status, error.headers);
      }
      // Keep SQL, ciphertext, request bodies, IDs and credentials out of logs.
      console.error("Badges backend request failed.");
      return json(request, {
        error: { code: "internal_error", message: "The badge service could not complete the request." },
      }, 500);
    }
  },
};
