#!/usr/bin/env python3
"""Import the pinned exteraGram plugin sources, SDK and hook artifacts from a checkout.

Run once for a new import. Existing files are deliberately never overwritten, so Yopgram's
host adaptations remain reviewable against the recorded upstream paths and SHA-256 hashes.
"""

import argparse
import hashlib
import json
from pathlib import Path
import subprocess

REVISION = "b4d852f48f2734a0bee1a74a0939be621612262a"
ROOT = Path(__file__).resolve().parents[1]
DEST = ROOT / "third_party/exteraGram"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("checkout", type=Path)
    args = parser.parse_args()
    checkout = args.checkout.resolve()
    revision = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=checkout, text=True).strip()
    if revision != REVISION:
        parser.error(f"Expected upstream {REVISION}, got {revision}")
    files = []
    native = checkout / "TMessagesProj/src/full/java/com/exteragram/messenger/plugins"
    for name in ("Plugin.kt", "PluginsConstants.kt", "PluginsController.kt", "PythonPluginsEngine.kt",
                 "utils/ClassProxy.java", "utils/PyObjectUtils.kt", "utils/MenuContextBuilder.kt",
                 "utils/PluginsWatchdog.kt", "pip/PipController.kt", "ui/components/PluginsMenuWrapper.kt"):
        files.append((native / name, DEST / "java/com/exteragram/messenger/plugins" / name))
    for directory in ("models", "hooks", "xposed"):
        for source in (native / directory).rglob("*.kt"):
            files.append((source, DEST / "java/com/exteragram/messenger/plugins" / source.relative_to(native)))
    source = checkout / "TMessagesProj/src/main/java/com/exteragram/messenger/utils/AppUtils.java"
    files.append((source, DEST / "java/com/exteragram/messenger/utils/AppUtils.java"))
    python = checkout / "plugins-pysdk/src"
    for source in python.rglob("*.py"):
        if "elyxcore" not in source.parts:
            files.append((source, DEST / "python" / source.relative_to(python)))
    tests = checkout / "plugins-pysdk/tests"
    for name in ("test_metadata_parser.py", "test_dev_server.py", "stubs.py"):
        files.append((tests / name, DEST / "tests" / name))
    maven = checkout / "Tools/maven/com/exteragram"
    for source in maven.rglob("*"):
        if source.is_file():
            files.append((source, DEST / "maven/com/exteragram" / source.relative_to(maven)))
    for name in ("LICENSE", "ADDITIONAL_TERMS.md"):
        files.append((checkout / name, DEST / name))
    manifest = {}
    for source, destination in sorted(files):
        content = source.read_bytes()
        manifest[str(destination.relative_to(DEST))] = {
            "source": str(source.relative_to(checkout)),
            "sha256": hashlib.sha256(content).hexdigest(),
        }
        destination.parent.mkdir(parents=True, exist_ok=True)
        if not destination.exists():
            destination.write_bytes(content)
    (DEST / "UPSTREAM.json").write_text(json.dumps({
        "repository": "https://github.com/exteraSquad/exteraGram",
        "revision": REVISION,
        "files": manifest,
    }, indent=2) + "\n")
    print(f"Imported {len(files)} upstream files at {REVISION}")


if __name__ == "__main__":
    main()
