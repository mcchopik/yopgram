# Yopgram Desktop for Windows 10/11

Source port based on official Telegram Desktop v7.5.1, upstream commit
`ba156448df18114601c1ede75cfc7a654a553ed1`. GPL-3.0; upstream notices and
submodule revisions are retained. This is an independent Telegram client.

## Build

Follow [the upstream Windows preparation instructions](docs/building-win.md).
Initialize submodules with `git submodule update --init --recursive`.
Prepare the dependencies in the upstream layout, using the x64 Native Tools
terminal and MSVC 14.44. Dependency preparation writes `Libraries` and
`ThirdParty` next to the checkout; allow ample disk space for Qt, WebRTC,
FFmpeg, Rust and their build intermediates.

Copy `.yopgram-build.env.example` to `.yopgram-build.env` and set your real
`TDESKTOP_API_ID` and `TDESKTOP_API_HASH`, or export those environment variables.
The local file is ignored by Git. Never commit credentials or CMake caches.
Run `powershell -ExecutionPolicy Bypass -File .\Configure-Yopgram.ps1`, then:

```powershell
python .agents/skills/process-inbox/scripts/workspace.py build-wait
cmake --build out --config Debug --target Telegram --parallel 2
```

`powershell -ExecutionPolicy Bypass -File .\Build-Yopgram.ps1` combines
configuration and Debug compilation with the same local build variables.

The executable retains the upstream build filename `out/Debug/Telegram.exe`;
the application title and Windows identity are Yopgram Desktop. LTO should
remain disabled. The Windows workflow builds x64 Debug using repository secrets
`YOPGRAM_DESKTOP_API_ID` and `YOPGRAM_DESKTOP_API_HASH` and uploads the executable as an Actions artifact.
It also packages one x64 Inno Setup installer for Windows 10/11.
It does not publish a release. A passing syntax check is not a successful build.

## Android refresh

The branding and icon selector follow Android `main` commit
`db3dd15d`: Android Yopgram 13.4.4. This is the Android feature baseline,
not a change to the Telegram Desktop protocol or upstream version (7.5.1).
White and cyan icons are copied unchanged, both available without Premium.
Settings > Yopgram Settings > App icon saves the selection and refreshes the
running application, window/taskbar icons and color tray immediately, including
invalidation of the Windows scaled-icon cache. Monochrome tray mode is retained.
The EXE, installer and existing pinned shortcuts use the default white icon.
README artwork uses the same round transparent images as Android main.
The community and modules links also follow the refreshed Android settings.

The newer Android Extera engine uses Chaquopy and Java/Kotlin/Xposed integration.
It is not compatible with Qt/Windows. The desktop portable Python SDK remains
separate; compatibility with arbitrary new Android plugins is not implied.

## Implemented desktop features

Settings > Yopgram Settings exposes an embedded AMOLED theme, window opacity
(70Р Р†Р вЂљРІР‚Сљ100%), five Windows backdrop selections, an animation master switch,
animation duration (50Р Р†Р вЂљРІР‚Сљ200%), smooth chat scrolling and avatar transitions,
message timestamp seconds, exact abbreviated counts, the existing phone-number
concealment setting and device-session naming. Preferences persist locally.
Existing messages may require reopening the chat after changing timestamp format.

Windows 11 22H2+ backdrop uses the documented DWM system backdrop attribute.
Windows 10 keeps ordinary window rendering; opacity works on both systems.
Opaque Qt surfaces can cover the Windows backdrop. Android Liquid Glass,
RenderNode effects and gooey avatars are not reproduced by these controls.
The duration control affects section slides, chat scrolling and avatar transitions,
not every upstream animation. Official Telegram binary updates are disabled to
prevent replacing this fork with a stock executable.

## Plugins

See [the desktop plugin contract](docs/yopgram-plugins.md) and
[the Android feature audit](docs/yopgram-android-audit.md).
Native Yougram ABI 2.4 plugins are rebuilt as Windows DLLs; Android `.so` files
cannot be loaded. Pure Python Extera-style plugins use the retained portable
Android runtime in a separate optional CPython 3.11+ process. Set
`YOPGRAM_PLUGIN_PYTHON` to the absolute path of `python.exe` before launching
Yopgram. No Python development libraries are required to build the C++ client.

Plugins are disabled by default and run unrestricted code when enabled. The
message-event setting is off by default and grants plugins text snapshots from
all signed-in accounts. Native manifests additionally request `chat.read`.
No sending, editing, deleting, Java hooks or outgoing message interception is
exposed. `get_app_info` is the only supported host RPC.

## Validation and remaining work

`python -I -B tools/yopgram/test_worker.py` exercises the Python process protocol,
installation, disabled-by-default state, enable/disable, persistence, Unicode,
event delivery, removal and rejection of unsupported RPCs.
`python tools/yopgram/make_amoled.py` regenerates the embedded AMOLED archive.

Android badges/Creator service, Android updater, settings-section reordering,
battery-triggered theme switching and native Java/JNI integrations remain
unported. The Windows executable/installer icon and default application logo use the
original Android Yopgram launcher. Other resource artwork retains upstream icons. The source includes the
adapted upstream Inno Setup recipe and `packaging/windows/yopgram.iss` for
a common Windows 10/11 x64 installer. Native x86 and ARM64 packages are not
produced by this workflow. Installer compilation and installation must both be
validated before distributing a release. Windows 10/11 runtime testing
and visual comparison remain necessary even after CI compilation succeeds.

## Separate local build commands

`powershell -ExecutionPolicy Bypass -File .\Build-Yopgram.ps1 -Program`
builds only the application (the default when no switch is supplied).

`powershell -ExecutionPolicy Bypass -File .\Build-Yopgram.ps1 -Installer`
packages an existing `out/Debug/Telegram.exe` without recompiling it.
Supply both switches to compile and then package. Installers go to
`packaging/output`. The optional `modules` directory is included when present.

## Release builds and visual transitions

Windows CI now builds Release, retaining the existing dependency restore prefixes.
Preparation completes missing Release library variants from the restored cache;
the completed result is saved under a separate release cache key. Debug-only
libraries cannot safely be linked into a Release application.
Local builds default to Release; pass `-Configuration Debug` to build Debug.
Use the same configuration for `-Program` and `-Installer`.
Window opacity changes animate with an eased transition, and section navigation
adds crossfades with quintic easing. The animation master switch still applies.
New profiles default to the stronger Windows 11 Acrylic backdrop (Full preset);
existing saved backdrop choices remain unchanged. Windows controls its blur radius,
and opaque Qt surfaces can still obscure the backdrop. This does not implement
per-pixel blur of the entire chat surface or Windows 10 Acrylic.
