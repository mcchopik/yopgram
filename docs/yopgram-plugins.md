# APK plugin integration

The regular `TMessagesProj_App` APK now packages the existing Yougram native runtime and Extera
Python runtime. Chaquopy **17.2.0** is applied in exactly that module with Python **3.11** and
app minSdk **24**. Both existing flavors retain `armeabi-v7a`, `arm64-v8a`, `x86`, `x86_64`.
The native sources are attached to `tmessages.49` by including
`jni/yopgram_plugins/yougram_plugins.cmake`. Other APK modules do not apply Chaquopy.
The application ID, signing configuration and updater are unchanged.

## Startup and ownership

`ApplicationLoader.postInitApplication()` calls `YopgramPluginController.onApplicationReady()`
after native loading and the complete UserConfig initialization loop. The controller verifies
both conditions, identifies the main process (including Android 24–27), and registers account,
message and application activity observers. It does not create plugin managers in secondary or
isolated processes. All runtime startup, disk work, Future waits and callbacks use background
workers. Controller completions are posted to the main thread.

The controller owns one bounded serial executor with 128 pending slots. Yougram keeps its own
bounded runtime worker. Selecting another account, logging out or changing the user identity in
an account slot invalidates pending controller commands immediately. The serial worker closes
the previous manager before constructing and restoring its replacement. Failed close or restore
cleanup retains ownership of the old manager and prevents a second manager from opening.
Yougram retains each account's enabled flags and explicit grants; Extera initialization restores
its saved enabled flags through the reflection adapter. Extera installations are process-global
and shared across accounts; their events carry the selected account explicitly.

Native/plugin code cannot be forcibly interrupted safely. A hung plugin can stall its worker,
account handoff or uninstall; the management activity stays responsive, and restarting the app
may be necessary. A native crash still terminates the application. Host capability grants do
not sandbox arbitrary native or Python code.

## Management screen and settings entry points

`org.telegram.ui.YopgramPluginsActivity` is a non-exported Android activity declared in the regular
app manifest. It imports Extera `.plugin` documents using `ACTION_OPEN_DOCUMENT` or a direct file-open
intent from a file manager, lists
both runtimes, enables/disables plugins, and uninstalls them. File/provider operations and runtime
execution occur on workers. Imports start disabled. Python imports reject replacing an existing
ID; Yougram's importer replaces an existing ID and resets enablement/grants, as its runtime API
specifies. The enable dialog shows an explicit in-app/no-sandbox warning and opt-in checkboxes
for every declared Yougram capability. Unimplemented capabilities are labeled unsupported.

The separate settings integration can navigate with:

```java
context.startActivity(YopgramPluginController.createActivityIntent(context));
```

`YopgramPluginController.commands()` returns the initialized process controller, or null before
startup is ready. Its public asynchronous `list`, `importPlugin`, `setEnabled`, `uninstall` and
`commands(account, callback)` methods are also available to a future settings UI. Every command
names its expected account. Errors, queue rejection and stale account selections are returned
through the callback on the main thread. `YopgramSettingsActivity` has not been edited.

Yougram uninstall is integration-owned because the runtime has no uninstall method. It disables
the selected plugin, closes the manager, reacquires that account's filesystem lock, removes the
registry pointer first, then removes packages, private settings/storage and writable data. It
never traverses symlinks and caps cleanup at 10,000 nodes / 64 levels. The controller recreates
the selected account's manager and restores the remaining enabled plugins. Cleanup errors are
reported; a partial cleanup can leave unreferenced private files, but cannot restore the removed
plugin. Other plugins and accounts are retained.

## Events and API limits

Existing NotificationCenter notifications provide copied snapshots for:

| Telegram notification | Yougram event | Extera event |
| --- | --- | --- |
| `didReceiveNewMessages` for incoming messages | `message_received` | `message` |
| `messageReceivedByServer` with a server message object | `message_sent` | `message_sent` |
| `replaceMessagesObjects` with a nonzero edit date | `message_edited` | `message_edited` |

Snapshots include `account`, `chat_id`, `dialog_id`, `message_id`, `date`, `edit_date`, `outgoing`
and `text`. They contain no live Telegram objects. Secret chats, scheduled-message notifications,
messages without a server ID, and snapshots exceeding 8,192 text characters are skipped. Each
notification contributes at most 32 messages. Serialized event/host JSON is limited to 64 KiB
UTF-8. Stale account events and excess work are dropped; Yougram independently checks `chat.read`
grants again when events run. Event results do not alter Telegram messages. Deletion notifications
are not forwarded because some lack the dialog identity needed for an unambiguous snapshot.

Application activity callbacks dispatch Extera `app_resume`, `app_pause` and `app_stop` transitions;
`app_start` follows successful runtime initialization. They aggregate activities rather than
depending on LaunchActivity alone. Extera provides no automatic registration for lifecycle names:
plugins must register their event hooks. Yougram receives lifecycle through its own native
load/enable/disable/close operations; its API does not define application lifecycle broadcasts.

Extera host calls implement only `get_app_info`, which reports the selected account, the actual
method allowlist and `tdlib:false`. Any other method throws `UNSUPPORTED_API`, including SDK
`host.send_message`. Yougram retains its runtime's documented implemented host methods and
explicit `UNSUPPORTED_API` responses for Telegram/TDLib/network/etc. There is no fake TDLib shim.
Command/action registries can be queried, but chat slash-command consumption and action menus
await their own UI integration. Upstream compatibility remains the subset documented in each
runtime README.

## Outgoing interface, deliberately not attached to Telegram sends

`evaluateOutgoingText(account, dialogId, originalText, callback)` evaluates Yougram `before_send`
then Extera `send_message` asynchronously, consuming only a text proposal and cancellation. The
result keeps the original account, dialog and text separately; identity changes supplied by
plugins are ignored. Evaluation failures return the original text, and Extera evaluation has a
1,500 ms wait limit; late results cannot invoke a send continuation. The Yougram runtime already
has its own 1,500 ms hook deadline. Ordinary snapshots are limited to 8,192 characters / 64 KiB.
The method performs no Telegram send and is not called from `SendMessagesHelper`.

A future sender integration must capture the complete original send state and message identity,
evaluate before allocating or mutating local messages, then resume exactly once on Telegram's
required thread. It must preserve replies, entity offsets, previews, scheduling, paid/secret
message behavior, retries and all account-specific options. Applying a text replacement to an
already-created message can invalidate entities or resend under the wrong identity. Until those
paths have an asynchronous continuation contract, automatic interception is unsupported.

## Build and CI setup

The app build resolves its Python executable from `-PyopgramBuildPython=/path/to/python3.11`,
then `YOPGRAM_BUILD_PYTHON`, then `python3.11` on PATH. There is no fallback to a different Python
minor version; source bytecode compilation is required so a missing/mismatched build interpreter
fails the build. Interpreter/bootstrap assets come from applying Chaquopy; no standalone runtime
jar or pip dependency is substituted. Python tests are excluded from APK Python sources.
Every app build type includes the Extera reflection/Python bridge keep rules plus explicit
controller, activity and Yougram JNI preservation rules in `TMessagesProj_App/proguard-plugins.pro`.

**CI prerequisite still needs a workflow-owner change.** The existing workflow installs Java and
Android tools but does not select Python 3.11. Workflow edits were explicitly excluded from this
integration. Add this before tests/Gradle (the setup action places Python 3.11 on PATH):

```yaml
- name: Set up plugin build Python
  uses: actions/setup-python@v5
  with:
    python-version: '3.11'
```

With Python 3.11, JDK 17+ for portable tests (JDK 21 for this project's Android build), and the
project's Android SDK 36 / build tools 36.0.0 / NDK 27.2.12479018 / CMake 3.22.1 installed:

```sh
PYTHONPATH=TMessagesProj_App/src/main/python python3.11 -B -m unittest discover \
  -s TMessagesProj_App/src/main/python/yopgram_extera/tests -v
ANDROID_JAR="$ANDROID_HOME/platforms/android-36/android.jar" \
  python3.11 -B -m unittest discover -s tools -p 'test_*.py' -v
ANDROID_JAR="$ANDROID_HOME/platforms/android-36/android.jar" \
  python3.11 -B TMessagesProj/jni/yopgram_plugins/tests/run_smoke.py
python3.11 -B TMessagesProj_App/src/main/python/yopgram_extera/tests/verify_java.py \
  --android-jar "$ANDROID_HOME/platforms/android-36/android.jar"
bash ./gradlew :TMessagesProj_App:assembleAfatDebug
```

Portable checks cover account handoff, restoration/close failures, identity reuse, exclusive
uninstall locks, read-only library cleanup and symlink boundaries, plus the existing Python
engine and Yougram native/JNI smoke suites. The optional `ANDROID_JAR` integration check compiles
the production controller/activity/runtime adapters against Android, with surrounding Telegram
types stubbed; it does not verify APK packaging or device execution. Device validation should
cover SAF import, enable/disable/uninstall, account switches, restart restoration and a minified
build on both 32-bit and 64-bit Android. APK assembly is blocked in the integration environment
by the missing required Android toolchain, including SDK 36, NDK and CMake; no device or R8
packaging result is claimed.

Integration verification: the 23 Extera Python unit tests and 18 repository unit tests passed.
The latter include the new lifecycle/filesystem behavior checks and the production Android
controller/activity compile check (using the available Android API 37 jar, not a full app compile).
The reflection adapter and app runtime also compiled against the actual checksum-verified
Chaquopy 17.2.0 Java API. Yougram's native ABI/dlopen smoke passed, followed by 76 portable Java
assertions and 56 JNI assertions under `-Xcheck:jni`. Its stages were run sequentially in a fresh
temporary directory. The unrelated standalone `TMessagesProj/emoji/test_java_loader.py` was
attempted but could not start because NumPy is unavailable; that script also references
`emoji/EmojiPack.java` and `emoji/tests/src`, which are absent from this checkout. It has no
passing result here.

## Integration file inventory

| File | Change |
| --- | --- |
| `build.gradle` | Declare Chaquopy 17.2.0 on the buildscript classpath |
| `TMessagesProj_App/build.gradle` | Apply Chaquopy, Python 3.11 executable selection/required bytecode, test-source exclusion, minSdk 24, native platform argument, shrinker rules |
| `TMessagesProj/jni/CMakeLists.txt` | Attach the existing Yougram CMake fragment to tmessages |
| `TMessagesProj/src/main/java/org/telegram/messenger/ApplicationLoader.java` | One startup call after native/UserConfig readiness |
| `TMessagesProj/src/main/java/org/telegram/messenger/plugins/YopgramPluginController.java` | New process/account controller, commands, reflection host, message/lifecycle routing, detached outgoing interface |
| `TMessagesProj/src/main/java/org/telegram/messenger/plugins/PluginAccountSession.java` | New serial manager ownership and account/identity handoff |
| `TMessagesProj/src/main/java/org/telegram/messenger/plugins/PluginPrivateFiles.java` | New locked native-plugin uninstall cleanup |
| `TMessagesProj_App/src/main/java/org/telegram/ui/YopgramPluginsActivity.java` | New SAF management activity and capability/warning dialogs |
| `TMessagesProj_App/src/main/AndroidManifest.xml` | Declare the non-exported management activity |
| `TMessagesProj_App/proguard-plugins.pro` | Preserve integration/JNI entry points |
| `TMessagesProj/jni/yopgram_plugins/README.md` | Update native runtime integration status |
| `TMessagesProj_App/src/main/java/org/telegram/messenger/plugins/extera/README.md` | Update Python runtime integration status/build configuration |
| `tools/test_yopgram_plugins.py` | New behavioral/Android compilation test runner |
| `tools/java/YopgramPluginIntegrationTest.java` | New account lifecycle and real filesystem tests |
| `docs/yopgram-plugins.md` | Integration contract, build/CI instructions, verification and file inventory |
