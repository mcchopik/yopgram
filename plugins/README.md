# Yopgram plugins

Install `.plugin` Python files or `.elyx` / `.eaf` archives from **Yopgram → Plugins**.
Enable the plugin after installation; open its menu to change settings or remove it.
Archives can include Python modules, assets, translations and wheels.

New plugins can import `YopgramPlugin` from `yopgram`. Existing imports from
`base_plugin`, `hook_utils`, `client_utils`, `ui.settings` and `elyx` remain available.
The Yopgram facade uses the bundled exteraGram SDK and ART hook runtime, including
method hooks and replacements, generated Java subclasses, request/response hooks,
update and send hooks, menus, settings, intents, files and lifecycle cleanup.
Plugin code runs in the application process. Use `run_on_queue` for blocking work
and `run_on_ui_thread` for UI updates. Register cleanup for any resources you create.

[`examples/profile_id.plugin`](examples/profile_id.plugin) adds an action to the
profile menu using the same API as an exteraGram plugin. Plugin compatibility also
depends on the Telegram version and the host classes a plugin hooks; the build
checks that frequently used entry points survive APK optimization.

The compatible SDK is attributed in [`third_party/exteraGram`](../third_party/exteraGram/README.md).
