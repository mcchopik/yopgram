import assert from "node:assert/strict";
import { createDecipheriv, createHmac } from "node:crypto";
import { test } from "node:test";
import { createVault, shardFor } from "../src/crypto.js";

const env = { BADGE_INDEX_KEY: "ab".repeat(32), BADGE_ENCRYPTION_KEY: "cd".repeat(32) };

test("lookup keys use domain-separated HMAC-SHA-256, not a guessable hash of the ID", async () => {
  const vault = await createVault(env);
  const key = await vault.lookup("user", "123456789");
  const expected = createHmac("sha256", Buffer.from(env.BADGE_INDEX_KEY, "hex"))
    .update(JSON.stringify(["yopgram-badges", 1, "user", "123456789"])).digest("hex");
  assert.equal(key, expected);
  assert.equal(shardFor(key), Number.parseInt(expected.slice(0, 8), 16) % 3);
  assert.notEqual(await vault.lookup("badge", "123456789", "supporter"), await vault.lookup("badge", "2", "supporter"));
  assert.notEqual(await vault.lookup("request-source", "123456789"), key);
});

test("payloads are AES-256-GCM with fresh 96-bit nonces and authenticated record/shard context", async () => {
  const vault = await createVault(env);
  const keys = ["a".repeat(64), "b".repeat(64)];
  const data = { telegram_user_id: "123456789", label: "Private Label" };
  const first = await vault.encrypt("badge", 1, keys, data);
  const second = await vault.encrypt("badge", 1, keys, data);
  assert.notEqual(first, second);
  assert.deepEqual(await vault.decrypt("badge", 1, keys, first), data);
  const [, ivString, ciphertextString] = first.split(".");
  const iv = Buffer.from(ivString, "base64url");
  const ciphertext = Buffer.from(ciphertextString, "base64url");
  assert.equal(iv.length, 12);
  const decipher = createDecipheriv("aes-256-gcm", Buffer.from(env.BADGE_ENCRYPTION_KEY, "hex"), iv);
  decipher.setAAD(Buffer.from(JSON.stringify(["yopgram-badges", 1, "badge", 1, ...keys])));
  decipher.setAuthTag(ciphertext.subarray(-16));
  assert.deepEqual(JSON.parse(Buffer.concat([decipher.update(ciphertext.subarray(0, -16)), decipher.final()]).toString()), data);
  for (const [kind, shard, otherKeys] of [["request", 1, keys], ["badge", 0, keys], ["badge", 1, [keys[1], keys[0]]]]) {
    await assert.rejects(vault.decrypt(kind, shard, otherKeys, first));
  }
  const wrongVault = await createVault({ ...env, BADGE_ENCRYPTION_KEY: "ef".repeat(32) });
  await assert.rejects(wrongVault.decrypt("badge", 1, keys, first));
  for (const invalid of ["", "plaintext", first.replace(/^1\./, "2."), `${first}=`, `1.AA.${ciphertextString}`, `1.${ivString}.AA`]) {
    await assert.rejects(vault.decrypt("badge", 1, keys, invalid));
  }
});
