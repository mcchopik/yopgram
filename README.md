# Yopgram Desktop

[![Windows build](https://github.com/mcchopik/yopgram/actions/workflows/win.yml/badge.svg?branch=tdesktop-port)](https://github.com/mcchopik/yopgram/actions/workflows/win.yml)

Windows 10/11 desktop source port of Yopgram, based on official Telegram Desktop
v7.5.1. The familiar Desktop interface gains a Yopgram Settings section, AMOLED,
window opacity, Windows backdrops, animation controls and portable plugin hosts.

See **[README_YOPGRAM.md](README_YOPGRAM.md)** for build instructions, supported
features, plugin setup and current limitations. The port does not yet reproduce
all Android effects or APIs; the [feature audit](docs/yopgram-android-audit.md)
records the differences.

## Get the desktop sources

```powershell
git clone --branch tdesktop-port --single-branch --recursive https://github.com/mcchopik/yopgram.git yopgram
```

Prepare the compiler and dependencies as described in
[the Windows build guide](docs/building-win.md). Supply your API credentials
through environment variables or the ignored `.yopgram-build.env`, then run
`Build-Yopgram.ps1` from the appropriate Visual Studio Native Tools environment.

The Windows workflow compiles x64 Debug and packages a common Windows 10/11 x64
installer. Download artifacts only from a completed successful run for the source
revision you intend to use. No prebuilt release is promised by this source branch.

## Credits and license

Yopgram contributors maintain the port. Telegram Desktop is developed by the
Telegram Desktop Authors. Upstream source, third-party dependencies and notices
remain available; see [the upstream README](README_UPSTREAM.md), [LEGAL](LEGAL)
and [LICENSE](LICENSE). Telegram Desktop uses GPLv3 with its OpenSSL exception.
