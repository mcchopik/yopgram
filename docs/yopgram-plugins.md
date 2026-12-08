# Yopgram Extera modules

The APK ships the original exteraGram Python `.plugin` SDK, native hooks, controller,
Python engine, settings models, lifecycle cleanup, metadata parser and dependency installer.
The pinned source revision is `b4d852f48f2734a0bee1a74a0939be621612262a`.
See [the upstream manifest and license](../third_party/exteraGram/README.md).
Yopgram's earlier portable compatibility runtime is excluded from APK assets.

Chaquopy 17.2.0 and Python 3.11 are applied to `TMessagesProj_App`; the original SDK sources
are packaged from `third_party/exteraGram/python`. Native Kotlin/Java sources are compiled
from `third_party/exteraGram/java`. Hook runtime artifacts are pinned in its local Maven
repository. `tools/adapt_extera.py` records the host adaptations: SDK delivery through APK
updates, Yopgram navigation and omission of the upstream catalog, remote SDK updater,
donation screens and optional native crash handler. The `.elyx` engine is not included.

`YopgramPluginsFragment` uses Telegram's normal settings navigation, grouped list and glass
header. It supports import, enable, disable, module settings and uninstall. A file picker
or tapping a downloaded `.plugin` opens a confirmation menu. External file manager intents
pass through `LaunchActivity`, including its passcode check. Imports start disabled; plugin
metadata is parsed without execution. The original engine validates IDs and app / SDK version
requirements and restores enabled modules on restart. Plugins execute with application rights.

The original request / response / update / send-message hooks are attached to Telegram's
corresponding entry points through `ExteraTelegramHooks`. Native ART method interception is
provided by the same embedded ExteraHook runtime as upstream. SDK file and intent handlers
retain their upstream APIs. Module installations and settings are shared across accounts,
as in Extera. Queue and UI completions preserve the current-account checks of the host.

The manager and Yopgram settings show attribution linking to
<https://github.com/exteraSquad/exteraGram>. Yopgram is a separate modified client.
Module announcements: <https://t.me/Yopgrammodules>.
Support and main channel: <https://t.me/yopgram>.

The Yougram native runtime remains available to existing internal consumers. Its copied
event snapshots and account-scoped storage are independent of Extera's native hook API.

Validation:

```
PYTHONPATH=third_party/exteraGram/python:third_party/exteraGram/tests \
  python3.11 -B -m unittest discover -s third_party/exteraGram/tests -p 'test_*.py'
ANDROID_JAR="$ANDROID_HOME/platforms/android-37.2/android.jar" \
  python3.11 -B -m unittest discover -s tools -p 'test_*.py'
bash ./gradlew :TMessagesProj_App:assembleAfatDebug
```

GitHub Actions configures Python 3.11, runs both suites, builds the ARM64 Beta APK, verifies
its package, signature and update metadata, then publishes the Beta release and feed.
On-device checks are needed for visual layout and arbitrary third-party plugin behavior.
