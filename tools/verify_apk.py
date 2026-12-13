"""Validate APKs and generate schema-1 updater metadata.

CI channels use beta-N/release-N tags and update-CHANNEL.json assets.
The CHANNEL-latest tag serves that same metadata name, pointing to the numbered
tag's yopgram.apk. Only Release also publishes update.json and becomes GitHub's
global latest, preserving the existing in-app updater URL and old build-N URLs.
Beta clients must read /releases/download/CHANNEL-latest/update-CHANNEL.json
instead of /releases/latest/download/update.json, which defaults the app to Release.

Beta uses afatDebug and ends in exactly _beta. Release uses afatRelease,
including release sources and optimizations, with APP_PACKAGE overridden to the
installed org.telegram.messenger.beta identity and the existing signing key.
All channels share the historical (7407 + run) * 10 + 9 version-code sequence.
Omitting --channel retains the legacy build-N metadata interface.
"""

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import xml.etree.ElementTree as ET
import zipfile


ANDROID = "{http://schemas.android.com/apk/res/android}"
CHANNELS = ("beta", "release")
UPDATE_PACKAGE = "org.telegram.messenger.beta"
MAX_APK_SIZE = 256 * 1024 * 1024
VERSION_CODE_BASE = 7407


def verify_manifest(manifest):
    root = ET.fromstring(manifest)
    application = root.find("application")
    if application is None:
        raise ValueError("APK manifest has no application element")
    test_only = application.get(ANDROID + "testOnly", "false").strip().lower()
    if test_only not in ("false", "0"):
        raise ValueError("APK is test-only; ordinary installation would fail")
    return root.get("package", ""), root.get(ANDROID + "versionName", "")


def update_manifest(manifest, digest, size, tag, abi, expected_code, channel=None):
    package, version = verify_manifest(manifest)
    root = ET.fromstring(manifest)
    code = int(root.get(ANDROID + "versionCode", "0"))
    sdk = root.find("uses-sdk")
    if package != UPDATE_PACKAGE:
        raise ValueError("Update APK must keep the installed yopgram package name")
    if code != expected_code or not 74079 < code <= 2100000000:
        raise ValueError("Update version code must match this build and exceed the original APK")
    if channel is not None and channel not in CHANNELS:
        raise ValueError("Unexpected update channel")
    tag_pattern = r"build-([0-9]+)" if channel is None else rf"{channel}-([1-9][0-9]*)"
    match = re.fullmatch(tag_pattern, tag)
    if match is None or abi != "arm64-v8a":
        raise ValueError("Unexpected update release tag or architecture")
    if channel is not None:
        run = int(match.group(1))
        if code != (VERSION_CODE_BASE + run) * 10 + 9:
            raise ValueError("Update version code must follow the shared CI run sequence")
        version_pattern = r"[0-9]+\.[0-9]+\.[0-9]+"
        if channel == "beta":
            version_pattern += rf"-yopgram\.{run}_beta"
        if not re.fullmatch(version_pattern, version):
            raise ValueError(f"Unexpected {channel} version name or suffix")
        application = root.find("application")
        debuggable = application.get(ANDROID + "debuggable", "false").strip().lower()
        if channel == "release" and debuggable not in ("false", "0"):
            raise ValueError("Release APK must not be debuggable")
    if (sdk is None or not version or len(version) > 100 or not 0 < size <= MAX_APK_SIZE
            or not re.fullmatch(r"[a-f0-9]{64}", digest)):
        raise ValueError("Incomplete update metadata")
    min_sdk = int(sdk.get(ANDROID + "minSdkVersion", "23" if channel is None else "0"))
    if min_sdk <= 0:
        raise ValueError("Update metadata requires a positive minSdk")
    metadata = {
        "schemaVersion": 1,
        "packageName": package,
        "versionName": version,
        "versionCode": code,
        "minSdk": min_sdk,
        "abi": abi,
        "size": size,
        "sha256": digest,
        "apkUrl": f"https://github.com/mcchopik/yopgram/releases/download/{tag}/yopgram.apk",
    }
    if channel is not None:
        metadata["channel"] = channel
    return metadata


def verify_signer(output, expected_digest):
    """Require the complete signer set to match the existing single signing key."""
    if not re.fullmatch(r"[a-fA-F0-9]{64}", expected_digest):
        raise ValueError("Expected signing certificate SHA-256 must be 64 hexadecimal characters")
    signers = re.findall(r"^Signer #[0-9]+ certificate SHA-256 digest: ([a-fA-F0-9]+)\s*$",
                         output, re.MULTILINE)
    if [digest.lower() for digest in signers] != [expected_digest.lower()]:
        raise ValueError("APK signer must match the installed yopgram update signing key")


def android_tool(name, build_tools_version="36.0.0"):
    tool = shutil.which(name)
    if tool is not None:
        return tool
    sdk = os.environ.get("ANDROID_SDK_ROOT") or os.environ.get("ANDROID_HOME")
    if sdk:
        directory = "cmdline-tools/latest/bin" if name == "apkanalyzer" else f"build-tools/{build_tools_version}"
        candidate = Path(sdk) / directory / name
        if candidate.is_file():
            return str(candidate)
    raise ValueError(f"{name} from Android SDK tools is required")


def verify_extera_runtime(apk, abi, upstream=False):
    """Check the packaged native runtime, including archive extraction and JNI entry points.

    This detects missing linkage before publishing; executing ART hooks still requires Android.
    """
    with zipfile.ZipFile(apk) as archive:
        other_abis = {name.split('/')[1] for name in archive.namelist()
                      if name.startswith('lib/') and name.endswith('.so')} - {abi}
        if other_abis:
            raise ValueError(f"Unexpected native architectures in APK: {sorted(other_abis)}")
        libraries = (f"lib/{abi}/libtmessages.49.so", f"lib/{abi}/libshadowhook.so",
                     f"lib/{abi}/libc++_shared.so")
        for name in libraries:
            if name not in archive.namelist():
                raise ValueError(f"Extera runtime dependency is missing from APK: {name}")
        native = archive.read(libraries[0])
        markers = (b"com/exteragram/hook/runtime/NativeBindings", b"checkTarget0", b"initialize0", b"hook0")
        if not upstream:
            markers = (b"Java_org_telegram_messenger_NativeLoader_initExteraHooks", *markers)
        for marker in markers:
            if marker not in native:
                raise ValueError(f"Embedded Extera JNI registration is missing: {marker.decode()}")


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--metadata", type=Path)
    parser.add_argument("--tag")
    parser.add_argument("--channel", choices=CHANNELS)
    parser.add_argument("--abi", default="arm64-v8a")
    parser.add_argument("--expected-version-code", type=int)
    parser.add_argument("--expected-signer-sha256")
    parser.add_argument("--upstream-extera", action="store_true")
    args = parser.parse_args(argv)
    if args.metadata and (not args.tag or args.expected_version_code is None):
        parser.error("--metadata requires --tag and --expected-version-code")
    if args.channel and (not args.metadata or not args.expected_signer_sha256):
        parser.error("--channel requires --metadata and --expected-signer-sha256")
    if not args.apk.is_file() or args.apk.stat().st_size == 0:
        parser.error("APK is missing or empty")
    try:
        manifest = subprocess.run(
            [android_tool("apkanalyzer"), "manifest", "print", str(args.apk)],
            check=True, capture_output=True, text=True,
        ).stdout
        package, version = verify_manifest(manifest)
        if args.channel:
            verify_extera_runtime(args.apk, args.abi, args.upstream_extera)
        if args.expected_signer_sha256:
            signed = subprocess.run(
                [android_tool("apksigner"), "verify", "--verbose", "--print-certs", str(args.apk)],
                check=True, capture_output=True, text=True,
            ).stdout
            verify_signer(signed, args.expected_signer_sha256)
        if args.metadata:
            digest = hashlib.sha256()
            with args.apk.open("rb") as apk:
                for chunk in iter(lambda: apk.read(1024 * 1024), b""):
                    digest.update(chunk)
            metadata = update_manifest(manifest, digest.hexdigest(), args.apk.stat().st_size,
                                       args.tag, args.abi, args.expected_version_code, args.channel)
            args.metadata.write_text(json.dumps(metadata, indent=2) + "\n", encoding="utf-8")
    except (ValueError, zipfile.BadZipFile, ET.ParseError, subprocess.CalledProcessError) as error:
        parser.error(str(error))
    print(f"Verified {package} {version}: android:testOnly is disabled")


if __name__ == "__main__":
    main()
