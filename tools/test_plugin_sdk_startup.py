"""Exercise SDK startup with host stubs while requiring the actual bundled Elyx import."""

import importlib.util
from pathlib import Path
import sys
from types import ModuleType, SimpleNamespace
import unittest
from unittest.mock import patch


ROOT = Path(__file__).resolve().parents[1]
SDK = ROOT / "third_party/exteraGram/python"


def module(name, **attributes):
    result = ModuleType(name)
    result.__dict__.update(attributes)
    return result


class SdkStartupTest(unittest.TestCase):
    def test_sdk_starts_stops_and_retries_with_the_bundled_archive_engine(self):
        events = []
        controller = SimpleNamespace(handlesSdkCleanup=True)
        build = SimpleNamespace(BUILD_VERSION=70000)
        api_names = ("Asset", "AssetNotFoundException", "Assets", "AssetsDirNotFoundException")
        replacements = {
            "com": module("com"),
            "com.exteragram": module("com.exteragram"),
            "com.exteragram.messenger": module("com.exteragram.messenger", ExteraConfig=SimpleNamespace(pluginsSafeMode=False)),
            "com.exteragram.messenger.plugins": module("com.exteragram.messenger.plugins", PluginsController=controller),
            "com.exteragram.messenger.utils": module("com.exteragram.messenger.utils", AppUtils=SimpleNamespace(log=lambda text: events.append(text))),
            "org": module("org"),
            "org.telegram": module("org.telegram"),
            "org.telegram.messenger": module("org.telegram.messenger", BuildVars=build, Utilities=SimpleNamespace(
                Callback=object, Callback2=object, Callback3=object, CallbackReturn=object)),
            "android": module("android"),
            "android.view": module("android.view", View=SimpleNamespace(OnClickListener=object)),
            "java": module("java"),
            "java.lang": module("java.lang", Runnable=object),
            "elyxcore.assets": module("elyxcore.assets", **{name: object for name in api_names}),
            "elyxcore.localization": module("elyxcore.localization", Strings=dict),
            "elyxcore.settings": module("elyxcore.settings", SettingsController=dict),
            "elyxcore.utils": module("elyxcore.utils", LazyDict=dict, gen=lambda *args: object,
                gen2=lambda *args: object, mvel_execute=lambda *args: None),
            "elyxcore._engine": module("elyxcore._engine", _setup=lambda: events.append("setup"), _stop=lambda: events.append("stop")),
            "extera_utils": module("extera_utils"),
            "extera_utils.lifecycle": module("extera_utils.lifecycle", stop_all=lambda: None),
            "file_utils": module("file_utils", FilesController=SimpleNamespace(_stop=lambda: None)),
            "intents": module("intents", IntentsManager=SimpleNamespace(_stop=lambda: None)),
        }
        spec = importlib.util.spec_from_file_location("sdk_startup_test", SDK / "_sdk_version.py")
        sdk = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(sdk)
        with patch.dict(sys.modules, replacements), patch.object(sys, "path", [str(SDK), *sys.path]):
            sys.modules.pop("elyxcore", None)
            self.assertTrue(sdk.__start__(), sdk.__startup_error__)
            self.assertTrue(sdk.SafeModeImporter.I)
            self.assertEqual(events, ["setup"])
            sdk.__stop__()
            self.assertFalse(sdk.SafeModeImporter.I)
            self.assertEqual(events, ["setup", "stop"])
            self.assertTrue(sdk.__start__(), sdk.__startup_error__)
            self.assertEqual(events, ["setup", "stop", "setup"])
            sdk.__stop__()

    def test_failed_startup_cleans_resources_and_can_retry(self):
        events = []
        spec = importlib.util.spec_from_file_location("sdk_failed_startup_test", SDK / "_sdk_version.py")
        sdk = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(sdk)

        def fail():
            sdk.SafeModeImporter._hooks = [SimpleNamespace(unhook=lambda: events.append("unhook"))]
            raise RuntimeError("initialization interrupted")

        replacements = {
            "com.exteragram.messenger": module("com.exteragram.messenger", ExteraConfig=SimpleNamespace(pluginsSafeMode=False)),
            "org.telegram.messenger": module("org.telegram.messenger", BuildVars=SimpleNamespace(BUILD_VERSION=70000)),
            "com.exteragram.messenger.utils": module("com.exteragram.messenger.utils", AppUtils=SimpleNamespace(log=lambda value: None)),
            "elyxcore": module("elyxcore", _setup=fail),
            "elyxcore._engine": module("elyxcore._engine", _stop=lambda: events.append("stop")),
        }
        with patch.dict(sys.modules, replacements), patch.object(sdk, "setup_hooks", lambda: None):
            self.assertFalse(sdk.__start__())
            self.assertIn("initialization interrupted", sdk.__startup_error__)
            self.assertFalse(sdk.SafeModeImporter.I)
            self.assertEqual(events, ["unhook", "stop"])
            replacements["elyxcore"]._setup = lambda: events.append("retry")
            self.assertTrue(sdk.__start__(), sdk.__startup_error__)
            self.assertEqual(events, ["unhook", "stop", "retry"])
            sdk.__stop__()


class ArchiveEngineStartupTest(unittest.TestCase):
    def test_engine_is_registered_before_sdk_start_returns_and_rolls_back_failures(self):
        registry = {}
        order = []
        current = SimpleNamespace(inited=False, java=object())
        current.init = lambda *args: setattr(current, "inited", True)
        current.shutdown = lambda *args: order.append("shutdown")
        current.checkDevServer = lambda: order.append("server")
        engines = SimpleNamespace(put=lambda key, value: registry.update({key: value}),
                                  remove=lambda key: registry.pop(key, None))
        replacements = {
            "android_utils": module("android_utils", log=lambda text: None),
            "com.exteragram.messenger.plugins": module("com.exteragram.messenger.plugins",
                PluginsController=SimpleNamespace(getEngines=lambda: engines)),
            "elyxcore._dev_server": module("elyxcore._dev_server", ElyxDevServer=SimpleNamespace(teardown=lambda: None)),
            "elyxcore._importer": module("elyxcore._importer", setup=lambda: order.append("importer"),
                                         stop=lambda: order.append("importer stopped")),
            "elyxcore._plugin_engine": module("elyxcore._plugin_engine",
                ElyxEngine=SimpleNamespace(ID="elyx-py", new_instance=lambda: current)),
        }
        spec = importlib.util.spec_from_file_location("archive_engine_start_test", SDK / "elyxcore/_engine.py")
        runtime = importlib.util.module_from_spec(spec)
        with patch.dict(sys.modules, replacements):
            spec.loader.exec_module(runtime)
            runtime._setup()
            self.assertIs(registry["elyx-py"], current.java)
            runtime._setup()
            self.assertEqual(order.count("importer"), 1)
            runtime._stop()
            self.assertEqual(registry, {})
            current.init = lambda *args: setattr(current, "inited", False)
            with self.assertRaisesRegex(RuntimeError, "failed to initialize"):
                runtime._setup()
            self.assertIsNone(runtime.engine)
            self.assertEqual(registry, {})


if __name__ == "__main__":
    unittest.main()
