import { unavailable } from "./errors.js";
import { matchesEntirely } from "./validation.js";

const encoder = new TextEncoder();

function base64url(bytes) {
  return btoa(String.fromCharCode(...bytes)).replaceAll("+", "-").replaceAll("/", "_").replace(/=+$/, "");
}

function decodeBase64url(value) {
  if (!matchesEntirely(/^[A-Za-z0-9_-]+$/, value)) throw new Error("Invalid encoding");
  const bytes = Uint8Array.from(atob(value.replaceAll("-", "+").replaceAll("_", "/")), (c) => c.charCodeAt(0));
  if (base64url(bytes) !== value) throw new Error("Noncanonical encoding");
  return bytes;
}

function secretBytes(value) {
  try {
    if (matchesEntirely(/^[0-9a-fA-F]{64}$/, value)) {
      return Uint8Array.from(value.match(/../g), (pair) => Number.parseInt(pair, 16));
    }
    if (matchesEntirely(/^[A-Za-z0-9_-]{43}$/, value)) {
      const bytes = decodeBase64url(value);
      if (bytes.length === 32) return bytes;
    }
  } catch {
    // Configuration errors never include a secret or its encoding.
  }
  throw unavailable();
}

export function shardFor(key) {
  return Number.parseInt(key.slice(0, 8), 16) % 3;
}

export async function createVault(env) {
  const indexBytes = secretBytes(env.BADGE_INDEX_KEY);
  const encryptionBytes = secretBytes(env.BADGE_ENCRYPTION_KEY);
  if (indexBytes.every((byte, i) => byte === encryptionBytes[i])
      || env.BADGE_ADMIN_TOKEN === env.BADGE_INDEX_KEY || env.BADGE_ADMIN_TOKEN === env.BADGE_ENCRYPTION_KEY) {
    throw unavailable();
  }
  const indexKey = await crypto.subtle.importKey("raw", indexBytes, { name: "HMAC", hash: "SHA-256" }, false, ["sign"]);
  const encryptionKey = await crypto.subtle.importKey("raw", encryptionBytes, "AES-GCM", false, ["encrypt", "decrypt"]);
  const context = (kind, shard, keys) => encoder.encode(JSON.stringify(["yopgram-badges", 1, kind, shard, ...keys]));

  return {
    async lookup(domain, ...parts) {
      const mac = await crypto.subtle.sign("HMAC", indexKey, encoder.encode(JSON.stringify(["yopgram-badges", 1, domain, ...parts])));
      return Array.from(new Uint8Array(mac), (byte) => byte.toString(16).padStart(2, "0")).join("");
    },
    async encrypt(kind, shard, keys, data) {
      const iv = crypto.getRandomValues(new Uint8Array(12));
      const encrypted = await crypto.subtle.encrypt({
        name: "AES-GCM", iv, additionalData: context(kind, shard, keys), tagLength: 128,
      }, encryptionKey, encoder.encode(JSON.stringify(data)));
      return `1.${base64url(iv)}.${base64url(new Uint8Array(encrypted))}`;
    },
    async decrypt(kind, shard, keys, payload) {
      if (typeof payload !== "string" || payload.length > 16384) throw new Error("Invalid encrypted record");
      const parts = payload.split(".");
      if (parts.length !== 3 || parts[0] !== "1") throw new Error("Invalid encrypted record");
      const iv = decodeBase64url(parts[1]);
      const encrypted = decodeBase64url(parts[2]);
      if (iv.length !== 12 || encrypted.length < 16) throw new Error("Invalid encrypted record");
      const decrypted = await crypto.subtle.decrypt({
        name: "AES-GCM", iv, additionalData: context(kind, shard, keys), tagLength: 128,
      }, encryptionKey, encrypted);
      const data = JSON.parse(new TextDecoder("utf-8", { fatal: true }).decode(decrypted));
      if (data === null || typeof data !== "object" || Array.isArray(data)) throw new Error("Invalid encrypted record");
      return data;
    },
  };
}
