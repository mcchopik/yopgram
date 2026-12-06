import unittest

from verify_apk import verify_manifest


class VerifyApkTest(unittest.TestCase):
    def manifest(self, attributes=""):
        return (
            '<manifest xmlns:android="http://schemas.android.com/apk/res/android" '
            'package="org.telegram.messenger.beta" android:versionName="13.4.4">'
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


if __name__ == "__main__":
    unittest.main()
