from contextlib import redirect_stderr, redirect_stdout
import hashlib
import io
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
import zipfile
from unittest.mock import patch

from verify_apk import CHANNELS, MAX_APK_SIZE, main, update_manifest, verify_manifest, verify_signer


ROOT = Path(__file__).resolve().parent.parent


def channel_manifest(channel, run=10, attributes="", package="org.telegram.messenger.beta"):
    version = "13.4.4" if channel == "release" else f"13.4.4-yopgram.{run}"
    if channel == "beta":
        version += "_beta"
    return (
        '<manifest xmlns:android="http://schemas.android.com/apk/res/android" '
        f'package="{package}" android:versionName="{version}" android:versionCode="{(7407 + run) * 10 + 9}">'
        '<uses-sdk android:minSdkVersion="24"/>'
        f'<application {attributes}/></manifest>'
    )


def channel_metadata(channel, run=10, **kwargs):
    args = dict(manifest=channel_manifest(channel, run), digest="a" * 64, size=1024,
                tag=f"{channel}-{run}", abi="arm64-v8a", expected_code=(7407 + run) * 10 + 9,
                channel=channel)
    args.update(kwargs)
    return update_manifest(**args)


class VerifyApkTest(unittest.TestCase):
    def manifest(self, attributes=""):
        return (
            '<manifest xmlns:android="http://schemas.android.com/apk/res/android" '
            'package="org.telegram.messenger.beta" android:versionName="13.4.4" android:versionCode="74179">'
            '<uses-sdk android:minSdkVersion="23"/>'
            f'<application {attributes}/></manifest>'
        )

    def test_accepts_missing_test_only_flag(self):
        self.assertEqual(
            verify_manifest(self.manifest()),
            ("org.telegram.messenger.beta", "13.4.4"),
        )

    def test_accepts_explicit_false(self):
        verify_manifest(self.manifest('android:testOnly="false"'))

    def test_rejects_test_only_apk(self):
        with self.assertRaisesRegex(ValueError, "test-only"):
            verify_manifest(self.manifest('android:testOnly="true"'))

    def test_rejects_missing_application(self):
        with self.assertRaisesRegex(ValueError, "application"):
            verify_manifest("<manifest/>")

    def test_publishes_metadata_for_exact_apk_version(self):
        metadata = update_manifest(self.manifest(), "a" * 64, 1024, "build-10", "arm64-v8a", 74179)
        self.assertEqual(metadata["versionCode"], 74179)
        self.assertEqual(metadata["minSdk"], 23)
        self.assertEqual(metadata["sha256"], "a" * 64)
        self.assertTrue(metadata["apkUrl"].endswith("/build-10/yopgram.apk"))
        self.assertEqual(metadata["schemaVersion"], 1)
        self.assertNotIn("channel", metadata)

    def test_rejects_metadata_for_wrong_version(self):
        with self.assertRaisesRegex(ValueError, "version code"):
            update_manifest(self.manifest(), "a" * 64, 1024, "build-10", "arm64-v8a", 74189)

    def test_rejects_downgrade(self):
        manifest = self.manifest().replace('versionCode="74179"', 'versionCode="74079"')
        with self.assertRaisesRegex(ValueError, "version code"):
            update_manifest(manifest, "a" * 64, 1024, "build-10", "arm64-v8a", 74079)

    def test_rejects_different_application_package(self):
        manifest = self.manifest().replace("org.telegram.messenger.beta", "org.telegram.messenger")
        with self.assertRaisesRegex(ValueError, "package name"):
            update_manifest(manifest, "a" * 64, 1024, "build-10", "arm64-v8a", 74179)

    def test_rejects_test_only_update_metadata(self):
        with self.assertRaisesRegex(ValueError, "test-only"):
            update_manifest(self.manifest('android:testOnly="true"'), "a" * 64,
                             1024, "build-10", "arm64-v8a", 74179)

    def test_publishes_complete_metadata_per_channel(self):
        for channel in CHANNELS:
            with self.subTest(channel=channel):
                version = "13.4.4" if channel == "release" else "13.4.4-yopgram.10"
                if channel == "beta":
                    version += "_beta"
                self.assertEqual(channel_metadata(channel), {
                    "schemaVersion": 1,
                    "channel": channel,
                    "packageName": "org.telegram.messenger.beta",
                    "versionName": version,
                    "versionCode": 74179,
                    "minSdk": 24,
                    "abi": "arm64-v8a",
                    "size": 1024,
                    "sha256": "a" * 64,
                    "apkUrl": f"https://github.com/mcchopik/yopgram/releases/download/{channel}-10/yopgram.apk",
                })

    def test_version_codes_increase_across_channels(self):
        codes = [channel_metadata(channel, run)["versionCode"]
                 for channel, run in (("beta", 10), ("release", 11), ("beta", 12))]
        self.assertEqual(codes, [74179, 74189, 74199])

    def test_rejects_wrong_suffix_for_each_channel(self):
        versions = {
            "beta": ("13.4.4-yopgram.10", "13.4.4-yopgram.10-beta", "13.4.4-yopgram.10_beta.1",
                     "13.4.4-yopgram.10_beta_beta", "13.4.4-yopgram.10_BETA"),
            "release": ("13.4.4_beta", "13.4.4-yopgram.10", "13.4.4-alpha.10"),
        }
        for channel, invalid_versions in versions.items():
            for version in invalid_versions:
                with self.subTest(channel=channel, version=version):
                    manifest = channel_manifest(channel)
                    start = manifest.index('android:versionName="') + len('android:versionName="')
                    end = manifest.index('"', start)
                    manifest = manifest[:start] + version + manifest[end:]
                    with self.assertRaisesRegex(ValueError, "version name or suffix"):
                        channel_metadata(channel, manifest=manifest)

    def test_rejects_package_changes_for_each_channel(self):
        for channel in CHANNELS:
            for package in ("org.telegram.messenger", "org.telegram.messenger.beta.beta", "org.telegram.messenger.web"):
                with self.subTest(channel=channel, package=package):
                    with self.assertRaisesRegex(ValueError, "package name"):
                        channel_metadata(channel, manifest=channel_manifest(channel, package=package))

    def test_rejects_cross_channel_legacy_and_mutable_tags(self):
        for channel in CHANNELS:
            for tag in ("build-10", f"{channel}-latest", f"{channel}-0", f"{channel}-010",
                        f"{channel}-10/yopgram.apk", "../release-10", "release-10?download=1"):
                with self.subTest(channel=channel, tag=tag):
                    with self.assertRaisesRegex(ValueError, "release tag"):
                        channel_metadata(channel, tag=tag)
            for other in set(CHANNELS) - {channel}:
                with self.subTest(channel=channel, other=other):
                    with self.assertRaisesRegex(ValueError, "release tag"):
                        channel_metadata(channel, tag=f"{other}-10")

    def test_rejects_unknown_channel(self):
        with self.assertRaisesRegex(ValueError, "channel"):
            update_manifest(channel_manifest("alpha"), "a" * 64, 1024, "alpha-10", "arm64-v8a", 74179, "nightly")

    def test_rejects_wrong_version_codes_for_each_channel(self):
        for channel in CHANNELS:
            with self.subTest(channel=channel):
                with self.assertRaisesRegex(ValueError, "version code"):
                    channel_metadata(channel, expected_code=74189)
                with self.assertRaisesRegex(ValueError, "shared CI run sequence"):
                    channel_metadata(channel, tag=f"{channel}-11")
                with self.assertRaisesRegex(ValueError, "version code"):
                    channel_metadata(channel, expected_code=74079,
                                     manifest=channel_manifest(channel).replace('versionCode="74179"', 'versionCode="74079"'))

    def test_rejects_test_only_apks_for_each_channel(self):
        for channel in CHANNELS:
            for flag in ("true", "1"):
                with self.subTest(channel=channel, flag=flag):
                    with self.assertRaisesRegex(ValueError, "test-only"):
                        channel_metadata(channel, manifest=channel_manifest(channel, attributes=f'android:testOnly="{flag}"'))

    def test_release_rejects_debuggable_apks(self):
        with self.assertRaisesRegex(ValueError, "must not be debuggable"):
            channel_metadata("release", manifest=channel_manifest("release", attributes='android:debuggable="true"'))
        channel_metadata("release", manifest=channel_manifest("release", attributes='android:debuggable="false"'))
        for channel in ("beta",):
            channel_metadata(channel, manifest=channel_manifest(channel, attributes='android:debuggable="true"'))

    def test_rejects_incomplete_or_incompatible_metadata_for_each_channel(self):
        for channel in CHANNELS:
            for override in ({"digest": "A" * 64}, {"digest": "a" * 63}, {"size": 0},
                             {"size": MAX_APK_SIZE + 1}, {"abi": "x86_64"},
                             {"manifest": channel_manifest(channel).replace('<uses-sdk android:minSdkVersion="24"/>', "")},
                             {"manifest": channel_manifest(channel).replace('android:minSdkVersion="24"', "")},
                             {"manifest": channel_manifest(channel).replace('minSdkVersion="24"', 'minSdkVersion="0"')}):
                with self.subTest(channel=channel, override=override):
                    with self.assertRaises(ValueError):
                        channel_metadata(channel, **override)


class VerifySignerTest(unittest.TestCase):
    def test_accepts_existing_signer_case_insensitively(self):
        verify_signer("Verifies\nSigner #1 certificate SHA-256 digest: " + "A" * 64 + "\n", "a" * 64)

    def test_rejects_missing_wrong_or_additional_signers(self):
        correct = "Signer #1 certificate SHA-256 digest: " + "a" * 64 + "\n"
        for output in ("", correct.replace("a" * 64, "b" * 64),
                       correct + "Signer #2 certificate SHA-256 digest: " + "b" * 64 + "\n"):
            with self.subTest(output=output):
                with self.assertRaisesRegex(ValueError, "signing key"):
                    verify_signer(output, "a" * 64)

    def test_rejects_invalid_expected_certificate(self):
        with self.assertRaisesRegex(ValueError, "64 hexadecimal"):
            verify_signer("", "not-a-certificate")


class VerifyApkCliTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory(prefix="verify-apk-")
        self.addCleanup(self.temporary.cleanup)
        self.apk = Path(self.temporary.name) / "yopgram.apk"
        self.native = b"\0".join((b"Java_org_telegram_messenger_NativeLoader_initExteraHooks",
                                   b"com/exteragram/hook/runtime/NativeBindings", b"checkTarget0",
                                   b"initialize0", b"hook0"))
        self.write_runtime()
        self.metadata = self.apk.with_name("update.json")

    def write_runtime(self, missing=None, native=None):
        with zipfile.ZipFile(self.apk, "w") as archive:
            for name, data in (("libtmessages.49.so", self.native if native is None else native),
                               ("libshadowhook.so", b"shadowhook"), ("libc++_shared.so", b"STL")):
                if name != missing:
                    archive.writestr("lib/arm64-v8a/" + name, data)

    def test_rejects_additional_abi_before_publishing_metadata(self):
        with zipfile.ZipFile(self.apk, 'a') as archive:
            archive.writestr('lib/armeabi-v7a/libtmessages.49.so', self.native)
        with patch('verify_apk.android_tool', return_value='apkanalyzer'), \
                patch('verify_apk.subprocess.run', return_value=subprocess.CompletedProcess(
                    [], 0, stdout=channel_manifest('beta'))), \
                redirect_stderr(io.StringIO()) as errors, self.assertRaises(SystemExit):
            main(self.arguments('beta'))
        self.assertIn('Unexpected native architectures', errors.getvalue())
        self.assertFalse(self.metadata.exists())

    def test_rejects_missing_hook_runtime_before_publishing_metadata(self):
        for missing in ("libtmessages.49.so", "libshadowhook.so", "libc++_shared.so", "registration"):
            with self.subTest(missing=missing):
                self.write_runtime(missing, native=b"Telegram without hook runtime" if missing == "registration" else None)
                with patch("verify_apk.android_tool", return_value="apkanalyzer"), \
                        patch("verify_apk.subprocess.run", return_value=subprocess.CompletedProcess(
                            [], 0, stdout=channel_manifest("beta"))), \
                        redirect_stderr(io.StringIO()), self.assertRaises(SystemExit):
                    main(self.arguments("beta"))
                self.assertFalse(self.metadata.exists())

    def arguments(self, channel):
        return [str(self.apk), "--metadata", str(self.metadata), "--channel", channel,
                "--tag", f"{channel}-10", "--expected-version-code", "74179",
                "--expected-signer-sha256", "a" * 64]

    def test_generates_metadata_from_apk_bytes_and_verified_signer_per_channel(self):
        for channel in CHANNELS:
            with self.subTest(channel=channel):
                responses = [subprocess.CompletedProcess([], 0, stdout=channel_manifest(channel)),
                             subprocess.CompletedProcess([], 0, stdout="Signer #1 certificate SHA-256 digest: " + "a" * 64)]
                with patch("verify_apk.android_tool", side_effect=lambda name: name), \
                        patch("verify_apk.subprocess.run", side_effect=responses) as run, redirect_stdout(io.StringIO()):
                    main(self.arguments(channel))
                self.assertEqual(json.loads(self.metadata.read_text()), channel_metadata(
                    channel, digest=hashlib.sha256(self.apk.read_bytes()).hexdigest(), size=self.apk.stat().st_size))
                self.assertEqual(run.call_args_list[1].args[0],
                                 ["apksigner", "verify", "--verbose", "--print-certs", str(self.apk)])
                self.assertTrue(run.call_args_list[1].kwargs["check"])

    def test_requires_expected_signer_for_channel_metadata(self):
        with redirect_stderr(io.StringIO()), self.assertRaises(SystemExit) as error:
            main(self.arguments("release")[:-2])
        self.assertEqual(error.exception.code, 2)
        self.assertFalse(self.metadata.exists())

    def test_rejects_bad_signatures_before_writing_metadata(self):
        for failure in (subprocess.CompletedProcess([], 0, stdout="Signer #1 certificate SHA-256 digest: " + "b" * 64),
                        subprocess.CalledProcessError(1, "apksigner")):
            with self.subTest(failure=failure):
                responses = [subprocess.CompletedProcess([], 0, stdout=channel_manifest("release")), failure]
                with patch("verify_apk.android_tool", side_effect=lambda name: name), \
                        patch("verify_apk.subprocess.run", side_effect=responses), \
                        redirect_stderr(io.StringIO()), self.assertRaises(SystemExit):
                    main(self.arguments("release"))
                self.assertFalse(self.metadata.exists())

    def test_legacy_cli_does_not_require_new_signer_argument(self):
        args = [str(self.apk), "--metadata", str(self.metadata), "--tag", "build-10", "--expected-version-code", "74179"]
        with patch("verify_apk.android_tool", return_value="apkanalyzer"), \
                patch("verify_apk.subprocess.run", return_value=subprocess.CompletedProcess([], 0, stdout=channel_manifest("beta"))) as run, \
                redirect_stdout(io.StringIO()):
            main(args)
        self.assertEqual(run.call_count, 1)
        self.assertNotIn("channel", json.loads(self.metadata.read_text()))


def workflow_script(step):
    """Extract a literal run block so tests execute the actual publishing script."""
    workflow = (ROOT / ".github/workflows/android.yml").read_text()
    block = workflow.split(f"      - name: {step}\n", 1)[1].split("\n      - name:", 1)[0]
    script = block.split("        run: |\n", 1)[1]
    return "\n".join(line[10:] if line else "" for line in script.splitlines())


class WorkflowChannelsTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory(prefix="update-channels-")
        self.addCleanup(self.temporary.cleanup)
        self.directory = Path(self.temporary.name)
        self.bin = self.directory / "bin"
        self.bin.mkdir()
        self.state = self.directory / "github.json"
        self.state.write_text(json.dumps({"latest": "build-9", "releases": {
            "build-9": {"assets": {"yopgram.apk": "old APK", "update.json": "legacy metadata"}, "prerelease": False},
        }, "calls": []}))
        self.env = {**os.environ, "PATH": str(self.bin) + os.pathsep + os.environ["PATH"],
                    "GH_STATE": str(self.state), "GITHUB_REPOSITORY": "mcchopik/yopgram", "GITHUB_SHA": "abc123"}
        keytool = self.bin / "keytool"
        keytool.write_text(f"#!{sys.executable}\nimport sys\nsys.stdout.buffer.write(b'original signing certificate')\n")
        keytool.chmod(0o755)
        gh = self.bin / "gh"
        gh.write_text(f"#!{sys.executable}\n" + '''import json
import os
from pathlib import Path
import sys

path = Path(os.environ["GH_STATE"])
state = json.loads(path.read_text())
args = sys.argv[1:]
state["calls"].append(args)
operation, tag = args[1:3]
releases = state["releases"]
status = 0
try:
    if operation == "view":
        status = 0 if tag in releases else 1
        if status == 0 and "--json" in args and "--jq" in args:
            query = args[args.index("--jq") + 1]
            asset = query.split('"')[1]
            print("true" if asset in releases[tag]["assets"] else "false")
    elif operation == "create":
        if tag in releases:
            raise ValueError("Release already exists")
        files = []
        for arg in args[3:]:
            if arg.startswith("--"):
                break
            files.append(Path(arg))
        releases[tag] = {"assets": {file.name: file.read_text() for file in files},
                         "prerelease": "--prerelease" in args}
        if "--latest=false" not in args and "--prerelease" not in args:
            state["latest"] = tag
    elif operation == "download":
        asset = args[args.index("--pattern") + 1]
        destination = Path(args[args.index("--dir") + 1]) / asset
        destination.write_text(releases[tag]["assets"][asset])
    elif operation == "edit" and "--latest" in args:
        if releases[tag]["prerelease"]:
            raise ValueError("A prerelease cannot be latest")
        state["latest"] = tag
    elif operation == "upload":
        file = Path(args[3])
        releases[tag]["assets"][file.name] = file.read_text()
    else:
        raise ValueError(f"Unexpected gh command: {args}")
finally:
    path.write_text(json.dumps(state))
sys.exit(status)
''')
        gh.chmod(0o755)

    def publish(self, channel, run=10, digest="a" * 64):
        metadata = channel_metadata(channel, run, digest=digest)
        (self.directory / "yopgram.apk").write_text("APK " + digest)
        (self.directory / f"update-{channel}.json").write_text(json.dumps(metadata))
        if channel == "release":
            (self.directory / "update.json").write_text(json.dumps(metadata))
        result = subprocess.run(["bash", "-euo", "pipefail", "-c", workflow_script("Publish app update")],
                                cwd=self.directory, env={**self.env, "CHANNEL": channel, "TAG": f"{channel}-{run}",
                                                         "APK": "yopgram.apk", "GITHUB_RUN_NUMBER": str(run)},
                                capture_output=True, text=True, timeout=20)
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        return json.loads(self.state.read_text())

    def test_configures_channel_versions_paths_and_original_signing_key(self):
        for channel in CHANNELS:
            with self.subTest(channel=channel):
                output = self.directory / f"{channel}-outputs"
                result = subprocess.run(["bash", "-euo", "pipefail", "-c", workflow_script("Configure update channel")],
                                        cwd=ROOT, env={**self.env, "CHANNEL": channel, "GITHUB_RUN_NUMBER": "10", "GITHUB_OUTPUT": str(output)},
                                        capture_output=True, text=True, timeout=20)
                self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
                values = dict(line.split("=", 1) for line in output.read_text().splitlines())
                self.assertEqual(values["tag"], f"{channel}-10")
                self.assertEqual(values["apk_version_code"], "74179")
                self.assertEqual(values["version_name"], channel_metadata(channel)["versionName"])
                self.assertEqual(values["signer_sha256"], hashlib.sha256(b"original signing certificate").hexdigest())
                variant = "fullAfatRelease" if channel == "release" else "fullAfatDebug"
                self.assertEqual(values["apk"], f"extera/TMessagesProj/build/ci-apk/{variant}/yopgram.apk")

    def test_push_and_manual_defaults_build_beta_without_alpha_channel(self):
        workflow = (ROOT / ".github/workflows/android.yml").read_text()
        self.assertIn("default: beta", workflow)
        self.assertIn("inputs.channel || 'beta'", workflow)
        self.assertIn("Build Beta for ARM devices", workflow)
        self.assertNotIn("          - alpha\n", workflow)
        with self.assertRaisesRegex(ValueError, "update channel"):
            channel_metadata("alpha")

    def test_channels_keep_separate_feeds_and_only_release_becomes_global_latest(self):
        for channel, run in (("beta", 10), ("release", 11), ("beta", 12), ("beta", 13), ("beta", 14)):
            with self.subTest(channel=channel, run=run):
                state = self.publish(channel, run)
                self.assertEqual(state["latest"], "release-11" if run >= 11 else "build-9")
                numbered = state["releases"][f"{channel}-{run}"]
                self.assertEqual(numbered["prerelease"], channel != "release")
                metadata_name = f"update-{channel}.json"
                pointer = state["releases"][f"{channel}-latest"]
                self.assertTrue(pointer["prerelease"])
                self.assertEqual(json.loads(pointer["assets"][metadata_name]), channel_metadata(channel, run))
                self.assertEqual(pointer["assets"][metadata_name], numbered["assets"][metadata_name])
                self.assertEqual("update.json" in numbered["assets"], channel == "release")
                if channel == "release":
                    self.assertEqual(numbered["assets"]["update.json"], numbered["assets"][metadata_name])
        self.assertEqual(state["releases"]["build-9"]["assets"], {"yopgram.apk": "old APK", "update.json": "legacy metadata"})

    def test_old_reruns_cannot_downgrade_channel_or_global_latest(self):
        self.publish("release", 10)
        state = self.publish("release", 12)
        old_release = state["releases"]["release-10"]
        state = self.publish("release", 10, digest="b" * 64)
        self.assertEqual(state["releases"]["release-10"], old_release)
        pointer = state["releases"]["release-latest"]["assets"]["update-release.json"]
        self.assertEqual(json.loads(pointer)["versionCode"], 74199)
        self.assertEqual(state["latest"], "release-12")
        self.assertFalse(any(call[1] == "delete" for call in state["calls"]))

    def test_rerun_reuses_published_metadata_after_partial_publication(self):
        state = self.publish("release")
        original = state["releases"]["release-10"]
        del state["releases"]["release-latest"]
        self.state.write_text(json.dumps(state))
        state = self.publish("release", digest="b" * 64)
        self.assertEqual(state["releases"]["release-10"], original)
        pointer = json.loads(state["releases"]["release-latest"]["assets"]["update-release.json"])
        self.assertEqual(pointer["sha256"], "a" * 64)

    def test_rerun_recovers_existing_latest_release_without_metadata(self):
        state = self.publish("beta")
        original = state["releases"]["beta-10"]
        state["releases"]["beta-latest"]["assets"].clear()
        self.state.write_text(json.dumps(state))
        state = self.publish("beta", digest="b" * 64)
        self.assertEqual(state["releases"]["beta-10"], original)
        pointer = json.loads(state["releases"]["beta-latest"]["assets"]["update-beta.json"])
        self.assertEqual(pointer["sha256"], "a" * 64)


if __name__ == "__main__":
    unittest.main()
