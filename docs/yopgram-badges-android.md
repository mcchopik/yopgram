# Android badges: standalone client and UI

This phase adds files only under `messenger/badges/`, `ui/badges/`, and this
document. The components have no entry point in Settings, Yopgram settings,
profiles, chat lists, or other existing surfaces. No manifest or string resources
are needed: `BadgeRequestActivity` is a Telegram `BaseFragment`, not an Android
manifest activity. Another integrator must deliberately create and place these
components.

## Worker contract and privacy boundary

The implementation follows `cloudflare/badges/src/worker.js`, `validation.js`,
and the public whitelist in `storage.js`:

| Operation | Request | Accepted response |
| --- | --- | --- |
| Lookup | `GET /v1/badges/{positive-decimal-user-id}` | HTTP 200, `{"badges":[...]}`; an unknown ID returns an empty array. |
| Request | `POST /v1/requests`, JSON `{"telegram_user_id":"123","badge_id":"supporter"}` | HTTP 202, `status: "received"`, `identity_verified: false`. |

The immutable `Badge` DTO contains exactly `id`, `label`, `color`, `awardedBy`
(`awarded_by`), and nullable `expiresAt` (`expires_at`, Unix seconds). Unknown
response fields are discarded with bounds on nesting and member counts. There
is no raw JSON, profile, phone, username, request history, visibility flag,
identity attestation, or internal timestamp in the badge DTO or lookup callback.
Attribution is public display text supplied by the administrator; it does not
authenticate a particular issuer. A community badge is not Telegram verification.

The public GET endpoint is **enumerable**. An external client can try successive
valid Telegram IDs and collect their public badges. HTTPS and encrypted Worker
storage do not prevent this. Knowing an ID does not establish its ownership.

`BadgePreferences.isBadgeDisplayEnabled(account)` controls only what this local
app displays for that viewing account. It defaults to **true**. Disabling it
hides all badge strips for that account, dismisses badge details, prevents
lookups through this controller, cancels in-flight display lookups, and clears
the controller's cache for that account. It does **not** make that user's own
awards private, revoke anything, or prevent another app, account, device, or
external client from reading the public endpoint. This is not a global opt-out.
A trustworthy self-service global opt-out needs a backend with verified identity
and an authorized visibility mutation; the current Worker has neither. Do not
add a visibility POST based only on a caller-supplied Telegram ID.

Only an explicit request-screen confirmation can initiate a POST in this UI.
The controller derives its request target internally from the selected signed-in
account. It checks the account and identity before queuing, on the worker thread,
immediately before writing the body after connection setup, and before delivery.
Logout/account switching cancels outstanding requests. Bytes already sent before
an account change, cancellation, or timeout cannot be recalled. A lost response
may still mean the server received the request; retry is always another explicit
user action. No background submission, automatic retry, or automatic award occurs.

These local checks are not proof for the Worker. A modified or external client
can submit a different ID to the public request endpoint. The receipt intentionally
does not distinguish a new, pending, duplicate, cooldown-suppressed, reviewed,
or rejected request. The UI says only that an unverified request was received for
review. Independently verified admin review and a separate award are still needed.

## API and ownership

Construct a shared controller on the UI thread. Supply the real deployment's
HTTPS origin; this phase does not guess a workers.dev subdomain. Supply a small,
approved list of requestable badge IDs and labels:

```java
// Illustrative origin/catalog: replace with the deployment's approved public configuration.
BadgesController badges = new BadgesController(
        "https://badges.example",
        Arrays.asList(new BadgeRequestOption("supporter", "Supporter")));
```

The Worker has no public catalog/discovery endpoint and currently validates only
badge-ID syntax on POST. Android therefore accepts requests only for IDs in the
immutable catalog supplied to its controller, at most 32 unique entries. Empty
catalogs are supported and show an unavailable-selection message. Do not infer
requestable IDs from another user's awards or treat the illustrative catalog as
server-advertised availability.

| API/component | Integrator responsibility |
| --- | --- |
| `badges.lookup(account, userId, callback)` | Call on the UI thread for a positive user ID, range `1..4503599627370495`. Callback receives immutable public badges or a fixed `BadgeError`, on the UI thread. Retain/cancel the returned handle when rebinding or leaving. |
| `badges.isBadgeDisplayEnabled(account)` / `BadgePreferences.isBadgeDisplayEnabled(account)` | Use this gate before any custom rendering, including cached or already loaded badges. Default visible does not require opening the request UI. |
| `BadgePreferences.setBadgeDisplayEnabled(account, enabled)` | UI thread, signed-in account. Persists the local viewing preference. |
| `BadgePreferences.observe(account, listener)` | UI thread; close the subscription on detach/destroy. Custom surfaces must clear visible badges when the gate changes. |
| `BadgeStripView(context, resourcesProvider)` | Wrapping, RTL-aware, accessible plain-text chips with attribution/expiry details and contrasting text. Add to a separately measured area; `bind(badges, account, userId)` on every row/profile bind. Handles preference changes, detach, expiry, and logout. |
| `strip.clearBinding()` | Call when recycling a row or destroying its owning surface. Cancels callbacks, closes details, clears children, and removes observers. Detach also cancels; reattach reloads the retained binding if its identity still matches. |
| `strip.refresh()` / `badges.clearAccountCache(account)` | Explicitly invalidate after a known award/revocation; there is no polling or push update mechanism in this phase. |
| `BadgeDisplayPreferenceView(context, account, resourcesProvider)` | Standalone local display toggle with an explanation of its local scope. It also appears inside the new request screen. |
| `new BadgeRequestActivity(badges, account)` | Present deliberately with `presentFragment(...)`. It opens only for the selected signed-in account. Choosing a radio option does not submit; Send opens a data-disclosure confirmation. |
| `badges.submitRequestForCurrentAccount(account, badgeId, callback)` | Public integration seam for an explicit confirmation only. No overload accepts a target user ID, auth token, session, or arbitrary JSON. One request can be in flight per account per controller. |
| `badges.close()` | UI thread, when the shared controller's owning scope ends. Cancels operations, clears memory, unregisters observers, and shuts down executors. Do not close an instance still shared by other surfaces. |

The current request screen uses existing localized Send, Cancel, Loading, and OK
strings where applicable. Badge-specific copy uses fallback English in Java.
There are no added XML resources. Themes supply the request screen's background
and text colors; chip backgrounds use validated public badge colors. Native radio
controls/buttons follow the Android context theme. Visual/theme/device testing is
still required when a surface is wired.

## Non-invasive integration seams inspected

| Existing surface | Relevant seam and layout constraint |
| --- | --- |
| `ui/ProfileActivity.java` | Header `nameTextView` is created near line 5490 inside `avatarContainer2`; `updateProfileData(boolean)` is near line 11690. The left/right/right2 drawables already carry bot verification, emoji status, premium, verified, scam, and fake states. A future integrator should reserve a separate badge row near the profile information/header and bind only the resolved `userId`. Header transforms and expansion require an explicit layout decision. Clear in `onFragmentDestroy()` (near line 2368); consider refresh in `onResume()` (near line 9842) after a known change. |
| `ui/Cells/UserCell.java` | `setData(...)` near line 342 can bind users, chats, and encrypted chats. The FrameLayout owns a name `SimpleTextView`, bot verification, and emoji/premium drawables. A wrapper/extra measured area can host the strip; resolve only a `TLRPC.User.id`. Rebind/clear on every `setData`, including empty and non-user rows, and honor attach/detach near lines 866/874. |
| `ui/Cells/ManageChatUserCell.java` | `setData(...)` near line 167 and `recycle()` near line 408 are suitable future lifecycle seams. The fixed name/status layout needs additional measured space before hosting badges. |
| `ui/Cells/ProfileSearchCell.java` | `setData(...)` near line 218 and detach near line 339 manage recycled data. Names/status badges use custom layout/drawing (`updateStatus(...)` near line 810); this is not a free `SimpleTextView` drawable slot. Prefer a wrapper with reserved space or an explicitly designed drawing adapter. |
| `ui/Cells/DialogCell.java` | `setDialog(...)` near lines 802/907 and attach/detach near lines 1005/969 identify binding/lifecycle seams. Much of the cell is custom canvas drawing in `onDraw(...)` near line 3874. A future integrator must allocate width/height and accessible content deliberately. Never start network requests from `onDraw`. |

These are inspection notes, not patches to those classes. Line numbers describe
the inspected working tree and may move. A recycled row must cancel the old
handle, clear its badges immediately, and verify both account and user identity
before applying a callback. `BadgeStripView` implements that behavior using a bind
generation and captured viewing identity. A custom renderer must do the same and
recheck expiry and the display preference at delivery/render time. Do not pass a
negative group ID or an encoded secret-dialog ID to the user lookup endpoint.

## Resource and transport limits

* HTTPS origins only, default/443 port, no embedded credentials, path, query, or
  fragment. Platform certificate/hostname checks remain active. All redirects
  are rejected, including same-origin redirects, for both methods.
* Two worker threads, 32 queued operations, one deadline scheduler. Saturation
  reports `BUSY`. Queue time counts toward the 15-second operation deadline.
  Connect/read timeouts are each five seconds; the overall timer cancels and
  disconnects slow operations. The callback deadline also bounds stalled
  connection/DNS work, although platform blocking calls may take time to unwind.
* JSON UTF-8 only, at most 32 KiB declared and streamed; wrong content types,
  compressed responses, length mismatches, malformed UTF-8/JSON, duplicate
  members/IDs, more than 32 badges, and invalid required fields fail closed.
* IDs and six-digit colors follow Worker syntax; labels/attribution allow at most
  64 Unicode code points without surrounding whitespace, controls, or bidi
  overrides/isolates/unpaired surrogates. Android additionally rejects invisible
  format characters except ZWNJ/ZWJ. Expiry must be null or a positive safe integer
  in canonical whole seconds. Expired badges are removed on decode, cache read,
  callback delivery, and strip rendering; strips schedule local expiry checks.
* The per-controller LRU contains at most 128 account/identity/target entries,
  with 60-second positive and 15-second empty-result TTLs on a monotonic clock.
  It stores sanitized DTOs in private process memory only. There is no persisted
  response, stale-on-error fallback, or shared HTTP/disk cache. The deliberate
  short application memory cache can show a revocation until TTL/explicit refresh.
* Each account slot's two-field preference uses `Context.MODE_PRIVATE` in
  `yopgram_badges_display_<account>`, bound to its local signed-in user ID. Slot
  reuse by a different identity defaults to visible; the next preference write
  replaces the old identity's record. Logout clears active controller lookups and
  cached data; it does not change Worker records.
* Request bodies have exactly the two documented public identifiers, below the
  Worker's 512-byte limit. This transport does not use Telegram's authenticated
  networking, read auth/session keys, accept arbitrary headers/proofs, or access
  admin/storage keys. No URL, identifier, body, or raw network error is logged.
  HTTP caching is disabled and cookie headers are empty. An installed global
  `CookieHandler` makes this client fail closed to avoid ambient cookie injection;
  no shared cookie handler is modified.

## Validation

Run the host tests from the repository root:

```sh
python3 TMessagesProj/src/main/java/org/telegram/messenger/badges/tests/test_badges.py
```

The runner compiles production DTO/parser, HTTPS transport, cache, preference,
and controller code with JDK 17 and the project's existing Gson 2.11 dependency.
Small Android/account/notification stubs provide deterministic local lifecycles;
fake HTTPS connections exercise the real request construction and bounded reads
without network access. Tests cover hostile JSON/text/types, exact public fields,
receipt semantics, redirects/size/encoding limits, LRU/TTL/expiry, preference
identity isolation, hidden-display delivery, signed-out/catalog rejection,
account changes during TLS and after response completion, cancellation/logout,
queue saturation and queued-request switching, and the real 15-second deadline.

If `ANDROID_JAR` is available, a further check compiles all new client and UI
sources against the real Android platform API with surrounding Telegram classes
stubbed. This verifies API usage and types, not the complete app dependency graph
or UI behavior on a device. `JAVA_HOME`, `GSON_JAR`, and `ANDROID_JAR` can specify
tool locations; the runner also recognizes the local `/tmp/opencode/toolchain`.
No Gradle configuration is changed, and no full APK build or device UI test is
implied by these checks.
