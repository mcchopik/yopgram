"""Exercise APK plugin-runtime and minimized host API verification with fixtures."""

import io
from pathlib import Path
import subprocess
import tempfile
import unittest
import zipfile
from unittest.mock import patch

from verify_plugin_api import HOST_API, PYTHON_MODULES, verify_class_api, verify_python_modules


ROOT = Path(__file__).resolve().parents[1]


class PluginApkFixtureTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory(prefix="plugin-api-", dir=ROOT / "tools")
        self.addCleanup(self.temporary.cleanup)
        self.apk = Path(self.temporary.name) / "fixture.apk"

    def write_apk(self, missing=None):
        python_assets = io.BytesIO()
        with zipfile.ZipFile(python_assets, "w") as modules:
            for module in PYTHON_MODULES:
                if module != missing:
                    modules.writestr(module + ".py", b"# packaged module fixture\n")
        with zipfile.ZipFile(self.apk, "w") as apk:
            apk.writestr("assets/chaquopy/app.zip", python_assets.getvalue())

    def test_accepts_all_required_sdk_modules_in_nested_chaquopy_archive(self):
        self.write_apk()
        verify_python_modules(self.apk)

    def test_rejects_a_missing_bundled_dependency(self):
        self.write_apk(missing="PIL/Image")
        with self.assertRaisesRegex(ValueError, r"module is missing from APK: PIL/Image"):
            verify_python_modules(self.apk)

    def test_checks_expected_declaration_kinds_for_each_host_class(self):
        for class_name, members in HOST_API.items():
            declarations = [f".method public {member}()V" for member in members.get("methods", ())]
            declarations.extend(f".field public {member}:Ljava/lang/Object;"
                                for member in members.get("fields", ()))
            with self.subTest(class_name=class_name), patch(
                    "verify_plugin_api.subprocess.run",
                    return_value=subprocess.CompletedProcess([], 0, stdout="\n".join(declarations))):
                verify_class_api(self.apk, "apkanalyzer", class_name, **members)

    def test_rejects_a_renamed_method_even_when_its_old_name_is_a_suffix(self):
        renamed = ".method public renamed$playMessage(Lorg/telegram/messenger/MessageObject;)Z"
        with patch("verify_plugin_api.subprocess.run",
                   return_value=subprocess.CompletedProcess([], 0, stdout=renamed)):
            with self.assertRaisesRegex(ValueError, r"method was renamed.*MediaController\.playMessage"):
                verify_class_api(self.apk, "apkanalyzer", "org.telegram.messenger.MediaController",
                                 methods=("playMessage",))

    def test_does_not_accept_a_field_as_a_surviving_method(self):
        field_only = ".field public playMessage:Ljava/lang/String;"
        with patch("verify_plugin_api.subprocess.run",
                   return_value=subprocess.CompletedProcess([], 0, stdout=field_only)):
            with self.assertRaisesRegex(ValueError, "method was renamed"):
                verify_class_api(self.apk, "apkanalyzer", "org.telegram.messenger.MediaController",
                                 methods=("playMessage",))

    def test_reports_when_the_final_apk_does_not_contain_a_host_class(self):
        failure = subprocess.CalledProcessError(1, "apkanalyzer", stderr="Class not found")
        with patch("verify_plugin_api.subprocess.run", side_effect=failure):
            with self.assertRaisesRegex(ValueError, "Could not inspect plugin API class"):
                verify_class_api(self.apk, "apkanalyzer", "org.telegram.messenger.MediaController",
                                 methods=("playMessage",))


if __name__ == "__main__":
    unittest.main()
