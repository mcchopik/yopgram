# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 Yopgram contributors. See ../NOTICE.md.
"""Compile the isolated library and app sources against the real Chaquopy 17.2 Java API.

This is a compile check, not an Android device or Gradle packaging test. Downloads only the
33 KiB Java API jar from Maven Central, verifies its published SHA-256, and uses temporary files.
"""

import argparse
import hashlib
import os
from pathlib import Path
import subprocess
import tempfile
import urllib.request


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--javac", default="javac")
    parser.add_argument("--android-jar", type=Path, required=True)
    options = parser.parse_args()
    repo = Path(__file__).resolve().parents[6]
    relative = Path("src/main/java/org/telegram/messenger/plugins/extera")
    with tempfile.TemporaryDirectory(prefix="yopgram-extera-java-") as directory:
        temporary = Path(directory)
        jar = temporary / "chaquopy.jar"
        url = ("https://repo.maven.apache.org/maven2/com/chaquo/python/runtime/"
               "chaquopy_java/17.2.0/chaquopy_java-17.2.0.jar")
        with urllib.request.urlopen(url, timeout=30) as response:
            data = response.read(1024 * 1024)
        expected = "9cf6f66ba74f89e334f9da3ffade49cfd3f48ed06030557299087216d7054c35"
        if hashlib.sha256(data).hexdigest() != expected:
            raise RuntimeError("Chaquopy API jar checksum mismatch")
        jar.write_bytes(data)
        classes = temporary / "classes"
        classes.mkdir()
        common = [options.javac, "-encoding", "UTF-8", "-source", "17", "-target", "17",
                  "-Xlint:unchecked", "-d", str(classes)]
        # Compile the library first, with no app classes or Chaquopy on its classpath.
        library = sorted((repo / "TMessagesProj" / relative).glob("*.java"))
        subprocess.run(common + ["-cp", str(options.android_jar)] + list(map(str, library)), check=True)
        app = sorted((repo / "TMessagesProj_App" / relative).glob("*.java"))
        classpath = os.pathsep.join(map(str, [options.android_jar, jar, classes]))
        subprocess.run(common + ["-cp", classpath] + list(map(str, app)), check=True)
        print(f"Compiled {len(library)} library and {len(app)} app Java sources against Chaquopy 17.2.0")


if __name__ == "__main__":
    main()
