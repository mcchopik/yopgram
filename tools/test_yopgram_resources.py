from pathlib import Path
import re
import unittest
import xml.etree.ElementTree as ET


ROOT = Path(__file__).resolve().parent.parent
RES = ROOT / "TMessagesProj/src/main/res"


class YopgramResourcesTest(unittest.TestCase):
    def test_yopgram_strings_exist_in_both_languages(self):
        source_root = ROOT / "TMessagesProj/src/main/java/org/telegram"
        sources = [
            source_root / "ui/YopgramSettingsActivity.java",
            source_root / "messenger/YopgramUpdater.java",
        ]
        required = set()
        for source in sources:
            required.update(re.findall(r"R\.string\.(Yopgram\w+)", source.read_text(encoding="utf-8")))
        self.assertTrue(required)
        for directory in ("values", "values-ru"):
            document = ET.parse(RES / directory / "strings.xml")
            names = [item.get("name") for item in document.getroot().findall("string")]
            for name in required:
                with self.subTest(language=directory, name=name):
                    self.assertEqual(names.count(name), 1)

    def test_updater_cache_is_available_to_file_provider(self):
        document = ET.parse(RES / "xml/provider_paths.xml")
        paths = [item.get("path") for item in document.getroot().findall("cache-path")
                 if item.get("name") == "yopgram_updates"]
        self.assertEqual(paths, ["yopgram-updates/"])


if __name__ == "__main__":
    unittest.main()
