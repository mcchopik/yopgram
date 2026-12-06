from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest


ROOT = Path(__file__).resolve().parent.parent


class BrandingTest(unittest.TestCase):
    @unittest.skipUnless(shutil.which("javac") and shutil.which("java"), "Java JDK required")
    def test_names_change_without_breaking_links_or_placeholders(self):
        with tempfile.TemporaryDirectory(prefix="yopgram-branding-") as output:
            subprocess.run([
                "javac", "-encoding", "UTF-8", "--release", "17", "-d", output,
                str(ROOT / "TMessagesProj/src/main/java/org/telegram/messenger/YopgramBranding.java"),
                str(ROOT / "tools/java/YopgramBrandingTest.java"),
            ], check=True, capture_output=True, text=True)
            subprocess.run(["java", "-cp", output, "YopgramBrandingTest"],
                           check=True, capture_output=True, text=True)
