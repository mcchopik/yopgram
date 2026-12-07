<!-- SPDX-License-Identifier: GPL-2.0-or-later -->
# Yougram native plugin host

This is an independent implementation of the Yougram `.ygplugin` C ABI and the
manifest/settings contract for API **2.1–2.4**. Runtime implementation remains in
this directory and `src/main/java/org/telegram/messenger/plugins/yougram/`.

**APK integration is now wired:** the main CMake file attaches this fragment to
`tmessages.49`; `YopgramPluginController` starts after native loading and UserConfig,
restores enabled plugins, and closes/recreates the account manager on its serial
worker when the selected account or user identity changes. The regular app declares
`YopgramPluginsActivity` for SAF imports, listing, capability choices, enable/disable
and uninstall. Integration-owned uninstall closes the manager, retakes its file lock,
removes the registry pointer/private files, and restores the remaining plugins.
Incoming, acknowledged sent, and edited message snapshots are routed from existing
notifications. Automatic outgoing interception, slash-command consumption and chat
action menus remain unconnected. Settings navigation is exposed as a public intent
factory; the settings activity has not been edited. See
[APK integration notes](../../../docs/yopgram-plugins.md) for limits, verification,
the asynchronous outgoing interface and the pending CI Python setup.

The interface reference is [julfy-0/Yougram master at
636782ab13d0e9522a3d4d186cac91fb6d161d8d](https://github.com/julfy-0/Yougram/tree/636782ab13d0e9522a3d4d186cac91fb6d161d8d),
particularly `plugin-host/src/main/cpp/include/yougram_plugin.h`,
`PluginManifestReader.kt`, `PluginModels.kt`, `PluginPermission.kt`, and
`PluginApiVersion.kt`. `yougram_plugin.h` reproduces the **field order, types,
function signatures and entry symbol** of that interface, without packing or a
private ABI prefix. `YgPlugin` has no `on_unload` field. No upstream implementation
or SDK JSON helpers were copied. SPDX notices license this implementation under
GPL-2.0-or-later, consistently with this Android codebase; they do not assert a
license for the upstream repository, which has no root license at the pinned revision.

## Applied build entrypoint

The CMake fragment is **`TMessagesProj/jni/yopgram_plugins/yougram_plugins.cmake`**.
The existing tmessages target in `TMessagesProj/jni/CMakeLists.txt` now includes the
fragment and attaches its sources:

```cmake
include(yopgram_plugins/yougram_plugins.cmake)
target_sources(${NATIVE_LIB} PRIVATE ${YOPGRAM_PLUGIN_SOURCES})
```

`${NATIVE_LIB}` currently resolves to `tmessages.49`. For a target named `tm`, the
same attachment is `target_sources(tm PRIVATE ${YOPGRAM_PLUGIN_SOURCES})`.
The fragment applies C++17, exceptions and ordinary floating point semantics to
these two sources. The target needs `dl`; this repository already obtains it through
`wallet_engine_cpp`'s public link dependencies. Android pthreads are in libc. The
bridge uses exported `Java_org_telegram_messenger_plugins_yougram_NativeBridge_*`
symbols, which the existing `Java_*` export rule retains. It defines no
`JNI_OnLoad`, and requires no change to JNI registration. `@Keep` retains the Java
bridge and its static callbacks in release builds using the existing AndroidX dependency.

The application's existing native loader must load tmessages before `load`,
`enable`, or `restoreEnabled`. Missing native integration produces
`HOST_UNAVAILABLE`; importing, validating, listing and editing settings work without
loading any native library.

## Java entrypoints

```java
// Construct and call blocking operations on a background thread.
YougramPluginManager plugins = new YougramPluginManager(applicationContext, account);
YougramPluginManager.InstalledPlugin imported;
try (InputStream input = contentResolver.openInputStream(uri)) {
    imported = plugins.install(input); // InputStream ownership stays with the caller.
}
List<YougramPluginManager.InstalledPlugin> rows = plugins.list();
plugins.enable(imported.manifest.id, selectedPermissions);

// At startup, after the native loader and the account are ready:
plugins.restoreEnabled();

// Integration supplies SDK-shaped message payloads for this specific account.
plugins.dispatchEvent("message_received", messagePayload); // Future<?> for completion/errors.
Map<String, Object> result = plugins.interceptHook("before_send", sendPayload);
if (!Boolean.TRUE.equals(result.get("cancel"))) {
    String text = (String) result.get("text");
    // Continue the account's send operation with this text.
}

// Before sending a slash command, consume it when this returns true:
boolean consumed = plugins.dispatchCommand(chatId, text, replyTo);
// UI obtains commands()/actions() and calls invokeAction(pluginId, id, chatId, messageId).
// UI obtains settings(id), manifest.settings, and calls setSettings(id, values).
plugins.disable(imported.manifest.id); // on_disable, registry cleanup, dlclose.
plugins.close(); // Preserve remembered enablement; wait for accepted work, then release all libraries.
```

There is also a portable constructor accepting a private root, account number,
**process-compatible** ABI preference list and `Platform` callbacks. It is useful
for other embedders and tests. Platform methods must return promptly and enqueue UI
work; they must not synchronously call a manager lifecycle method. The Android
implementation posts Toast work onto the main looper.

`load(id)` performs `dlopen`, entry/version validation and `on_load` while remaining
disabled. `enable` calls `on_enable` once. `disable` and its `unload` alias call
`on_disable` if enabled, remove all registrations and close the library. Re-enabling
after disable calls `on_load` again. Construction only validates saved packages;
`restoreEnabled()` explicitly restores remembered enablement and grants. Updates
stop the old instance and start disabled with no grants. `close()` is idempotent.
Snapshots include manifest, state, actual enablement, remembered enablement, ABI,
archive SHA-256, grants and the latest error. Invalid saved records appear in
`scanErrors()` and are never loaded.

Installations, settings, storage, grants and writable `data_dir` are separate for
each account under the app's no-backup directory. A file lock prevents two managers
from writing one account's state. The SDK has process-global plugin state, so the
native runtime rejects loading one plugin id or one dlopen handle into multiple
account managers simultaneously (`PLUGIN_IN_USE`). Disable/unload the previous
account's instance before loading that plugin in another account. Account message
events must be routed only to their account's manager.

## Implemented host calls

Every call returns UTF-8 JSON `{"ok":true,"result":...}` or
`{"ok":false,"error":"message","code":"STABLE_CODE"}`. `error` remains a string
for compatibility with the SDK; `code` is an additional field. Returned C strings
use `malloc` and are released by `host->free_string`. Hook results must be
`malloc`/`strdup` allocations, as specified by the SDK, and are freed by the host.

| Methods | Permission / behavior |
| --- | --- |
| `get_app_info` | API 2.4, app version, SDK, selected process ABI, plugin id, data directory, language, bound account, actual grants, **implemented methods only**, `tdlib:false` |
| `storage_get`, `storage_set`, `storage_delete`, `storage_keys`, `storage_clear` | Own persistent string key/value storage; missing keys return null |
| `settings_get`, `settings_all`, `settings_set` | Typed switch/number/text/choice values, validated against the installed manifest |
| `toast` and `host->notify` | `ui`; bounded text, at most five toasts per ten seconds |
| `register_command`, `unregister_command` | `hooks`; command/alias collision checks, up to 32 commands, 8 aliases each |
| `register_action`, `unregister_action` | `ui`; `message_menu` / `chat_menu`, up to 32 actions; integration renders the registry |
| `send_to_plugin` | `ipc`; same-account, enabled recipient must also have an `ipc` grant; payload at most 64 KiB |
| `host->log` | Bounded UTF-8 Logcat messages; no permission needed |

Installation grants no permissions. `enable(id, grants)` validates and persists a
subset of the declared permissions; `enable(id)` reuses that subset. Undeclared or
ungranted host capabilities return `PERMISSION_DENIED`. Message events require
`chat.read`, hooks/commands require `hooks`, actions require `ui`, and IPC requires
`ipc`. Checks occur again when queued events execute. Generation checks discard
events accepted for a previous plugin instance.

**Unsupported calls:** Telegram reads, sends, edits, media, reactions, profile
changes, `td_call`, `td_methods`, `td_describe`, HTTP/network APIs, timers, clipboard,
theme/font/wallpaper APIs, image rendering, custom UI slots, hiding UI and dialogs.
They return `UNSUPPORTED_API` and are absent from `get_app_info.methods`. Recognizing
their manifest permission names does not implement those capabilities. This host
does not bridge Telegram's MTProto objects to TDLib and does not claim full SDK or
TDLib API coverage. Installing a valid package does not imply its required host
methods are implemented.

The runtime accepts message events with the SDK's field names. The controller supplies
bounded message snapshots and an asynchronous `before_send` evaluation interface;
Telegram's send/edit operations do not consume hook results yet. Hooks run in
descending priority, then plugin id order. Valid hook objects are merged into the
current payload so context fields survive text-only patches. Top-level
`cancel:true` stops the chain. Invalid JSON/UTF-8 results are ignored and recorded
as errors. After **1500 ms**, the caller gets the original payload. A native call
already running continues; its late result is discarded, and subsequent queued
lifecycle operations wait for it to finish.

## Package and persistence limits

Packages contain a root `manifest.json` and `lib/<abi>/<entry>`. There is no root
library or system-library fallback and no imported `bundled:true` escape hatch.
Android ABI selection uses `Process.is64Bit()` and the corresponding supported ABI
list. ELF magic, class, endianness, ET_DYN and machine are checked before installation;
`dlopen(RTLD_NOW | RTLD_LOCAL)` checks the actual binary and dependencies at load time.

| Resource | Limit |
| --- | --- |
| Compressed input, including ZIP metadata | 32 MiB |
| Expanded total / individual file | 64 MiB / 16 MiB |
| ZIP entries / path depth / path characters | 256 / 12 / 240 |
| Expansion ratio for each entry | 200:1 |
| Manifest | 128 KiB; strict UTF-8 JSON, depth 24, no duplicate keys |
| Icons | Raster 512 KiB; SVG/XML 64 KiB, API 2.3+; no icon renderer is included |
| Settings | 50 fields; keys `[a-z0-9_]{1,40}`; text 4096 characters; finite bounded numbers; nonempty choices |
| Host storage | 1000 keys; 128-character keys; string values 64 KiB UTF-8; settings + storage 512 KiB total |
| JSON/JNI payload / JSON nodes | 1 MiB / 20000 |
| Installed plugins / queued work | 64 per account / 256 tasks |

The ZIP importer checks central and local headers, CRC, sizes, descriptors and
non-overlapping record boundaries. It rejects encrypted, ZIP64, multidisk and
unsupported-compression archives; Unix links and special files; duplicate or case
aliased paths; traversal, absolute paths, backslashes, controls and ambiguous path
components. Stored and deflated entries, including explicit directories and data
descriptors, are supported. Extraction takes place in a fresh private staging
directory and never creates links or restores archive file permissions. Limits are
enforced on both declared metadata and actual output. CRC and SHA-256 are computed
while writing.

A package is published under its archive SHA-256 with a separate file inventory.
The registry pointer and host store use fsynced temporary files and same-directory
POSIX rename. All installed files are read-only; inventory and file digests are
verified on startup and immediately before `dlopen`. Hashes detect corruption;
they are not a publisher signature or a malware verdict. Published generations
are retained for review and recovery; repeated updates consume additional disk
space. Per-package limits do not impose a disk quota on arbitrary native code or
its writable `data_dir`.

Native plugins execute inside the application process and have its privileges.
The host API permission checks and ZIP validation are not a native-code sandbox.
Plugins must start background work in `on_enable`, join it in `on_disable`, and
retain no host pointers after unload. The host serializes entrypoints with a
mutex, admits callbacks independently, drains admitted callbacks before closing
libraries and pins Java callback references through native operations. It cannot
safely interrupt a hung plugin, recover a native crash, or repair a plugin that
keeps executing after `on_disable`. Consequently `disable` and `close` may wait on
a misbehaving plugin. The ABI provides no unload callback for work started solely
in `on_load`.

## Portable tests

Run from the repository root:

```sh
python3 TMessagesProj/jni/yopgram_plugins/tests/run_smoke.py
```

Requires Python 3 and JDK 17+. Set `JAVA_HOME` when Java is not on PATH. With a C++17
compiler, it also builds an independently declared SDK fixture, tests layout and
the dynamic loader, builds the production JNI bridge, and exercises the real Java
manager under `-Xcheck:jni`. Set `YG_CXX` to a compiler command when needed. Without
a compiler, manifest/ZIP/hash/settings tests still run. Supplying `ANDROID_JAR`
also compiles the production Android adapter; otherwise portable-only compilation
stand-ins are used. All generated files use a temporary directory; optionally set
`YG_TEST_OUTPUT` to its parent.

On slower machines, `--work-dir /tmp/yougram-smoke --stage native`, followed by
`--stage java` and `--stage jni` with the same work directory, separates compilation
and execution into short commands. The work directory contains generated test
artifacts and should be fresh for each run.

Coverage includes accepted API minors, strict JSON and schema rejection, traversal,
links, case aliases, ZIP corruption and limits, deflated directories and descriptors,
SHA-256 tampering, atomic settings validation, storage quotas, native lifecycle,
missing entry/ABI rejection, Unicode and emoji byte transport, native-thread static
callbacks, unload during an active callback, grants and event filtering, commands,
actions, hook cancellation/invalid output/timeout, native exception cleanup, account
exclusion, saved state restoration and idempotent close. The portable smoke does not
validate Android UI rendering, device linker policies, release R8 output, or a full APK.
