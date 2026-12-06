"""Reject test-only APKs before publishing the CI artifact."""

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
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


def update_manifest(manifest, digest, size, tag, abi, expected_code):
    package, version = verify_manifest(manifest)
    root = ET.fromstring(manifest)
    code = int(root.get(ANDROID + "versionCode", "0"))
    sdk = root.find("uses-sdk")
    if package != "org.telegram.messenger.beta":
        raise ValueError("Update APK must keep the installed yopgram package name")
    if code != expected_code or code <= 74079:
        raise ValueError("Update version code must match this build and exceed the original APK")
    if not re.fullmatch(r"build-[0-9]+", tag) or abi != "arm64-v8a":
        raise ValueError("Unexpected update release tag or architecture")
    if sdk is None or not version or size <= 0 or not re.fullmatch(r"[a-f0-9]{64}", digest):
        raise ValueError("Incomplete update metadata")
    return {
        "schemaVersion": 1,
        "packageName": package,
        "versionName": version,
        "versionCode": code,
        "minSdk": int(sdk.get(ANDROID + "minSdkVersion", "23")),
        "abi": abi,
        "size": size,
        "sha256": digest,
        "apkUrl": f"https://github.com/mcchopik/yopgram/releases/download/{tag}/yopgram.apk",
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--metadata", type=Path)
    parser.add_argument("--tag")
    parser.add_argument("--abi", default="arm64-v8a")
    parser.add_argument("--expected-version-code", type=int)
    args = parser.parse_args()
    if args.metadata and (not args.tag or args.expected_version_code is None):
        parser.error("--metadata requires --tag and --expected-version-code")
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
        if args.metadata:
            digest = hashlib.sha256()
            with args.apk.open("rb") as apk:
                for chunk in iter(lambda: apk.read(1024 * 1024), b""):
                    digest.update(chunk)
            metadata = update_manifest(manifest, digest.hexdigest(), args.apk.stat().st_size,
                                       args.tag, args.abi, args.expected_version_code)
            args.metadata.write_text(json.dumps(metadata, indent=2) + "\n", encoding="utf-8")
    except (ValueError, ET.ParseError) as error:
        parser.error(str(error))
    print(f"Verified {package} {version}: android:testOnly is disabled")


if __name__ == "__main__":
    main()
