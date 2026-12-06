import unittest

from verify_apk import update_manifest, verify_manifest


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


if __name__ == "__main__":
    unittest.main()
