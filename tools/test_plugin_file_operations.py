"""Compile and exercise the actual Java file helper with repo-local test artifacts."""

import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest


ROOT = Path(__file__).resolve().parents[1]
JAVAC = shutil.which("javac")
JAVA = shutil.which("java")


@unittest.skipUnless(JAVAC and JAVA, "JDK unavailable in PATH (requires javac and java)")
class PluginFileOperationsTest(unittest.TestCase):
    def test_production_hashing_and_zip_extraction(self):
        sources = [
            ROOT / "TMessagesProj_App/src/main/java/org/telegram/messenger/plugins/extera/YopgramFileOperations.java",
            ROOT / "tools/java/YopgramFileOperationsTest.java",
        ]
        with tempfile.TemporaryDirectory(prefix="plugin-file-operations-", dir=ROOT / "tools") as directory:
            environment = os.environ.copy()
            environment.update(TMPDIR=directory, TMP=directory, TEMP=directory)
            subprocess.run(
                [JAVAC, "-J-XX:-UsePerfData", f"-J-Djava.io.tmpdir={directory}",
                 "-encoding", "UTF-8", "--release", "17", "-proc:none", "-implicit:none",
                 "-d", directory, *map(str, sources)],
                cwd=ROOT, env=environment, check=True, timeout=60,
            )
            subprocess.run(
                [JAVA, "-XX:-UsePerfData", f"-Djava.io.tmpdir={directory}", "-ea", "-cp", directory,
                 "org.telegram.messenger.plugins.extera.YopgramFileOperationsTest", directory],
                cwd=ROOT, env=environment, check=True, timeout=30,
            )


if __name__ == "__main__":
    unittest.main()
