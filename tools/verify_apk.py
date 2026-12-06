"""Reject test-only APKs before publishing the CI artifact."""

import argparse
import os
from pathlib import Path
import shutil
import subprocess
import xml.etree.ElementTree as ET


ANDROID = "{http://schemas.android.com/apk/res/android}"


def verify_manifest(manifest):
    root = ET.fromstring(manifest)
    application = root.find("application")
    if application is None:
        raise ValueError("APK manifest has no application element")
    test_only = application.get(ANDROID + "testOnly", "false").strip().lower()
    if test_only not in ("false", "0"):
        raise ValueError("APK is test-only; ordinary installation would fail")
    return root.get("package", ""), root.get(ANDROID + "versionName", "")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    args = parser.parse_args()
    if not args.apk.is_file() or args.apk.stat().st_size == 0:
        parser.error("APK is missing or empty")
    analyzer = shutil.which("apkanalyzer")
    if analyzer is None:
        sdk = os.environ.get("ANDROID_SDK_ROOT") or os.environ.get("ANDROID_HOME")
        if sdk:
            candidate = Path(sdk) / "cmdline-tools/latest/bin/apkanalyzer"
            if candidate.is_file():
                analyzer = str(candidate)
    if analyzer is None:
        parser.error("apkanalyzer from Android SDK command-line tools is required")
    manifest = subprocess.run(
        [analyzer, "manifest", "print", str(args.apk)],
        check=True, capture_output=True, text=True,
    ).stdout
    try:
        package, version = verify_manifest(manifest)
    except (ValueError, ET.ParseError) as error:
        parser.error(str(error))
    print(f"Verified {package} {version}: android:testOnly is disabled")


if __name__ == "__main__":
    main()
