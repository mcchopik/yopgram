"""Verify reflection and hook entry points in the final, minimized APK."""

import argparse
import io
from pathlib import Path
import re
import subprocess
import zipfile

from verify_apk import android_tool


PYTHON_MODULES = (
    "_sdk_version", "base_plugin", "elyxcore/__init__", "elyxcore/_engine",
    "elyxcore/_plugin_engine", "yopgram/__init__", "requests/__init__",
    "yaml/__init__", "packaging/version", "PIL/Image",
)

HOST_API = {
    "org.telegram.messenger.ApplicationLoader": {"fields": ("applicationContext",)},
    "org.telegram.messenger.MediaController": {
        "methods": ("getInstance", "playMessage", "pauseMessage"),
        "fields": ("audioPlayer",),
    },
    "org.telegram.messenger.MessagesController": {"methods": ("getInstance", "getUser")},
    "org.telegram.messenger.NotificationCenter": {
        "methods": ("getInstance", "addObserver", "removeObserver"),
    },
    "org.telegram.ui.ChatActivity": {"methods": ("createView",)},
    "org.telegram.ui.ProfileActivity": {"methods": ("createView",)},
    "org.telegram.ui.Components.FragmentContextView": {
        "methods": ("checkPlayer",),
        "fields": ("playButton", "titleTextView"),
    },
    "org.telegram.ui.ActionBar.ActionBarLayout": {"methods": ("onTouchEvent",)},
    "org.telegram.messenger.R$drawable": {"fields": ("files_music", "msg_copy")},
    "org.telegram.messenger.plugins.extera.YopgramFileOperations": {
        "methods": ("sha256", "extractUnencryptedZip"),
    },
    "com.exteragram.messenger.plugins.PluginsController": {
        "methods": ("getEngines", "cleanupPlugin"), "fields": ("handlesSdkCleanup",),
    },
    "com.exteragram.messenger.plugins.PythonPluginsEngine": {"methods": ("cleanupSdkResources",)},
}


def verify_python_modules(apk):
    with zipfile.ZipFile(apk) as archive:
        names = set()
        for entry in archive.namelist():
            if entry.startswith("assets/chaquopy/") and entry.endswith((".zip", ".imy")):
                try:
                    with zipfile.ZipFile(io.BytesIO(archive.read(entry))) as assets:
                        names.update(assets.namelist())
                except zipfile.BadZipFile:
                    continue
        for module in PYTHON_MODULES:
            if not any(module + suffix in names for suffix in (".py", ".pyc")):
                raise ValueError(f"Plugin SDK module is missing from APK: {module}")
    print("Verified bundled Python SDK, Elyx engine and dependencies")


def verify_class_api(apk, analyzer, class_name, methods=(), fields=()):
    try:
        code = subprocess.run(
            [analyzer, "dex", "code", "--class", class_name, str(apk)],
            check=True, capture_output=True, text=True, timeout=120,
        ).stdout
    except subprocess.CalledProcessError as error:
        detail = (error.stderr or error.stdout or "apkanalyzer failed").strip().splitlines()
        raise ValueError(f"Could not inspect plugin API class {class_name}: {detail[-1]}") from error
    except subprocess.TimeoutExpired as error:
        raise ValueError(f"Timed out inspecting plugin API class {class_name}") from error

    for member in methods:
        # Match only a method declaration and its signature, not a similarly named field or call.
        declaration = r"^\s*\.method\b[^\r\n]*?(?<![\w$])" + re.escape(member) + r"\("
        if re.search(declaration, code, re.MULTILINE) is None:
            raise ValueError(f"Plugin API method was renamed, removed or optimized away: {class_name}.{member}")
    for member in fields:
        declaration = r"^\s*\.field\b[^\r\n]*?(?<![\w$])" + re.escape(member) + r":"
        if re.search(declaration, code, re.MULTILINE) is None:
            raise ValueError(f"Plugin API field was renamed, removed or optimized away: {class_name}.{member}")
    print(f"Verified plugin API: {class_name}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--upstream-extera", action="store_true")
    args = parser.parse_args()
    try:
        if args.upstream_extera:
            with zipfile.ZipFile(args.apk) as archive:
                with zipfile.ZipFile(io.BytesIO(archive.read("assets/plugins_pysdk/sdk-arm64-v8a.zip"))) as sdk:
                    if not {"base_plugin.pyc", "_sdk_version.pyc"} <= set(sdk.namelist()):
                        raise ValueError("Original SDK modules missing")
                if any(name.startswith('assets/yopgram_features/') or name.endswith(('.plugin', '.elyx', '/bundle.zip'))
                       for name in archive.namelist()):
                    raise ValueError('Unexpected bundled plugin in APK')
                for lang, labels in [('en', ('iOS-style interface', 'Glass call controls', 'Seasonal effects')),
                                     ('ru', ('Интерфейс в стиле iOS', 'Стеклянная панель звонка', 'Сезонные эффекты'))]:
                    data = archive.read(f'assets/localization_{lang}.bin')
                    if not all(text.encode('utf-8') in data for text in labels):
                        raise ValueError('Yopgram strings missing from the ' + lang + ' localization')
        else:
            verify_python_modules(args.apk)
        analyzer = android_tool("apkanalyzer")
        for name, members in HOST_API.items():
            if args.upstream_extera and (name.startswith("org.telegram.messenger.plugins.") or name.startswith("com.exteragram.messenger.plugins.")):
                continue
            verify_class_api(args.apk, analyzer, name, **members)
        if args.upstream_extera:
            verify_class_api(args.apk, analyzer, "com.exteragram.messenger.plugins.PluginsController", methods=("getInstance", "getEngines"))
            verify_class_api(args.apk, analyzer, "org.telegram.messenger.YopgramUpdateService", methods=("onStartCommand",))
    except (ValueError, zipfile.BadZipFile) as error:
        parser.error(str(error))


if __name__ == "__main__":
    main()
