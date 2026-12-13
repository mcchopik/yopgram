# Full exteraGram integration

GitHub Actions builds the complete exteraGram client pinned as the `extera` submodule at `b4d852f48f2734a0bee1a74a0939be621612262a`.
The top-level Telegram/Yopgram source remains available for the existing independent components.

Before Gradle, `tools/prepare_extera.py` applies the tracked Yopgram components and `integration/` files to a disposable checkout.
`tools/verify_extera_integration.py` protects the Python SDK and blur implementations and restricts plugin-engine changes to the SDK startup guard.
Builds use the original full exteraGram flavor, historical Yopgram application ID `org.telegram.messenger.beta` and existing signing certificate.
The update version code follows the existing CI run sequence so the APK installs over previous versions.

The Yopgram settings entry contains its chat-list animation, snow, accounts, live transcription and updater.
Overlapping settings use exteraGram's implementation, with previous phone, time, number and switch preferences migrated once.
Live voice transcription reads the existing audio recorder stream for both legacy and V2 recording and uses a downloaded exteraGram Vosk model.
Telegram's transcript merger preserves previous phrases; newer Telegram camera fixes avoid simultaneous 60 fps camera streams and overly low auto-exposure frame rates.

`tools/prepare_ui.py` connects the iOS presentation to shared Android controls. The navigation spring uses a 300 ms response, damping ratios of 1 for taps and 0.85 for released swipes, 30% parallax and up to 10% dimming. Custom fragment transitions and system predictive back keep their own handling. The style switch preserves the underlying exteraGram settings.

When the iOS style is enabled, the chat list uses the Android `IosDialogCell` port and incoming text messages use `IosChatMessageCell`; media and outgoing messages retain Telegram's native message handling. The cells and their measured constants are adapted from the user's Ghymegram Android project.

The plugin startup patch maps the base Gradle version to the ARM64 APK's version code for the Python SDK's compatibility checks. Failed SDK startup is logged, plugin actions return a status instead of throwing during enable, and the controller stays unavailable until an engine reports ready.

The Android client implements touch highlights, the message menu, portrait styling, seasonal chat backgrounds, a local notification filter and long round videos. The previous plugin archive is excluded from the APK. `tools/prepare_recording.py` defers uploads for long recordings until the final file is ready. Both recorders use the existing MP4 remuxer, with a five-minute recording limit and a duration and size check for each part. Each part is a separate message.

The interface uses the exteraGram preferences screen and generated localization assets. Firebase-dependent services initialize independently when a default Firebase app is available. An unconfigured build uses the existing login fallback.

Update downloads are owned by a foreground Android service. Closing the sheet or settings screen only detaches the view.
The service keeps progress and the verified APK for reopening during the process lifetime, shows an ongoing notification, and does not open the installer from the background. The downloader uses up to eight concurrent ranges with bounded retries or a single stream if the server ignores Range.
Android force-stop still stops application services.

GitHub Actions runs the source checks, Java and Python tests, Android build and APK verification. APK verification includes the English and Russian localization assets.
