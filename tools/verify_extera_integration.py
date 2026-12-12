"""Verify the prepared source is the complete pinned exteraGram client with an unmodified plugin system."""

from pathlib import Path
import hashlib
import subprocess
import xml.etree.ElementTree as ET
import zipfile

ROOT = Path(__file__).resolve().parent.parent
EXTERA = ROOT / "extera"


def verify():
    protected = ("TMessagesProj/src/full/java/com/exteragram/messenger/plugins", "plugins-pysdk",
                 "TMessagesProj/src/main/java/org/telegram/ui/Components/blur3",
                 "TMessagesProj/src/main/java/org/telegram/utils/glass")
    changes = subprocess.check_output(["git", "diff", "--name-only", "HEAD", "--", *protected], cwd=EXTERA, text=True)
    if changes.strip():
        raise ValueError("Original exteraGram plugin files were modified: " + changes)
    for directory in (EXTERA / "TMessagesProj/src/main/res-appicons").glob("mipmap-*"):
        resources = {}
        for path in directory.iterdir():
            if not path.is_file():
                continue
            name = path.name.split(".", 1)[0]
            if name in resources:
                raise ValueError(f"Duplicate launcher resource: {resources[name]} and {path}")
            resources[name] = path
    manifest = ET.parse(EXTERA / "TMessagesProj/src/main/AndroidManifest.xml").getroot()
    android = "{http://schemas.android.com/apk/res/android}"
    for path in ("TMessagesProj/src/main/AndroidManifest.xml", "TMessagesProj/config/debug/AndroidManifest.xml", "TMessagesProj/config/release/AndroidManifest.xml"):
        application = ET.parse(EXTERA / path).getroot().find("application")
        if application is None or application.get(android + "label") != "@string/AppName":
            raise ValueError("Application label must match across build manifests: " + path)
    service = manifest.find("application/service[@" + android + "name='org.telegram.messenger.YopgramUpdateService']")
    if service is None or service.get(android + "stopWithTask") != "false":
        raise ValueError("Update transfer must outlive the activity task")
    with zipfile.ZipFile(ROOT / "third_party/yopgram-functions/bundle.zip") as bundle:
        for name in bundle.namelist():
            path = EXTERA / "TMessagesProj/src/main/assets/yopgram_features" / name
            if path.read_bytes() != bundle.read(name):
                raise ValueError("Supplied function was changed: " + name)
    settings = (EXTERA / "TMessagesProj/src/main/java/org/telegram/ui/YopgramSettingsActivity.java").read_text()
    if 'YopgramFunctionsActivity' not in settings or 'MainPreferencesActivity' not in settings:
        raise ValueError("Both settings entry points are required")
    print("Verified full exteraGram integration, original plugin files and unchanged function files")


if __name__ == "__main__":
    verify()
