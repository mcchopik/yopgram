# exteraGram `.plugin` runtime

This directory contains a real Chaquopy-backed manager for Python **3.11**, an explicit app-owned
`ExteraRuntimeApi` interface, a Java host bridge, an example and the required shrinker rules.
`TMessagesProj/.../plugins/extera` contains `ExteraHost` and `ReflectiveExteraRuntime`; it has no
Chaquopy or app-module compile dependency. `TMessagesProj_App/src/main/python/yopgram_extera`
contains the engine and a small compatibility SDK. See [NOTICE.md](NOTICE.md) for licensing.

**APK integration is now wired in `TMessagesProj_App` only.** The root declares Chaquopy 17.2.0;
the regular app applies it with Python 3.11, minSdk 24, the existing four ABI filters, and the
supplied shrinker rules. `YopgramPluginController` connects through `ReflectiveExteraRuntime` on
a background serial worker after native loading and UserConfig. Initialization restores enabled
plugins. `YopgramPluginsActivity` supports SAF import, list, enable/disable and uninstall, with an
explicit warning that plugins execute in-app without a sandbox. Lifecycle and bounded selected-account
message snapshots are dispatched. Host `get_app_info` reports the implemented method list and
`tdlib:false`; all other host APIs, including `send_message`, explicitly report unsupported.
Automatic outgoing interception is not connected to Telegram's sender; a detached asynchronous
evaluation interface is available for later integration. Settings navigation has a public intent
factory; the settings activity itself is unchanged. Other APK modules do not acquire Chaquopy.

See [APK integration notes](../../../../../../../../../docs/yopgram-plugins.md) for the exact host
surface, limits, verification and the **pending CI Python 3.11 setup**. The workflow is outside
this integration's allowed edits, so the required setup step is documented there.

## Applied Gradle configuration

This repository's Groovy `buildscript` / `apply plugin` configuration now declares this in the
root `build.gradle`'s existing `buildscript.dependencies` block:

```groovy
classpath 'com.chaquo.python:gradle:17.2.0'
```

`buildscript.repositories` includes `mavenCentral()`.
`TMessagesProj_App/build.gradle` applies the plugin after `com.android.application`, using this
configuration shape (the actual build also accepts a Python executable property/environment override):

```groovy
apply plugin: 'com.chaquo.python'

chaquopy {
    defaultConfig {
        version = '3.11'
        buildPython('python3.11') // Or the absolute path to a host Python 3.11 executable.
        pyc {
            src = true // Fail the build if the configured host Python cannot compile source.
        }
    }
    sourceSets {
        getByName('main') {
            // src/main/python is the default; do not move the package to the library.
            exclude('yopgram_extera/tests/**')
        }
    }
}

android {
    defaultConfig {
        minSdk 24
    }
    buildTypes.configureEach {
        proguardFile 'src/main/java/org/telegram/messenger/plugins/extera/proguard-extera.pro'
        proguardFile 'proguard-plugins.pro'
    }
}
```

Chaquopy 17.2.0 supports AGP **7.3.x through 9.5.x**, including the repository's 9.5.2. It
requires **minSdk 24**, which is now set in the app module. Python 3.11 supports all four existing
flavor ABI filters: `armeabi-v7a`, `arm64-v8a`, `x86`,
`x86_64`; keep explicit `ndk.abiFilters` in every enabled variant (the current app flavors already
have them). No CMake, Xposed library, native hook engine, static proxy, generated Java class,
`extractPackages`, or pip package is needed. The SDK uses only the Python standard library.

The plugin automatically adds **`com.chaquo.python.runtime:chaquopy_java:17.2.0@jar`** as an API
dependency, plus the selected interpreter, bootstrap and ABI artifacts. Do not substitute a
manually declared Java jar for applying the plugin: it would omit the interpreter/assets. The
existing `implementation project(':TMessagesProj')` supplies `ExteraHost`. No additional manual
`implementation`, `compileOnly`, JitPack repository or Python SDK archive is required.

For a future migration to Gradle's plugins DSL, the equivalent root declaration is
`id 'com.chaquo.python' version '17.2.0' apply false`; apply `id 'com.chaquo.python'` in the app and
make `mavenCentral()` available in `settings.gradle`'s `pluginManagement.repositories`. Use one
declaration style. Apply Chaquopy in **one module per APK**.

Authoritative configuration: <https://chaquo.com/chaquopy/doc/17.2/android.html>.

## Calling from the library

Retain the reflection and bridge classes using the supplied ProGuard file, including in release
builds. With a ready application context and an `ExteraHost` instance:

```java
ReflectiveExteraRuntime runtime = ReflectiveExteraRuntime.connect(context, host);
// These return immediately. Observe completion on a background executor.
Future<String> ready = runtime.initialize();
Future<String> installed = runtime.install(importFile, "prefix_example", false);
Future<String> enabled = runtime.enable("prefix_example");
Future<String> settings = runtime.setSetting("prefix_example", "prefix", "\"[Hi] \"");
Future<String> outgoing = runtime.dispatch("send_message", account,
        "{\"dialog_id\":123,\"text\":\"Hello\"}");
```

The factory resolved by reflection is exactly
`org.telegram.messenger.plugins.extera.ExteraPluginManager.create(android.content.Context, ExteraHost)`.
It returns the app package's public `ExteraRuntimeApi` interface. The adapter resolves that
interface by name and invokes its methods reflectively; no library-to-app import is needed.
Repeated `create` calls reuse the manager and require the same host object. A new manager can be
created after the previous executor has terminated. Missing app classes raise
`ClassNotFoundException`, allowing a future caller to detect an APK without this optional module.

Call `initialize()` first. Await and check successful installation before enabling; submitting
dependent operations immediately only orders them, and does not skip later work after a failure.
Initialization restores plugins that were enabled at the last successful save; repeated calls
are idempotent. Imports install disabled. `expectedId` may be null to discover the source's ID;
provide it when installing a selected/catalogued plugin to prevent an ID substitution.

Every Future yields JSON `{"ok":true,"result":...}` or `{"ok":false,"error":"traceback"}`.
Bootstrap, Java bridge linkage, executor rejection and closed-manager errors can instead complete
the Future exceptionally. Handle both forms. `listPlugins()` returns metadata, enabled state,
SHA-256 and the latest in-process error. `disable`, `reload`, `uninstall` and `shutdown` are also
available on the adapter and app interface. Reload requires an enabled plugin. Disable before an
explicit `install(..., true)` source update. Uninstall deletes source and settings/storage.

For `send_message`, wait asynchronously for the result **before** invoking the existing send
operation. If `result.cancelled` is true, finish locally; otherwise use `result.payload` for the
send. For an incoming message, forward a JSON snapshot via `dispatch("message", account, json)`;
any cancellation/replacement affects only the host operation that explicitly consumes the result.
Use the same mechanism for `app_start`, `app_pause`, `app_resume`, `app_stop` and custom events.
There is no automatic interception of Telegram calls or notification registration yet.

`ExteraHost.call(pluginId, method, payloadJson)` is the application API extension point. Implement
an explicit method allowlist, validate its schema, and return a JSON value (use `"null"` for no
value). The SDK's `host.send_message` requests method `send_message` with `account`, `dialog_id`
and `text`; the host must implement that method to send anything. It is not a built-in Telegram
sender. If an API is unavailable, throw an exception. Marshal UI/Telegram work to the thread its
own API requires; return an acknowledgement or request ID for asynchronous work and dispatch a
later result event. Host callbacks run on the plugin worker; they must never wait on a Future
from this runtime or synchronously reenter it. Logs and errors are delivered through `log` and
`onError`, with Android Log fallback if those callbacks fail.

## Supported source and SDK subset

A `.plugin` is UTF-8 Python source, optionally with a BOM. Define exactly one top-level class
directly extending `BasePlugin` or `base_plugin`. Both names are exported by
`from base_plugin import ...` and `from yopgram_extera.base_plugin import ...`. Import aliases for
these base names are supported. A subclass uses a no-argument constructor; the base `__new__`
binds its host APIs even if an overridden `__init__` does not call `super()`.

Required literal metadata is module-level `__id__`, `__name__`, `__version__`, `__description__`,
or class-level `id`, `name`, `version`, `description`; `author`/`__author__` is optional. If both
forms are present they must agree. IDs start with an ASCII letter and may contain ASCII letters,
digits, `.`, `_` or `-`, up to 64 characters. Name/version must be nonempty;
limits are 128/64 characters, description 4096, author 256. Duplicate/computed declarations are
rejected. Metadata is checked without executing source, checked again after module execution and
construction, and compared to the install record and source SHA-256 on enable/reload. This checks
consistency, not publisher authenticity. `__min_version__`, icons and other upstream metadata do
not implement version/dependency resolution in this subset.

Callbacks and host APIs:

- `on_plugin_load()` and `on_plugin_unload()` run on enable/disable/reload/shutdown. Failed loads
  also attempt unload, then remove the module, instance and all owned hooks.
- Overridden `on_send_message(account, params)` (or upstream spelling `on_send_message_hook`) and
  `on_message(account, message)` register automatically. Their arguments are Python dictionaries,
  not Telegram Java/TL objects. If both outgoing callbacks are overridden, the hook spelling wins.
- `add_hook(name, callback=None, priority=0, replace=False)` returns a handle with idempotent
  `cancel()`/`unhook()`. The callback takes `(account, payload)`. Without a callback, message names
  use their named callbacks and custom names call `on_event(name, account, payload)`. The last two
  arguments are keyword-only. `replace=True` removes this instance's hooks for that event.
  `remove_hook(name_or_handle)` also unregisters; handles cannot remove another instance's hooks.
  `add_on_send_message_hook(priority=0)` replaces this instance's outgoing hooks, avoiding a
  duplicate automatic registration. Upstream substring/request/update hook registration differs.
- Higher priorities run first, with registration order for ties. `None` / `HookResult()` preserve
  the payload. `HookResult.cancel()` / `HookResult(HookStrategy.CANCEL)` stop with cancellation.
  `HookResult.replace(dict)` / `HookResult(HookStrategy.MODIFY, params=dict)` pass a replacement
  to later hooks. `replace(dict, final=True)` / `MODIFY_FINAL` replace and stop. In-place changes
  require an explicit replacement result. Each callback receives a copy; errors discard its
  changes and later hooks continue. Unregistered handles are skipped immediately; new hooks start
  with the next dispatch. Disable/unload always clears owned registrations.
- `self.log(message, level='info')`, `self.host.log(...)`, `self.host.call(method, payload)`,
  `self.host.send_message(...)`, `self.host.get_storage/set_storage(key, value)`, and
  `self.get_setting/set_setting(key, value)` (also on `self.host`) are available. Settings and
  storage are separate, private JSON namespaces per ID. Changing a setting dispatches
  `setting_changed` with account `-1` and `{"key":...,"value":...}` to that plugin's registered
  callbacks only. A UI can use Java `setSetting`; settings widgets are not implemented.

Try [examples/prefix.plugin](examples/prefix.plugin) as a supported source example.

## Bounds, persistence and execution model

The single executor has 128 pending slots and rejects excess work with an exceptional Future.
Python startup, source reads, all callbacks and host API calls happen on that executor. Cancelling
a non-shutdown Future before execution skips its queued operation; cancellation after it starts does
not terminate Python. Shutdown drains queued work, unloads plugins, preserves desired enabled
flags, and rejects new work. If the queue is full, shutdown is rejected and can be retried after
it drains. Shutdown does not stop Chaquopy's process-global interpreter.

Limits enforced by the engine: 64 installed plugins; 1 MiB source; 2 MiB ZIP input; exactly one
root `.plugin` ZIP entry; no directories, symlinks, encrypted entries, other archive contents,
or decompression ratios above 200:1. ZIPs use stored/deflate entries, are read into bounded buffers
and never extracted. Plain source/archives must be regular files, not symlinks or FIFOs. No
`.elyx`, `.pyc`, APK or dependency package can be installed through this importer.

Per-plugin data is at most 64 KiB of UTF-8 JSON across both namespaces, with 256 keys per namespace
and key lengths of 1..128 characters. Events and host API JSON are at most 64 KiB, command JSON
128 KiB, response JSON 2 MiB, and state JSON 512 KiB. JSON must be finite, with unique object keys.
There are at most 128 hooks per plugin and eight nested dispatches. Error callbacks and latest
error fields retain at most 16384 characters; dispatch responses include up to 32 errors and a
total error count. Logging is bounded to 8192 characters per call. These bounds do not limit the
memory, CPU, number of direct Java accesses or app privileges of arbitrary executed source.

Private sources, state and JSON data live under `context.getFilesDir()/yopgram_extera/`.
Writes use a flushed temporary file and atomic replacement. Ordinary failed source/state updates
roll back the source; power loss between those two independent file replacements can leave a hash
mismatch, which refuses enable until explicitly reinstalled. Corrupt state/data is reported,
never silently reset. At startup, desired enabled flags are cleared on disk before executing
plugin code and restored only after successful load. This prevents repeated crash-on-load loops;
process death during startup can leave pending plugins disabled for explicit re-enable.

Plugins are trusted application code. Python exceptions, including `SystemExit`, are captured
and reported. Native crashes, process exits, infinite loops and arbitrary side effects cannot be
contained or forcibly interrupted by this in-process executor. Disabling cannot finish while a
plugin is stuck executing; the app process must be restarted in that case.

## Explicit compatibility limits

**Arbitrary exteraGram `PyMethodHook`/Xposed hooks, Elyx bundles, dynamic generated Java classes,
and the complete upstream 32-module SDK are unsupported.** `hook_method` raises
`NotImplementedError`; other absent APIs fail normally. There are no fake success stubs. Native
hook filters, request/TL update interception, runtime dependency installation, SDK OTA updates,
UI/settings widgets, file/intent hooks, menus and upstream account-client helpers are also absent.
Chaquopy's ordinary Java interop remains available to trusted Python, but does not add those
exteraGram features. Existing plugins importing unsupported modules require a port.

## Verification

Run the portable engine tests with a real Python 3.11 interpreter:

```bash
PYTHONPATH=TMessagesProj_App/src/main/python python3.11 -B -m unittest discover \
  -s TMessagesProj_App/src/main/python/yopgram_extera/tests -v
```

The tests exercise installation without execution, metadata/hash tampering, load/unload failures,
state restoration, source update rollback, archive attacks and quotas, hooks and exception
isolation, private settings/storage, the bridge protocol, and thread affinity.

An optional Java compile check downloads the real, checksum-verified Chaquopy Java API and
compiles the library separately before the app sources; provide an installed Android SDK jar:

```bash
python3 -B TMessagesProj_App/src/main/python/yopgram_extera/tests/verify_java.py \
  --android-jar /path/to/android-sdk/platforms/android-36/android.jar --javac /path/to/jdk17/bin/javac
```

These checks do not validate Gradle packaging, Android interpreter startup, ABI loading, release
shrinking or message-pipeline behavior on a device. After applying the configuration and host
integration, build `:TMessagesProj_App:assembleAfatDebug` and smoke-test the example, dispatch
results, import failure, enable/reload/disable, restart restoration, and a minified build on Android.
