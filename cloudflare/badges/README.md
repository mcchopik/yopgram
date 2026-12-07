# Badges Worker

Public clients can look up public badges and submit an **unverified request**.
Requests never grant badges. An administrator must independently verify the
Telegram identity before awarding a badge. The Worker does not fetch Telegram
profiles and has no client claim, login or identity-proof endpoint.

All stored Telegram IDs, badge fields, request contents and audit contents are in
AES-256-GCM encrypted payloads. Domain-separated HMAC-SHA-256 keys identify and
route records across three independently bound D1 databases. Only trusted admin
tooling holds `BADGE_ADMIN_TOKEN`; neither it nor either storage key belongs in
Android resources, app code, Wrangler `[vars]` or the repository.

## API

| Method | Path | Access | Behavior |
| --- | --- | --- | --- |
| GET | `/v1/badges/<telegram-user-id>` | Public | Only visible, unexpired public badge fields, sorted by badge ID. |
| POST | `/v1/requests` | Public | Receive an unverified request, subject to source budgets and duplicate suppression. Never awards a badge. |
| POST | `/v1/badges/<telegram-user-id>` | Admin bearer token | Create or replace one badge, with attribution and an explicit identity-verification attestation. |
| DELETE | `/v1/badges/<telegram-user-id>/<badge-id>` | Admin bearer token | Revoke an assignment; repeating a deletion succeeds. |
| GET | `/v1/admin/requests?shard=0` | Admin bearer token | Decrypted request listing for one shard. |
| POST | `/v1/admin/requests/<telegram-user-id>` | Admin bearer token | Mark a pending request reviewed or rejected. Never awards a badge. |
| GET | `/v1/admin/audit?shard=0` | Admin bearer token | Decrypted admin mutation audit for one shard. |
| OPTIONS | `/v1/badges/<telegram-user-id>` | Public | Preflight for public GET only. |
| OPTIONS | `/v1/requests` | Public | Preflight for public POST with `Content-Type` only. |

There is **no public request listing or request-status lookup**, even for someone
who supplies the same Telegram ID. Public request receipts disclose neither
whether a request already existed nor its review state. Admin lists require the
bearer token before parsing list parameters or accessing storage. They receive
no CORS grants. Public badge GETs and request POSTs allow any browser origin;
neither grants credentials or an authorization header through preflight.

Telegram IDs must be canonical positive decimal **strings** in the range
`1`–`4503599627370495` (52 bits), with no signs, leading zeros, usernames,
fractions or exponent notation. Supplying a valid ID does not prove ownership.

### Public badge lookup

A valid unknown ID returns `200` with `{"badges":[]}`. A populated response is:

```json
{"badges":[{"id":"supporter","label":"Supporter","color":"#16A34A","awarded_by":"Yopgram team","expires_at":null}]}
```

These are the only public fields. The response does not echo the queried account
ID or include a profile, name, phone, username, request, audit, visibility flag,
verification attestation or internal timestamp. Private badges and badges whose
expiry is less than or equal to the current Unix time are filtered after
decryption. Reads never register a user or award a badge. On first use they
initialize encrypted storage-key check records, which contain no account data.

`label` and `awarded_by` are intentionally public display text. Administrators
must use suitable badge labels and a team/organization alias, without personal
or contact information. `awarded_by` is admin-supplied display attribution; a
shared admin token does not identify or authenticate a particular human issuer.

### Public badge request

POST JSON, at most **512 bytes** including whitespace and multibyte UTF-8:

```json
{"telegram_user_id":"123456789","badge_id":"supporter"}
```

Only these two fields are accepted. `badge_id` uses the same syntax as an award's
`id` below. Profile, contact, free-text message, label, proof, `identity_verified`
and auto-grant fields are rejected. The server stores `status: "pending"` and
`identity_verified: false`. Every accepted, duplicate or cooldown-suppressed
submission receives the same `202` body:

```json
{"status":"received","identity_verified":false,"message":"The supplied Telegram user ID is unverified. Requests do not grant badges. An admin must independently verify identity before awarding a badge."}
```

An atomic insertion allows **one pending request per claimed Telegram ID** across
all badge IDs. A duplicate cannot replace the original. Pending requests remain
suppressed until admin review; reviewed/rejected records allow one replacement
only after a further **24 hours**. Current request records are retained for
admin review; they are not a public directory or an unlimited request history.

Every valid submission, including duplicates, spends a persistent budget of
**5 per UTC clock hour and 20 per UTC day per edge source IP**. A single atomic
counter update prevents concurrent budget bypasses. Source routing is independent
of the target ID, so targeting different shards does not multiply the budget.
The Worker trusts Cloudflare's `CF-Connecting-IP` header, HMACs it before SQL, and
stores no clear IP. Missing or malformed source headers fail closed with `503`;
JSON and `X-Forwarded-For` cannot supply a replacement. Local tests supply a
synthetic edge header. Expired source counters are cleaned in bounded batches.
The source budget is charged before the target write; a target storage failure
still consumes budget. Limits return `429` with `Retry-After: 3600`; a daily
budget may require a longer wait. Fixed windows permit a burst across a boundary.

This bounds duplicates and traffic from one source. Shared IPs share a budget;
distributed sources can still submit spam or claim someone else's ID. An
attacker can occupy a claimed ID's pending request. Admin review must treat every
public request as an unauthenticated suggestion, with no authority over awards.
Production abuse protection also needs separately provisioned edge rate limits
or an appropriate identity/challenge service.

### Admin awards and review

Use `Authorization: Bearer <BADGE_ADMIN_TOKEN>` over HTTPS from trusted tooling.
The existing secret must be retained. It must contain 32–256 printable ASCII
characters without spaces. Query parameters and JSON do not authorize admin
access. Authorization is checked before reading mutation bodies or using D1.

Award POST accepts only these fields, with a **4096-byte** body limit:

| Field | Required | Validation |
| --- | --- | --- |
| `id` | Yes | 1–32 ASCII characters matching `[a-z][a-z0-9_-]{0,31}`. |
| `label` | Yes | 1–64 Unicode code points, no surrounding whitespace, controls, bidi overrides/isolates or unpaired surrogates. |
| `color` | Yes | `#RRGGBB`; normalized to uppercase. |
| `awarded_by` | Yes | Public display attribution with the same text bounds as `label`. |
| `identity_verified` | Yes | Must be exactly `true`: the admin attests to independent identity verification. |
| `is_public` | No | Boolean; defaults to `true`. |
| `expires_at` | No | `null` for no expiry (default), or a future Unix timestamp in whole seconds as a safe JSON integer. |

```json
{"id":"supporter","label":"Supporter","color":"#16A34A","awarded_by":"Yopgram team","identity_verified":true,"is_public":true,"expires_at":null}
```

An award returns `200` with `{"badge":{...}}`, including normalized badge fields
and `is_public`. It replaces all badge fields for that user/badge ID. Omitting
`is_public` makes a private badge public; omitting expiry removes the old expiry.
To rename an ID, create the new assignment and revoke the old one. DELETE returns
`{"ok":true}`. Awards, replacements and revocations each write an encrypted audit
entry in the **same D1 transaction** as the mutation. Audit failure rolls back the
mutation. Repeated revocations are also audited.

Review POST accepts a maximum **512-byte** body with only `status` and
`identity_verified`. Use `{"status":"reviewed","identity_verified":true}` only
after independently verifying identity, or
`{"status":"rejected","identity_verified":false}` to reject without verification.
`reviewed` requires `true`; a rejection may also record a verified identity. Review
returns the admin-only request record, sets the resubmission cooldown and writes
an encrypted audit atomically. Concurrent reviews use a conditional update to
avoid overwriting a changed record. Missing requests return `404`; already
reviewed or changed requests return `409`.

Review and award are separate admin actions. Marking a request reviewed does not
award anything, and an award still requires its own explicit attestation. That
boolean records the administrator's assertion; it is **not Telegram identity
proof**. This backend cannot independently verify it without additional trusted
Telegram integration and credentials.

Both admin listings require `shard=0`, `shard=1` or `shard=2`. Repeat the request
for all three shards to review the full dataset. Optional `limit` defaults to 25
and is bounded to 1–100; `cursor` must be the previous response's `next_cursor`.
Unknown/repeated parameters are rejected. Responses are
`{"shard":0,"requests":[...],"next_cursor":null}` or
`{"shard":0,"audit":[...],"next_cursor":null}`. Requests sort by opaque user key;
audit entries sort by increasing per-shard sequence. A non-null cursor indicates
another page. There is no total ordering across shards. Audit records show the
target, action, badge/review fields and time; the shared token cannot distinguish
individual administrators. Source IPs and bearer tokens are never in audits.

All application responses use JSON, `Cache-Control: no-store` and
`X-Content-Type-Options: nosniff`. Errors have shape
`{"error":{"code":"invalid_badge","message":"..."}}`. Common statuses are
`400` invalid input, `401` bad admin authorization, `404` unknown resources, `405`
unsupported methods, `409` review conflict, `413` oversized bodies, `415`
unsupported media/encoding, `429` source budget, `503` missing configuration and
generic `500` storage, authentication-tag or runtime failures. JSON must be valid
UTF-8; compressed bodies are rejected. Declared and actual streamed byte lengths
are bounded. All SQL values are bound parameters, with no clear user content.
Logs contain only a generic failure message, never bodies, IDs, SQL or secrets.

## Storage and key management

Each shard uses the same schema and migrations. User routing is
`uint32(first four HMAC bytes) % 3`, with the first four bytes interpreted in big
endian order. A domain-separated HMAC of the canonical user ID gives `user_key`;
another includes both the user and badge ID to give `badge_key`. Source budgets
route using a separate HMAC domain for the edge IP. Audit event keys use a
separate HMAC domain over a random UUID. A plain hash of guessable Telegram IDs
is not used. No API accepts lookup keys in place of verified admin authorization.

Badges, requests, audits and storage-key checks use random **96-bit nonces** and
**128-bit AES-GCM authentication tags**. Payloads are versioned envelopes
`1.<base64url-nonce>.<base64url-ciphertext-and-tag>`. Authenticated additional data
binds the application version, record type, shard number and lookup keys, so
moving a payload to another user, table or shard fails authentication. Both
storage keys are authenticated against encrypted check records on all shards
before serving data. A wrong AES or HMAC key fails with a generic `500`; it must
not silently produce an empty account. All three shards therefore must be
available even when looking up one user's badges.

Required Worker secrets:

| Secret | Purpose | Required value |
| --- | --- | --- |
| `BADGE_ADMIN_TOKEN` | Admin authorization only | Existing configured secret; retain its value and keep the local copy outside the repository. |
| `BADGE_INDEX_KEY` | HMAC-SHA-256 indexing and routing only | Independent cryptographically random **32 raw bytes**, encoded as 64 hex characters or canonical unpadded base64url (43 characters). |
| `BADGE_ENCRYPTION_KEY` | AES-256-GCM payload encryption only | A different independent random **32 raw bytes**, with the same strict encoding rules. |

Hex is case-insensitive. Padded base64, ordinary base64 using `+` or `/`,
noncanonical padding bits, whitespace, passphrases and keys of other sizes are
rejected. The two storage keys must differ even if expressed using different
encodings. Reusing the admin secret's text as a storage key is also rejected.
Generate and save the two new keys in trusted secret tooling; for example,
`openssl rand -hex 32` produces a correctly sized hex value. Do not paste generated
values into source or shell command arguments. Set each new Cloudflare secret
using Wrangler's interactive prompt when provisioning is authorized:

```sh
npx wrangler secret put BADGE_INDEX_KEY
npx wrangler secret put BADGE_ENCRYPTION_KEY
```

These commands are operator steps, not part of tests or the dry run. There is no
reason to read, reset or replace the existing `BADGE_ADMIN_TOKEN` for this upgrade.
Back up both new keys securely before the first use. Losing the encryption key
loses the data; losing/changing the index key loses routing and lookup access.
Rotation requires an offline decrypt/re-encrypt process, plus reindexing and
resharding if the index key changes. Simply replacing a secret is not a supported
rotation strategy. The backend has no automatic key recovery or rotation tool.

Only HMAC keys, ciphertext, audit sequence numbers, request cooldown timestamps,
and rate-window timestamps/counters remain visible in active SQL rows. Database
sizes, row relationships, ciphertext lengths and activity are not hidden. These
protections address a database-only disclosure without the Worker secrets. They
do not defend against an operator/provider with access to both data and secrets.

## Exact Cloudflare resources and migration

The configured Worker is **`yopgram-badges`**, with these **three distinct D1
databases** bound to it:

| Binding | Database name | Database ID |
| --- | --- | --- |
| `DB_0` | `yopgram-badges` | Existing `e30097a9-1be7-498a-90e8-3e7d93572c1d`. |
| `DB_1` | `yopgram-badges-1` | Must create; replace `00000000-0000-0000-0000-000000000001` in `wrangler.toml`. |
| `DB_2` | `yopgram-badges-2` | Must create; replace `00000000-0000-0000-0000-000000000002` in `wrangler.toml`. |

Two new databases and two new storage secrets are required; the Worker, first
database and admin token already exist. Keep binding names exactly as above and
do not point multiple bindings at the same database. All bindings share the
`migrations/` directory, applied **independently to each database**. A Cloudflare
account with permissions for this Worker, D1 creation/migration and Worker
secrets is needed for these future operator steps:

```sh
npx wrangler d1 create yopgram-badges-1
npx wrangler d1 create yopgram-badges-2
# Record the returned IDs in wrangler.toml, provision both new storage secrets,
# then, during an authorized maintenance window:
npm run db:remote
```

`0001_badge_assignments.sql` is preserved as the deployed migration history.
`0002_encrypted_shards.sql` checks that its legacy table is empty, drops that
plaintext schema and creates the encrypted schema. Fresh shards apply both
files. **If any legacy assignment exists, migration 0002 intentionally fails and
rolls back.** It does not silently drop assignments, copy them as plaintext or
pretend SQL alone can encrypt and reshard them. Inspect the existing deployment
privately before the upgrade. Nonempty data requires a separately prepared,
trusted offline export/conversion using the storage keys, with verified
re-encryption, new HMAC indexes and redistribution, or explicit operator
authorization to discard it. No such data conversion or remote inspection has
been performed here.

Use a maintenance window: the old Worker expects the legacy table, and the new
Worker requires the new schema on all three shards and both storage secrets.
Schema application and a Worker deployment are not one transaction. Do not send
traffic between these incompatible versions during the cutover. D1 backups,
time-travel history and earlier exports may retain old plaintext even after a
table is dropped; this migration does not erase historical provider copies.

After resource provisioning and migration have been separately authorized and
completed, a future operator can deploy the Worker using `npm run deploy`. No
resource creation, remote migration, secret write or deployment is part of the
verification commands below.

## Local setup and verification

Use Node.js **22.13 or newer** and npm from `cloudflare/badges/`:

```sh
npm ci
npm test
npm run check
```

Tests use Node's test runner and three isolated in-memory `node:sqlite` databases,
apply the real migrations, and execute the Worker's SQL through a transactional
D1 adapter. They cover encrypted SQL rows/parameters, HMAC and AES with Node
crypto cross-checks, nonce freshness, tampering and wrong keys, shard routing,
admin auth, request privacy/limits/review, public field filtering, atomic audits,
migration safety and the existing ID/text/JSON/stream/CORS validations. Node may
emit an experimental SQLite warning. `npm run check` runs
`wrangler deploy --dry-run --outdir dist`; it bundles and shows bindings without
deploying. These checks do not exercise the live Cloudflare deployment.

For local runtime work, `npm run db:local` applies both migrations to all three
local shards. Create an ignored `.dev.vars` privately with distinct local values
for the three secret names above, then use `npm run dev`. Keep production secrets
in Cloudflare and their existing secure external storage. `.dev.vars*`, `.env*`,
`node_modules/`, `.wrangler/` and `dist/` are ignored. Placeholder database IDs
work locally; they must be replaced before a remote migration or deployment.

## Security boundaries and external prerequisites

* D1 is **Cloudflare-managed infrastructure**, and the Worker runs at Cloudflare.
  Three bindings/databases provide application sharding, not three user-controlled
  independent servers or independent provider trust domains. Actual independent
  servers would require separately provisioned infrastructure and a different
  storage integration.
* HTTPS protects traffic in transit. The public ID-based lookup remains
  **enumerable** unless separately provisioned platform edge rate-limiting or
  identity proof restricts it. This repository does not configure WAF/rate-limit
  rules or an edge identity service. Request budgets do not rate-limit public
  GETs, block distributed scraping, or prove account ownership. IDs are still in
  lookup URLs and may appear in platform access logs outside this Worker.
* Cryptography does **not hide public badges returned by design**. It protects
  stored records; someone who queries a public badge can read its display fields,
  including attribution. Worker secrets, admin tooling and provider access remain
  trust boundaries. Audits share the database and are not an external immutable
  ledger; replay, deletion or rollback by a storage administrator is outside this
  design's guarantees.
* Automated Telegram identity proof requires a trusted Telegram bot/backend
  integration, its credentials and a separately designed verification protocol.
  None is provisioned here. An unauthenticated caller-supplied Telegram ID and an
  admin's boolean attestation are not Telegram-signed proof. There is no client
  claim or identity-proof flow, automatic grant, Telegram profile lookup, or
  automatic request-to-award conversion without that external work.
