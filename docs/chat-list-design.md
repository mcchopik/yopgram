# yopgram chat list

The chat list adapts the visual design of [Yougram](https://github.com/julfy-0/Yougram),
specifically `ChatListScreen.kt` and `core/ui/ScrollAppear.kt` at commit
`636782ab13d0e9522a3d4d186cac91fb6d161d8d`, to Telegram's existing
Canvas-based, recycled `DialogCell`. No Compose or TDLib runtime is added.

- 12 dp side margins, 2 dp gaps, 28 dp outer and 8 dp inner corners.
- Theme-derived tonal surfaces, stronger for pinned and selected chats.
- Pressed and selected rows morph towards a pill; dates get pill backgrounds.
- Scroll entrance uses the reference's 0.82 starting scale, 72 dp shift,
  spring stiffness 300 and damping ratio 0.62. Opacity layers and motion blur
  are omitted to avoid offscreen rendering on scrolling rows.
- Scroll appearance is shared by `RecyclerListView` lists throughout the interface.
  Chat message/action cells retain their separate compositor. Motion respects the
  yopgram toggle, Telegram's animation setting, power saving and system animations.
- Paths, paints and spring holders are reused. Animations stop on detach.
- Telegram continues to own messages, drafts, badges, avatars, swipe actions,
  accessibility, selection, folder paging and chat opening.

This is a visual adaptation, not a direct port of Yougram's Compose screen.
Actual frame pacing still needs measurement on physical low-end devices.

## Build

The `Android APK` GitHub Actions workflow builds a debug APK for 64-bit ARM devices
on pushes to `main` or manual dispatch. `android.injected.testOnly=false` allows
ordinary installation. CI verifies the APK signature and decoded manifest before
uploading the artifact and publishing a GitHub release with `yopgram.apk` and
`update.json`. APKs retain the existing package (`org.telegram.messenger.beta`)
and signing configuration so they can update earlier yopgram installations.

CI uses base version code `7407 + GITHUB_RUN_NUMBER`; the existing flavor digit
produces APK code `(7407 + GITHUB_RUN_NUMBER) * 10 + 9`. Version names include the
workflow run number. Keep this workflow and its version-code sequence when
publishing future builds; changing the package or signing key breaks in-place
updates. Local builds intended to replace CI builds need a higher version code.

## Settings and updates

Settings → yopgram contains the animation toggle, maximum visual effects, the
device name sent to Telegram, and app updates. Maximum effects override only
visual quality gates, retaining Android API checks and real media/memory budgets.
Changing the device name or visual mode requires restarting the app.

Check for updates reads `releases/latest/download/update.json` from this public
repository. A newer compatible version enables Download and install update.
Downloads show progress and stop when the settings fragment is destroyed. Before
opening Android's installer, yopgram verifies the downloaded size, SHA-256,
package, newer version code, non-test-only flag and matching signing certificate.
Android still asks the user to allow installations from yopgram and confirm the
update. Existing Telegram update actions also use this yopgram update screen.
The first build containing the updater must be installed manually over the old
APK; later builds can be downloaded through the app.

Set repository Actions secrets `TG_API_ID` and `TG_API_HASH`. CI validates and
injects them into its working copy of `BuildVars.java` before compilation.
The hash is never printed or committed. Official-app-only passkey and Firebase
phone-number verification integrations are disabled for the custom API ID.
