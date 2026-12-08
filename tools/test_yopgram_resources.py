from pathlib import Path
import re
import struct
import unittest
import xml.etree.ElementTree as ET


ROOT = Path(__file__).resolve().parent.parent
RES = ROOT / "TMessagesProj/src/main/res"


class YopgramResourcesTest(unittest.TestCase):
    def test_yopgram_strings_exist_in_every_bundled_language(self):
        source_root = ROOT / "TMessagesProj/src/main/java/org/telegram"
        sources = [
            source_root / "ui/YopgramSettingsActivity.java",
            source_root / "ui/YopgramPluginsFragment.java",
            source_root / "messenger/YopgramUpdater.java",
            ROOT / "TMessagesProj_App/src/main/java/org/telegram/ui/YopgramPluginsActivity.java",
        ]
        required = set()
        for source in sources:
            required.update(re.findall(r"R\.string\.(Yopgram\w+)", source.read_text(encoding="utf-8")))
        self.assertTrue(required)
        for path in sorted(RES.glob("values*/strings.xml")):
            directory = path.parent.name
            definitions = [item for resource in path.parent.glob("*.xml")
                           for item in ET.parse(resource).getroot().findall("string")]
            names = [item.get("name") for item in definitions]
            for name in required:
                with self.subTest(language=directory, name=name):
                    self.assertEqual(names.count(name), 1)
                    value = next(item for item in definitions if item.get("name") == name)
                    self.assertTrue("".join(value.itertext()).strip())

    def test_app_name_is_consistent_in_all_languages(self):
        for path in RES.glob("values*/strings.xml"):
            with self.subTest(language=path.parent.name):
                self.assertEqual(ET.parse(path).getroot().find("string[@name='AppName']").text, "Yopgram")

    def test_imported_plugin_strings_are_resolved(self):
        names = {item.get("name") for path in (RES / "values").glob("*.xml")
                 for item in ET.parse(path).getroot()}
        sources = list((ROOT / "third_party/exteraGram/java").rglob("*"))
        sources += list((ROOT / "TMessagesProj_App/src/main/java/com/exteragram").rglob("*"))
        sources.append(ROOT / "TMessagesProj/src/main/java/org/telegram/ui/YopgramPluginsFragment.java")
        for path in sources:
            if path.suffix in {".kt", ".java"}:
                for name in re.findall(r"R\.string\.(\w+)", path.read_text()):
                    with self.subTest(source=str(path), resource=name):
                        self.assertIn(name, names)

    def test_custom_value_files_feed_the_bundled_localizations(self):
        app_plugin = (ROOT / "buildSrc/src/main/kotlin/org/telegram/plugin/TelegramBuildAppPlugin.kt").read_text(encoding="utf-8")
        includes = set(re.findall(r'include\("([^"]+)"\)', app_plugin))
        self.assertIn("*.xml", includes)
        self.assertIn("values-*/*.xml", includes)
        for language_dir in RES.glob("values-*"):
            for name in ("extera_plugins.xml", "yopgram_community.xml"):
                path = language_dir / name
                if path.exists():
                    self.assertTrue(ET.parse(path).getroot().findall("string"), str(path))

    def test_removed_alpha_and_local_badge_visibility_options_are_not_exposed(self):
        for path in RES.glob("values*/strings.xml"):
            with self.subTest(language=path.parent.name):
                document = ET.parse(path).getroot()
                names = {item.get("name") for item in document.findall("string")}
                self.assertNotIn("YopgramUpdateAlpha", names)
                self.assertNotIn("YopgramBadgeDisplay", names)
                self.assertNotIn("YopgramBadgeDisplayInfo", names)

    def test_telegram_product_names_remain_native_while_app_brand_stays_yopgram(self):
        english = ET.parse(RES / "values/strings.xml").getroot()
        self.assertEqual(english.find("string[@name='AppName']").text, "Yopgram")
        self.assertEqual(english.find("string[@name='TelegramPremium']").text, "Telegram Premium")
        self.assertEqual(english.find("string[@name='TelegramBusiness']").text, "Telegram Business")
        self.assertEqual(english.find("string[@name='YopgramSettings']").text, "Yopgram")
        locale_controller = (ROOT / "TMessagesProj/src/main/java/org/telegram/messenger/LocaleController.java").read_text(encoding="utf-8")
        self.assertNotIn("YopgramBranding.replace(value)", locale_controller)

    def test_updater_cache_is_available_to_file_provider(self):
        document = ET.parse(RES / "xml/provider_paths.xml")
        paths = [item.get("path") for item in document.getroot().findall("cache-path")
                 if item.get("name") == "yopgram_updates"]
        self.assertEqual(paths, ["yopgram-updates/"])

    def test_dark_yopgram_icon_exists_for_legacy_android_densities(self):
        sizes = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}
        for density, size in sizes.items():
            for name in ("ic_launcher.png", "ic_launcher_round.png", "icon_4_launcher.png", "icon_4_launcher_round.png"):
                with self.subTest(density=density, name=name):
                    content = (RES / f"mipmap-{density}" / name).read_bytes()
                    self.assertEqual(content[:8], b"\x89PNG\r\n\x1a\n")
                    self.assertEqual(struct.unpack(">II", content[16:24]), (size, size))


if __name__ == "__main__":
    unittest.main()
