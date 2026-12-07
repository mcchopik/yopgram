# Android baseline audit

Baseline: local `main`, commit `f0090c89dd20e98f63ac024bcf1f36864cedc196`.
Inspected using `git show main:<path>` without switching the desktop checkout.

| Android feature | Desktop adaptation |
| --- | --- |
| Yopgram branding, dedicated configuration/settings | Yopgram Desktop name, Windows AppID/COM identity, searchable settings section; upstream executable filename retained |
| Night-derived AMOLED black surfaces, incoming #101010, outgoing #151f1e | Embedded `.tdesktop-theme`, generated from the upstream Night palette |
| Battery saver temporarily enables AMOLED | Not ported |
| Five blur presets None/Basic/Current/Max/Full, intensity factors 0/.5/1/1.5/2 | Five desktop selections mapped to no backdrop/Mica/Acrylic; not equivalent blur intensity |
| Liquid Glass, RenderNode/Canvas caching | Android rendering implementation not portable to Qt; not ported |
| SmoothMenus, ExpressiveScrollAnimator, ProfileGooeyView, AvatarDrop | Qt slide/scroll/avatar duration and enable controls; gooey deformation not ported |
| HidePhone enabled by default, local spoiler and numeric IDs | Existing Desktop hide-phone preference exposed; Android profile spoofing/spoilers not ported |
| ShowSeconds, ExactCounts | Timestamp formatting and count formatting hooks |
| Device name customization | Link to Desktop device/session controls |
| Custom settings section ordering | Not ported |
| Local Yopgram checkmarks, remotely issued Creator awards | Not ported; no unauthenticated badge claims implemented |
| Beta/release APK updater with verification | Android updater not applicable; stock Desktop binary updater disabled |
| Yougram native C ABI 2.4/JNI | Windows DLL host retains C ABI; JNI/Android APIs unsupported |
| Extera Python 3.11/Chaquopy portable runtime | Portable runtime retained, optional external CPython process replaces Chaquopy |

Android sources inspected include `YopgramConfig`, `YopgramPhone`,
`ExpressiveScrollAnimator`, `ProfileGooeyView`, `ItemOptions`, theme and blur
implementations, native `yougram_plugin.h`, the portable `yopgram_extera`
package and `main:docs/yopgram-plugins.md`.

Android plugin imports are disabled by default, persist enabled state and
provide account/event lifecycle plus detached message snapshots. Its outgoing
hook evaluator is not connected to the send pipeline; Extera `host.send_message`
and general Java hooks are already unsupported there. Desktop does not promise
these unavailable operations. Message snapshots in this port cover newly added
unread messages and edited-message updates; they are not a complete send-ack
or historical-message stream.
