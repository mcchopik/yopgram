# Yopgram exteraGram compatibility runtime notices

Copyright (C) 2026 Yopgram contributors.

The new Java runtime, reflection adapter, Python engine, compatibility SDK, example, tests and
documentation in these three `plugins/extera` / `yopgram_extera` directories are licensed under
the **GNU General Public License, version 3 or any later version (GPL-3.0-or-later)**. They are
provided without any warranty, including merchantability or fitness for a particular purpose.
The license text is available at <https://www.gnu.org/licenses/gpl-3.0.html>. The repository's
existing root `LICENSE` contains GPL version 2; it is not the license notice for these new files.
These notices do not relicense other files in Yopgram or third-party dependencies.

This is an independently written, limited compatibility implementation for Yopgram. The
exteraGram API names and conventions were consulted, including `BasePlugin`, module metadata,
load/unload callbacks, `on_send_message_hook`, `HookStrategy`, `HookResult`, and settings APIs.
No upstream implementation source has been copied or vendored in this integration. It is not
exteraGram and is not endorsed by the exteraGram authors. No exteraGram logos are included.

Upstream attribution and references (consulted 2026-12-06):

- exteraGram and its contributors, “Copyright @exteraGram, 2022-2026”:
  <https://github.com/exteraSquad/exteraGram>.
- SDK source and its original notices:
  <https://github.com/exteraSquad/exteraGram/blob/main/plugins-pysdk/src/base_plugin.py>.
- GPLv3 or later and additional terms:
  <https://github.com/exteraSquad/exteraGram/blob/main/LICENSE> and
  <https://github.com/exteraSquad/exteraGram/blob/main/ADDITIONAL_TERMS.md>.
- Earlier SDK history: <https://github.com/exteraSquad/plugins-pysdk>.

If future work copies or adapts upstream implementation code, retain the original copyright,
license and additional-terms notices in each copied file; identify the source revision and
modifications; distribute the GPLv3+ license and applicable additional terms. Upstream's section
7 terms include source attribution, an exteraGram source link in the modified application's
name/version/legal UI, marking modified versions, and restrictions on using its name and logos.
That future UI integration is outside the scope of these isolated files.

Chaquopy is a separate dependency, Copyright (c) Chaquo Ltd, distributed under the MIT License:
<https://github.com/chaquo/chaquopy/blob/17.2.0/LICENSE.txt>. Its Gradle plugin and packaged Python
runtime have their own dependency notices. Preserve those when distributing an APK. Neither
Chaquopy nor CPython is vendored by these files.
