# exteraGram components in Yopgram

Based on [exteraGram](https://github.com/exteraSquad/exteraGram), revision
`b4d852f48f2734a0bee1a74a0939be621612262a` (13.2.2).
Copyright @exteraGram, 2022–2026. Distributed under GPL v3 or later with
[additional attribution terms](ADDITIONAL_TERMS.md); see [LICENSE](LICENSE).
Yopgram is a separate modified client and is not endorsed by the exteraGram authors.

`UPSTREAM.json` records the original path and SHA-256 of every imported file.
The Python `.plugin` SDK, native method hooks, controller, lifecycle, settings models,
metadata parser and dependency installer come from those sources. The SDK is packaged
with the APK, including the Elyx archive engine, assets, translations and dependencies.
Yopgram supplies its own manager and installation dialogs. The `yopgram` Python facade
exposes the same hook, lifecycle and settings APIs to new Yopgram plugins.

Host adaptations connect the engine to Yopgram's settings, installer and application
lifecycle. SDK updates ship through signed Yopgram APK updates. exteraGram's remote
SDK updater, catalog, donation screens and native crash handler are not integrated.
The development server sets its running state before starting the worker; its host tests
wait for the socket to accept connections, avoiding startup races on CI runners.

To import from the pinned checkout without overwriting host adaptations:

```
python3 tools/vendor_extera.py /path/to/exteraGram
```
