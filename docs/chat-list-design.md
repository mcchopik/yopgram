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
- Additional motion is disabled on low-performance devices, with Telegram's
  animation setting disabled, in power saving mode, or with system animations off.
- Paths, paints and spring holders are reused. Animations stop on detach.
- Telegram continues to own messages, drafts, badges, avatars, swipe actions,
  accessibility, selection, folder paging and chat opening.

This is a visual adaptation, not a direct port of Yougram's Compose screen.
Actual frame pacing still needs measurement on physical low-end devices.

## Build

The `Android APK` GitHub Actions workflow builds a debug APK and uploads it as an
artifact. It runs on pushes to `main` and can also be started manually. Both
The workflow currently targets 64-bit ARM devices. Debug APKs use the upstream
development signing configuration and are for testing.

Set repository Actions secrets `TG_API_ID` and `TG_API_HASH`. CI validates and
injects them into its working copy of `BuildVars.java` before compilation.
The hash is never printed or committed. Official-app-only passkey and Firebase
phone-number verification integrations are disabled for the custom API ID.
