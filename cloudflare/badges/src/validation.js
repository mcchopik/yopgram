import { HttpError } from "./errors.js";

const MAX_TELEGRAM_ID = 4503599627370495n;
const BADGE_FIELDS = new Set(["id", "label", "color", "awarded_by", "is_public", "expires_at", "identity_verified"]);
const UNSAFE_TEXT = /[\u0000-\u001f\u007f-\u009f\u2028-\u202e\u2066-\u2069]|\p{Cs}/u;

export function matchesEntirely(pattern, value) {
  // JavaScript's $ anchor alone also matches before a final line terminator.
  return typeof value === "string" && pattern.exec(value)?.[0] === value;
}

export function validateTelegramId(value) {
  if (!matchesEntirely(/^[1-9][0-9]{0,15}$/, value) || BigInt(value) > MAX_TELEGRAM_ID) {
    throw new HttpError(400, "invalid_user_id", "Use a positive decimal Telegram user ID of at most 52 bits, without leading zeros.");
  }
  return value;
}

export function validateBadgeId(value) {
  if (!matchesEntirely(/^[a-z][a-z0-9_-]{0,31}$/, value)) {
    throw new HttpError(400, "invalid_badge", "id must be 1-32 lowercase ASCII letters, digits, underscores or hyphens, starting with a letter.");
  }
  return value;
}

function objectWithFields(value, fields, code) {
  if (value === null || typeof value !== "object" || Array.isArray(value)
      || Object.keys(value).some((key) => !fields.has(key))) {
    throw new HttpError(400, code, "The JSON body must be an object containing only the documented fields.");
  }
}

function displayText(value, field) {
  if (typeof value !== "string" || value.trim() !== value
      || [...value].length < 1 || [...value].length > 64 || UNSAFE_TEXT.test(value)) {
    throw new HttpError(400, "invalid_badge", `${field} must contain 1-64 Unicode characters, without surrounding whitespace, controls or bidi overrides.`);
  }
  return value;
}

export function validateBadge(value) {
  objectWithFields(value, BADGE_FIELDS, "invalid_badge");
  const id = validateBadgeId(value.id);
  const label = displayText(value.label, "label");
  const awardedBy = displayText(value.awarded_by, "awarded_by");
  if (!matchesEntirely(/^#[0-9a-fA-F]{6}$/, value.color)) {
    throw new HttpError(400, "invalid_badge", "color must be a six-digit hex color such as #16A34A.");
  }
  if (value.is_public !== undefined && typeof value.is_public !== "boolean") {
    throw new HttpError(400, "invalid_badge", "is_public must be a boolean.");
  }
  const expiresAt = value.expires_at ?? null;
  if (expiresAt !== null && (!Number.isSafeInteger(expiresAt)
      || expiresAt <= Math.floor(Date.now() / 1000))) {
    throw new HttpError(400, "invalid_badge", "expires_at must be null or a future Unix timestamp in whole seconds.");
  }
  if (value.identity_verified !== true) {
    throw new HttpError(400, "identity_verification_required", "An admin must independently verify the Telegram identity and attest identity_verified: true before awarding a badge.");
  }
  return {
    id, label, color: value.color.toUpperCase(), awarded_by: awardedBy,
    is_public: value.is_public ?? true, expires_at: expiresAt,
  };
}

export function validateRequest(value) {
  objectWithFields(value, new Set(["telegram_user_id", "badge_id"]), "invalid_request");
  return { telegram_user_id: validateTelegramId(value.telegram_user_id), badge_id: validateBadgeId(value.badge_id) };
}

export function validateReview(value) {
  objectWithFields(value, new Set(["status", "identity_verified"]), "invalid_request");
  if (!["reviewed", "rejected"].includes(value.status) || typeof value.identity_verified !== "boolean") {
    throw new HttpError(400, "invalid_request", "Use status reviewed or rejected and a boolean identity_verified attestation.");
  }
  if (value.status === "reviewed" && value.identity_verified !== true) {
    throw new HttpError(400, "identity_verification_required", "An admin must independently verify identity before marking a request reviewed.");
  }
  return { status: value.status, identity_verified: value.identity_verified };
}

export function listingOptions(url, kind) {
  const allowed = new Set(["shard", "limit", "cursor"]);
  for (const key of url.searchParams.keys()) {
    if (!allowed.has(key) || url.searchParams.getAll(key).length !== 1) {
      throw new HttpError(400, "invalid_request", "Unknown or repeated listing parameter.");
    }
  }
  const shard = url.searchParams.get("shard");
  const limit = url.searchParams.get("limit") ?? "25";
  const cursor = url.searchParams.get("cursor");
  if (!matchesEntirely(/^[0-2]$/, shard)
      || !matchesEntirely(/^[1-9][0-9]{0,2}$/, limit) || Number(limit) > 100
      || (cursor !== null && (kind === "requests"
        ? !matchesEntirely(/^[0-9a-f]{64}$/, cursor)
        : !matchesEntirely(/^[1-9][0-9]{0,15}$/, cursor) || !Number.isSafeInteger(Number(cursor))))) {
    throw new HttpError(400, "invalid_request", "Specify shard 0, 1 or 2, limit 1-100 and a valid cursor from the previous response.");
  }
  return { shard: Number(shard), limit: Number(limit), cursor: cursor ?? (kind === "requests" ? "" : 0) };
}

export function requestSource(request) {
  // This header is supplied by the Cloudflare edge, not JSON or X-Forwarded-For.
  const source = request.headers.get("CF-Connecting-IP");
  if (!matchesEntirely(/^[0-9a-fA-F:.]{3,45}$/, source)) {
    throw new HttpError(503, "service_unavailable", "A trusted edge request source is required.");
  }
  return source.toLowerCase();
}

export async function readJson(request, maxBytes = 4096) {
  const contentType = request.headers.get("Content-Type")?.split(";", 1)[0].trim().toLowerCase();
  if (contentType !== "application/json") {
    throw new HttpError(415, "unsupported_media_type", "Content-Type must be application/json.");
  }
  const encoding = request.headers.get("Content-Encoding");
  if (encoding && encoding.toLowerCase() !== "identity") {
    throw new HttpError(415, "unsupported_media_type", "Compressed request bodies are not supported.");
  }
  const tooLarge = () => new HttpError(413, "payload_too_large", `The request body exceeds ${maxBytes} bytes.`);
  const contentLength = request.headers.get("Content-Length");
  if (contentLength !== null) {
    if (!matchesEntirely(/^[0-9]+$/, contentLength)) {
      throw new HttpError(400, "invalid_request", "Invalid Content-Length.");
    }
    if (Number(contentLength) > maxBytes) throw tooLarge();
  }
  if (!request.body) throw new HttpError(400, "invalid_json", "The request body must be valid UTF-8 JSON.");
  const reader = request.body.getReader();
  const chunks = [];
  let length = 0;
  try {
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      length += value.byteLength;
      if (length > maxBytes) {
        void reader.cancel().catch(() => {});
        throw tooLarge();
      }
      chunks.push(value);
    }
  } catch (error) {
    if (error instanceof HttpError) throw error;
    throw new HttpError(400, "invalid_json", "The request body must be valid UTF-8 JSON.");
  } finally {
    reader.releaseLock();
  }
  const bytes = new Uint8Array(length);
  let offset = 0;
  for (const chunk of chunks) {
    bytes.set(chunk, offset);
    offset += chunk.byteLength;
  }
  try {
    return JSON.parse(new TextDecoder("utf-8", { fatal: true }).decode(bytes));
  } catch {
    throw new HttpError(400, "invalid_json", "The request body must be valid UTF-8 JSON.");
  }
}
