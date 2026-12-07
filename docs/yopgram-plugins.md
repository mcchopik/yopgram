# Yopgram Desktop plugin contract

The Android baseline contract is available in Git as
`git show main:docs/yopgram-plugins.md`. This document describes Windows behavior.

## Native Yougram

Build `plugins/examples/native` with CMake and the same architecture as Yopgram.
Place `hello.dll` and `hello.json` in `tdata/yopgram-plugins` under the client's
working directory. Open Yopgram Settings and reload plugins, then enable it.
The manifest filename must match its ID, and the library must be `<id>.dll`.
Supported manifest fields: `id`, `name`, `api_version: 2`, `library`, and
`capabilities: ["chat.read"]`. SDK: `core/yougram_plugin.h` (ABI 2.4).

The host calls `yougram_plugin_entry`, `on_load`, `on_enable`, `on_disable` and
`on_event` on the GUI thread. Callbacks must return promptly. Reload unloads
DLLs after disable callbacks; plugins must stop their own threads and callbacks
before returning from disable. No Qt/model pointer crosses the host ABI.
`log` and `notify` write diagnostics; `notify` is not an OS notification.
`call("get_app_info", ...)` returns JSON allocated by the host; release it with
`free_string`. Other RPCs return `UNSUPPORTED_API`. No outgoing hook is invoked.

## Portable Python

Install CPython 3.11+ separately; export `YOPGRAM_PLUGIN_PYTHON` to its absolute
executable path. Import `.plugin` or supported ZIP packages from Settings.
The example `plugins/examples/hello.plugin` demonstrates BasePlugin hooks and
storage. Reopen Settings to see newly imported rows. Enable/disable is persistent;
reload restarts the interpreter and enabled plugins. Runtime data lives under
`tdata/yopgram-python-plugins`. Java/Chaquopy imports, Android UI, JNI and
general Extera Android APIs are unavailable. Python plugins share one interpreter
process; a timeout stops that host and all its plugins until reload.

## Events and trust

Enable message events explicitly in Yopgram Settings. Native plugins also need
`chat.read`. Delivered event names: `message_received`, `message_sent`,
`message_edited`; Python incoming hooks use `message`. JSON snapshots contain
account index, account user ID, dialog/chat ID, message ID, timestamp, outgoing
flag and plain text. Queue bounds and text size limits can drop events. This is
an observational event stream and cannot mutate or intercept outgoing messages.
Account existence/identity and reload generation are checked at queued delivery.

Enabling any DLL or Python plugin gives it the ordinary user's filesystem and
network privileges. The separate Python process provides crash/timeout handling,
not a security sandbox. The message toggle is host-event consent, not an OS
permission boundary. Only enable code you trust.
