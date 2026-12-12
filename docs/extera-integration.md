# Full exteraGram integration

GitHub Actions builds the complete exteraGram client pinned as the `extera` submodule at `b4d852f48f2734a0bee1a74a0939be621612262a`.
The top-level Telegram/Yopgram source remains available for the existing independent components.

Before Gradle, `tools/prepare_extera.py` applies the tracked Yopgram components and `integration/` files to a disposable checkout.
`tools/verify_extera_integration.py` rejects changes to the original plugin engine, Python SDK and blur implementations.
Builds use the original full exteraGram flavor, historical Yopgram application ID `org.telegram.messenger.beta` and existing signing certificate.
The update version code follows the existing CI run sequence so the APK installs over previous versions.

The Yopgram settings entry contains its chat-list animation, snow, accounts, live transcription and updater.
Overlapping settings use exteraGram's implementation, with previous phone, time, number and switch preferences migrated once.
Live voice transcription reads the existing audio recorder stream for both legacy and V2 recording and uses a downloaded exteraGram Vosk model.
Telegram's transcript merger preserves previous phrases; newer Telegram camera fixes avoid simultaneous 60 fps camera streams and overly low auto-exposure frame rates.

The six requested optional functions retain their original files and metadata. Their authors are listed beside the individual functions.
They use the original exteraGram installation/settings APIs.

Update downloads are owned by a foreground Android service. Closing the sheet or settings screen only detaches the view.
The service keeps progress and the verified APK for reopening, shows an ongoing notification, and does not open the installer from the background.
Android force-stop still stops application services.

Android compilation runs only in GitHub Actions. Local verification can run Python tests and `tools/verify_extera_integration.py` after preparation.
