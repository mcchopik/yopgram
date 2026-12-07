# AMOLED, blur presets and updater

AMOLED is available in the existing built-in theme picker under Chat Settings → Browse Themes. It inherits Telegram's bundled `night.attheme` text, link and control colors, with black surfaces from `yopgram_amoled.attheme`.

Android Battery Saver temporarily applies a separate AMOLED theme instance. The active theme is remembered before the override; the saved day/night choices, accents and wallpaper overrides continue to belong to the user's themes. Turning Saver off restores that theme. A theme explicitly selected while Saver is active becomes the restore target. Repeated Saver broadcasts do not replace the remembered target. A process restart loads the saved selection before checking Saver again. Theme previews defer the override until preview exit. The ambient-light listener and pending automatic night callbacks are suspended during the override.

## Blur controls

Chat Settings has a Blur row with five persisted presets. The existing developer blur sheet remains available separately.

| Preset | Radius relative to current rendering | Liquid glass |
| --- | --- | --- |
| None | No chat, menu-background or glass capture blur | Disabled |
| Basic | 0.5× | Disabled |
| Current | 1× | Existing setting |
| Max | 1.5× | Disabled; uses frosted blur |
| Full | 2× | Existing setting |

Presets respect the existing Lite Mode blur and liquid-glass permissions. They do not alter the device performance class, animation budgets or Lite Mode preferences. On Android 12 and newer, the sheet also offers **Blurred**, using the existing `BackgroundBlurred` string, to blur the chat wallpaper background. That preference is retained when None temporarily disables it. Older Android versions retain the software chat/menu blur path; the wallpaper RenderEffect control is only shown where supported.

The bitmap blur pool rejects mismatched sizes and retains at most two reusable buffers. Completed jobs release their bitmap reference, stale jobs cannot publish across detach/reattach or preset changes, and detached layouts release display lists and invalidation callbacks. Render-node caching now handles an explicit invalidation when the valid content hash is zero and retries a failed recording. These are local rendering changes; device performance and battery-life measurements still require an Android device.

## Update UI and download safety

Checking for updates still uses the existing Yopgram `update.json` source at `https://github.com/mcchopik/yopgram/releases/latest/download/update.json`. A successful check publishes Telegram's existing `appUpdateAvailable` event. The existing main-tabs `UpdateLayoutWrapper` shows a Yopgram update banner in builds that do not supply their own update layout. Tap the banner to open a sheet built from Telegram's `BottomSheet`, `RadialProgress2` and `ButtonWithCounterView` components. It shows the installed version, available version and size, progress, error/retry, cancellation, and installation. It reuses existing update and installation-permission strings. After granting installation permission, tap Install Update again.

The existing Yopgram settings check/download methods remain compatible with the backend. The settings owner can also call `YopgramUpdateSheet.show(fragment, update)` directly if desired.

APKs of at least 4 MiB use a one-byte range probe followed by four disjoint parallel requests. A server that responds with HTTP 200 to the probe uses a bounded single-stream download instead. Malformed partial responses fail closed. Every request, including every redirect hop, requires HTTPS, rejects URL credentials, retains the six-hop redirect limit and 15-second connect/read timeouts, and requests identity encoding. Partial responses must match the exact requested Content-Range and total size. A strong ETag, when supplied, is carried through If-Range and checked on each worker response.

Every stream has an exact byte limit and must reach EOF at its declared end. The file can never grow beyond the manifest size or the existing 256 MiB cap. All workers stop before hashing, returning, or deleting output. The final complete file must have the exact size and SHA-256. The existing PackageManager validation still requires the installed package name, the exact newer version, a non-test-only APK, and the same complete signer set. Progress reaches 100 only after those checks. Failed/cancelled transfers delete partial output; thread interruption remains the cancellation contract. Blocking socket operations retain the existing 15-second timeout bound.

## Theme asset provenance

The supplied Drive URL was retrieved successfully:

`https://drive.google.com/file/d/1lwCNOCO7ES_8ZuJsRfwtDi_Zf26KcORL/view?usp=drivesdk`

Its downloadable file is `SuperAMOLED.attheme`, a text color palette. Neither the file nor the public viewer established authorship or a redistribution license. It has therefore not been bundled or represented as licensed. The implementation instead inherits the repository's existing Telegram Night palette and supplies its own small black-surface override. Importing the supplied file requires a suitable source/license statement from its owner.

## Required localization additions

No translation XML or LocaleController changes were made. None uses `R.string.None`, and the remaining general controls reuse existing IDs. Four dedicated preset labels have no semantically equivalent generic IDs. They resolve through `LocaleController.getServerString` with these English fallbacks until the localization owner provides resources:

| Proposed key | English text | Context |
| --- | --- | --- |
| YopgramBlurBasic | Basic | Reduced blur strength |
| YopgramBlurCurrent | Current | Existing blur rendering, the default |
| YopgramBlurMax | Max | Strong frosted blur |
| YopgramBlurFull | Full | Strong blur with permitted liquid glass |

## Validation

Run the non-Android checks with a JDK 17+ on PATH:

```sh
python3 -B -m unittest discover -s tools -p 'test_*.py'
git diff --check
```

The Java behavior harnesses cover repeated Saver transitions and restore targets, blur preference compatibility, render cache reuse/invalidation/resize/failure recovery, concurrent range transfers, single-stream fallback, redirects, malformed/short/oversized responses, the size cap, corrupt hashes, changed ETags, worker failure, and cancellation cleanup. PackageManager fixtures exercise the real updater's package/version/test-only/signer validation on both legacy and modern signer APIs. A JDK compiler parse pass checks the changed Android sources without resolving the Android dependency graph. These checks do not constitute an Android APK build or device UI test.

Device validation should exercise Saver on/off while foregrounded and backgrounded, startup with Saver already on, theme selection and preview exit during Saver, each blur preset on a software-rendering device and Android 12+, rotation/reattach during blur work, update cancellation/retry, and the Android install-permission flow.
