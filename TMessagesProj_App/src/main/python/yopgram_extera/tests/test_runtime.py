# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 Yopgram contributors. See ../NOTICE.md.
"""Behavioral tests of the actual engine, without Android/Chaquopy mocks in the engine itself."""

from concurrent.futures import ThreadPoolExecutor
import hashlib
import json
import os
from pathlib import Path
import stat
import sys
import tempfile
import textwrap
import unittest
from unittest import mock
import zipfile

from yopgram_extera import base_plugin as sdk
from yopgram_extera.runtime import MAX_ARCHIVE, MAX_DATA, MAX_EVENT, MAX_SOURCE, Runtime


class RecordingHost:
    def __init__(self):
        self.calls = []
        self.logs = []
        self.errors = []

    def call(self, plugin_id, method, payload_json):
        self.calls.append((plugin_id, method, json.loads(payload_json)))
        return '{"accepted":true}'

    def log(self, plugin_id, level, message):
        self.logs.append((plugin_id, level, message))

    def onError(self, plugin_id, phase, trace):
        self.errors.append((plugin_id, phase, trace))


class RuntimeTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory(prefix="yopgram-extera-test-")
        self.addCleanup(self.temp.cleanup)
        self.directory = Path(self.temp.name)
        self.host = RecordingHost()
        self.runtime = Runtime(self.directory / "runtime", self.host)
        self.addCleanup(lambda: self.runtime.shutdown() if not self.runtime.closed else None)
        self.ok("initialize")

    def command(self, operation, **args):
        return json.loads(self.runtime.execute(operation, json.dumps(args)))

    def ok(self, operation, **args):
        response = self.command(operation, **args)
        self.assertTrue(response["ok"], response.get("error"))
        return response["result"]

    def fails(self, operation, contains, **args):
        response = self.command(operation, **args)
        self.assertFalse(response["ok"], response)
        self.assertIn(contains, response["error"])
        return response

    def source(self, plugin_id="sample", body="pass", prefix="", class_metadata=False):
        if class_metadata:
            metadata = ""
            body = (f'id = {plugin_id!r}\nname = "Sample"\nversion = "1.0"\n'
                    'description = "Test plugin"\n' + textwrap.dedent(body))
        else:
            metadata = (f'__id__ = {plugin_id!r}\n__name__ = "Sample"\n__version__ = "1.0"\n'
                        '__description__ = "Test plugin"\n')
        return (metadata + "from base_plugin import BasePlugin, base_plugin, HookResult, HookStrategy\n"
                + prefix + "\nclass Plugin(BasePlugin):\n"
                + textwrap.indent(textwrap.dedent(body), "    ") + "\n").encode()

    def install(self, plugin_id="sample", body="pass", prefix="", class_metadata=False):
        path = self.directory / (plugin_id + ".plugin")
        path.write_bytes(self.source(plugin_id, body, prefix, class_metadata))
        return self.ok("install", path=str(path), expected_id=plugin_id)

    def enable(self, plugin_id="sample", **kwargs):
        self.install(plugin_id, **kwargs)
        self.ok("enable", id=plugin_id)
        return self.runtime.scopes[plugin_id].instance

    def event(self, name="send_message", payload=None):
        return self.ok("dispatch", event=name, account=2,
                       payload_json=json.dumps({"text": "hello"} if payload is None else payload))

    def test_install_does_not_execute_and_system_exit_is_captured(self):
        info = self.install(prefix='raise SystemExit("do not exit the worker")\n')
        self.assertFalse(info["enabled"])
        self.fails("enable", "do not exit the worker", id="sample")
        self.assertFalse(self.runtime.scopes)
        self.assertNotIn("_yopgram_extera_plugin_sample", sys.modules)
        self.assertFalse(self.ok("list")[0]["enabled"])

    def test_class_metadata_lowercase_base_and_bridge(self):
        path = self.directory / "class.plugin"
        source = self.source(body='''
            def on_plugin_load(self):
                self.host.set_storage("seen", 1)
                self.log(self.name)
                self.host.send_message(2, 123, "from plugin")
        ''', class_metadata=True).replace(b"class Plugin(BasePlugin)", b"class Plugin(base_plugin)")
        path.write_bytes(source)
        self.ok("install", path=str(path))
        self.ok("enable", id="sample")
        self.assertEqual(self.host.calls, [("sample", "send_message", {
            "account": 2, "dialog_id": 123, "text": "from plugin"})])
        self.assertEqual(self.host.logs[-1], ("sample", "info", "Sample"))
        self.assertEqual(self.runtime.scopes["sample"].instance.host.get_storage("seen"), 1)

    def test_metadata_rejection_never_installs_source(self):
        cases = [
            (self.source("../escape"), "ASCII letter"),
            (self.source().replace(b'__version__ = "1.0"', b'__version__ = str(1)'), "literal string"),
            (self.source().replace(b'__name__ = "Sample"', b'__name__ = ""'), "Invalid metadata"),
            (self.source() + b'__id__ = "other"\n', "literal string"),
            (self.source() + b'type NewSyntax = int\n', "SyntaxError"),
            (self.source(body='id = "other"'), "Conflicting"),
            (self.source() + b'class Other(BasePlugin):\n    pass\n', "exactly one"),
        ]
        path = self.directory / "bad.plugin"
        for source, error in cases:
            with self.subTest(error=error):
                path.write_bytes(source)
                self.fails("install", error, path=str(path))
                self.assertFalse(self.ok("list"))
        path.write_bytes(self.source())
        self.fails("install", "expected ID", path=str(path), expected_id="other")
        self.assertFalse(list((self.runtime.root / "sources").iterdir()))

    def test_exteragram_plugin_ids_allow_common_ascii_punctuation_and_case(self):
        for plugin_id in ("SamplePlugin", "plugin.name", "plugin-name", "plugin_name2"):
            with self.subTest(plugin_id=plugin_id):
                info = self.install(plugin_id)
                self.assertEqual(info["id"], plugin_id)
                self.assertEqual(self.ok("enable", id=plugin_id)["id"], plugin_id)
                self.ok("uninstall", id=plugin_id)
        for plugin_id in ("_leading", "../escape", "plugin/name", "bad id", "éclair"):
            with self.subTest(plugin_id=plugin_id):
                path = self.directory / "invalid.plugin"
                path.write_bytes(self.source(plugin_id))
                self.fails("install", "ASCII letter", path=str(path))

    def test_runtime_metadata_changes_are_rejected(self):
        self.install(prefix='globals()["__id__"] = "other"\n')
        self.fails("enable", "metadata changed", id="sample")
        self.assertFalse(self.runtime.hooks)
        self.assertFalse(self.runtime.scopes)

    def test_source_hash_prevents_unreviewed_replacement(self):
        original = self.install()
        self.runtime.source_path("sample").write_bytes(self.source(prefix='raise RuntimeError("ran")\n'))
        self.fails("enable", "reinstall", id="sample")
        self.assertEqual(self.ok("list")[0]["sha256"], original["sha256"])

    def test_lifecycle_reload_hook_cleanup_and_persistence(self):
        plugin = self.enable(body='''
            def on_plugin_load(self):
                n = self.host.get_storage("loads", 0)
                self.host.set_storage("loads", n + 1)
            def on_plugin_unload(self):
                self.log("unloaded")
            def on_send_message(self, account, params):
                params["text"] += str(self.host.get_storage("loads"))
                return HookResult.replace(params)
        ''')
        handle = plugin.add_hook("custom", lambda account, payload: None)
        self.assertEqual(self.event()["payload"]["text"], "hello1")
        self.ok("reload", id="sample")
        self.assertEqual(self.event()["payload"]["text"], "hello2")
        self.assertFalse(handle.cancel())
        with self.assertRaisesRegex(RuntimeError, "no longer active"):
            plugin.host.get_storage("loads")
        self.ok("disable", id="sample")
        self.assertFalse(self.runtime.hooks)
        self.assertNotIn("_yopgram_extera_plugin_sample", sys.modules)
        self.ok("shutdown")
        self.runtime = Runtime(self.directory / "runtime", self.host)
        self.assertFalse(self.ok("initialize")[0]["enabled"])
        self.ok("enable", id="sample")
        self.assertEqual(self.event()["payload"]["text"], "hello3")

    def test_shutdown_preserves_enabled_and_initialize_is_idempotent(self):
        self.enable(body='''
            def on_plugin_load(self):
                self.host.set_storage("loads", self.host.get_storage("loads", 0) + 1)
        ''')
        self.ok("shutdown")
        self.runtime = Runtime(self.directory / "runtime", self.host)
        self.assertTrue(self.ok("initialize")[0]["enabled"])
        self.ok("initialize")
        self.assertEqual(self.runtime.scopes["sample"].instance.host.get_storage("loads"), 2)

    def test_failed_restore_is_disabled_on_disk_and_other_plugins_restore(self):
        self.enable()
        self.enable("other")
        self.ok("shutdown")
        self.runtime.source_path("sample").write_bytes(self.source(prefix="raise SystemExit()\n"))
        self.runtime = Runtime(self.directory / "runtime", self.host)
        result = {item["id"]: item for item in self.ok("initialize")}
        self.assertFalse(result["sample"]["enabled"])
        self.assertTrue(result["other"]["enabled"])
        state = json.loads((self.runtime.root / "state.json").read_text())
        self.assertFalse(state["plugins"]["sample"]["enabled"])

    def test_constructor_and_load_failures_clean_hooks_even_if_unload_raises(self):
        for method in ("__init__", "on_plugin_load"):
            with self.subTest(method=method):
                self.install(body=f'''
                    def {method}(self):
                        self.add_hook("custom", lambda account, params: None)
                        raise RuntimeError("load failed")
                    def on_plugin_unload(self):
                        raise SystemExit("unload failed")
                ''')
                self.fails("enable", "load failed", id="sample")
                self.assertFalse(self.runtime.hooks)
                self.assertFalse(self.runtime.scopes)
                self.assertTrue(any("unload failed" in error[2] for error in self.host.errors))
                self.ok("uninstall", id="sample")

    def test_disable_survives_unload_exception(self):
        self.enable(body='''
            def on_plugin_unload(self):
                raise SystemExit("unload error")
            def on_message(self, account, params):
                return HookResult.cancel()
        ''')
        result = self.ok("disable", id="sample")
        self.assertFalse(result["enabled"])
        self.assertIn("unload error", result["last_error"])
        self.assertFalse(self.event("message")["cancelled"])

    def test_priority_replacement_final_and_cancellation_across_plugins(self):
        first = self.enable()
        second = self.enable("second")
        seen = []
        first.add_hook("send_message", lambda account, params: (
            seen.append(("first", account, params["text"])),
            sdk.HookResult.replace({"text": "changed"}))[1], priority=10)
        handle = second.add_hook("send_message", lambda account, params: (
            seen.append(("second", account, params["text"])), sdk.HookResult())[1])
        result = self.event()
        self.assertEqual(seen, [("first", 2, "hello"), ("second", 2, "changed")])
        self.assertEqual(result["payload"], {"text": "changed"})
        first.add_hook("send_message", lambda account, params: sdk.HookResult.replace(
            {"text": "final"}, final=True), priority=20, replace=True)
        seen.clear()
        self.assertEqual(self.event()["payload"], {"text": "final"})
        self.assertFalse(seen)
        first.add_hook("send_message", lambda account, params: sdk.HookResult.cancel(),
                       priority=20, replace=True)
        self.assertTrue(self.event()["cancelled"])
        self.assertTrue(handle.cancel())
        self.assertFalse(handle.cancel())
        with self.assertRaisesRegex(ValueError, "another plugin"):
            first.remove_hook(handle)

    def test_mid_dispatch_cancellation_and_registration_take_effect_at_defined_times(self):
        plugin = self.enable()
        seen = []
        late = None
        def first(account, params):
            late.cancel()
            plugin.add_hook("custom", lambda a, p: seen.append("new"))
        plugin.add_hook("custom", first, priority=10)
        late = plugin.add_hook("custom", lambda account, params: seen.append("cancelled"))
        self.event("custom")
        self.assertFalse(seen)
        self.event("custom")
        self.assertEqual(seen, ["new"])

    def test_exception_default_mutation_and_invalid_replacement_are_isolated(self):
        plugin = self.enable()
        def broken(account, params):
            params["text"] = "leaked"
            raise SystemExit("callback failure")
        plugin.add_hook("custom", broken, priority=30)
        plugin.add_hook("custom", lambda a, p: p.update(text="ignored"), priority=20)
        plugin.add_hook("custom", lambda a, p: sdk.HookResult.replace({"bad": float("nan")}), priority=10)
        plugin.add_hook("custom", lambda a, p: sdk.HookResult.replace({"saw": p["text"]}))
        result = self.event("custom")
        self.assertEqual(result["payload"], {"saw": "hello"})
        self.assertEqual(result["error_count"], 2)
        self.assertIn("callback failure", result["errors"][0]["traceback"])

    def test_generic_events_settings_are_private_and_storage_is_bounded(self):
        plugin = self.enable(body='''
            def on_plugin_load(self):
                self.add_hook("setting_changed")
                self.add_hook("app_resume")
            def on_event(self, event, account, params):
                self.host.set_storage("last_event", [event, account, params])
        ''')
        other = self.enable("other")
        private_events = []
        other.add_hook("setting_changed", lambda a, p: private_events.append(p))
        self.ok("set_setting", id="sample", key="color", value_json='"blue"')
        self.assertEqual(plugin.get_setting("color"), "blue")
        self.assertEqual(plugin.host.get_storage("last_event"), [
            "setting_changed", -1, {"key": "color", "value": "blue"}])
        self.assertIsNone(other.host.get_storage("last_event"))
        self.assertFalse(private_events)
        self.event("app_resume", {"visible": True})
        self.assertEqual(plugin.host.get_storage("last_event")[0], "app_resume")
        with self.assertRaises(ValueError):
            plugin.host.set_storage("huge", "x" * MAX_DATA)
        self.assertIsNone(plugin.host.get_storage("huge"))
        with self.assertRaises(ValueError):
            plugin.host.set_storage("", 1)
        self.fails("set_setting", "Non-finite", id="sample", key="bad", value_json="NaN")

    def test_disabled_settings_persist_and_uninstall_removes_owned_data(self):
        self.install()
        self.ok("set_setting", id="sample", key="enabled_feature", value_json="true")
        self.ok("enable", id="sample")
        plugin = self.runtime.scopes["sample"].instance
        self.assertTrue(plugin.get_setting("enabled_feature"))
        self.ok("uninstall", id="sample")
        self.assertFalse(self.runtime.data_path("sample").exists())
        self.assertFalse(self.runtime.source_path("sample").exists())
        self.assertFalse(self.ok("list"))
        self.fails("disable", "ASCII letter", id="../../outside")

    def test_explicit_source_update_and_failed_persistence_roll_back(self):
        original = self.install()
        path = self.directory / "update.plugin"
        source = self.source().replace(b'__version__ = "1.0"', b'__version__ = "2.0"')
        path.write_bytes(source)
        self.fails("install", "explicit replace", path=str(path))
        self.ok("enable", id="sample")
        self.fails("install", "Disable", path=str(path), replace=True)
        self.ok("disable", id="sample")
        with mock.patch.object(self.runtime, "save_records", side_effect=OSError("disk full")):
            self.fails("install", "disk full", path=str(path), replace=True)
        self.assertEqual(hashlib.sha256(self.runtime.source_path("sample").read_bytes()).hexdigest(),
                         original["sha256"])
        self.assertEqual(self.ok("install", path=str(path), replace=True)["version"], "2.0")

    def test_source_and_archive_limits_and_no_extraction(self):
        path = self.directory / "large.plugin"
        path.write_bytes(b"#" * (MAX_SOURCE + 1))
        self.fails("install", "regular file", path=str(path))
        archive = self.directory / "wrapper.zip"
        with zipfile.ZipFile(archive, "w", zipfile.ZIP_DEFLATED) as stream:
            stream.writestr("sample.plugin", self.source())
        self.ok("install", path=str(archive))
        self.assertEqual(self.runtime.source_path("sample").read_bytes(), self.source())
        self.ok("uninstall", id="sample")
        cases = [("../escape.plugin", self.source()), ("nested/sample.plugin", self.source()),
                 ("sample.py", self.source()), ("huge.plugin", b"#" * (MAX_SOURCE + 1)),
                 ("bomb.plugin", b"#" * 100000)]
        for name, source in cases:
            with self.subTest(name=name):
                with zipfile.ZipFile(archive, "w", zipfile.ZIP_DEFLATED) as stream:
                    stream.writestr(name, source)
                self.fails("install", "archive entry", path=str(archive))
        with zipfile.ZipFile(archive, "w") as stream:
            stream.writestr("one.plugin", self.source())
            stream.writestr("two.plugin", self.source("two"))
        self.fails("install", "exactly one", path=str(archive))
        link = zipfile.ZipInfo("link.plugin")
        link.create_system = 3
        link.external_attr = (stat.S_IFLNK | 0o777) << 16
        with zipfile.ZipFile(archive, "w") as stream:
            stream.writestr(link, b"../escape.plugin")
        self.fails("install", "archive entry", path=str(archive))
        archive.write_bytes(b"x" * (MAX_ARCHIVE + 1))
        self.fails("install", "regular file", path=str(archive))
        self.assertFalse((self.directory / "escape.plugin").exists())

    def test_symlinks_fifos_and_corrupt_data_are_rejected(self):
        target = self.directory / "source.plugin"
        target.write_bytes(self.source())
        link = self.directory / "link.plugin"
        link.symlink_to(target)
        self.fails("install", "OSError", path=str(link))
        fifo = self.directory / "fifo.plugin"
        os.mkfifo(fifo)
        self.fails("install", "regular file", path=str(fifo))
        plugin = self.enable()
        self.runtime.data_path("sample").write_text('{"storage":{},"settings":{},"storage":{}}')
        with self.assertRaisesRegex(ValueError, "Duplicate"):
            plugin.host.get_storage("anything")

    def test_event_json_limits_and_hook_quota(self):
        plugin = self.enable()
        self.fails("dispatch", "65536 bytes", event="message", account=0,
                   payload_json=json.dumps({"text": "a" * MAX_EVENT}))
        self.fails("dispatch", "Duplicate", event="message", account=0, payload_json='{"x":1,"x":2}')
        self.fails("dispatch", "JSON object", event="message", account=0, payload_json="[]")
        self.fails("dispatch", "Invalid event", event="../escape", account=0, payload_json="{}")
        for _ in range(128):
            plugin.add_hook("custom", lambda a, p: None)
        with self.assertRaisesRegex(ValueError, "128 hooks"):
            plugin.add_hook("custom", lambda a, p: None)
        plugin.add_hook("custom", lambda a, p: None, replace=True)
        self.assertEqual(len(self.runtime.hooks), 1)

    def test_thread_affinity_and_unsupported_method_hooks(self):
        plugin = self.enable()
        with ThreadPoolExecutor(max_workers=1) as worker:
            with self.assertRaisesRegex(RuntimeError, "owning worker"):
                worker.submit(self.runtime.execute, "list").result()
            with self.assertRaisesRegex(RuntimeError, "owning worker"):
                worker.submit(plugin.host.log, "off thread").result()
        with self.assertRaisesRegex(NotImplementedError, "unsupported"):
            plugin.hook_method(None)

    def test_corrupt_manifest_is_not_silently_overwritten(self):
        self.ok("shutdown")
        state = self.runtime.root / "state.json"
        state.write_text('{"format":1,"plugins":{"../escape":{}}}')
        original = state.read_bytes()
        self.runtime = Runtime(self.directory / "runtime", self.host)
        self.fails("initialize", "ASCII letter")
        self.assertEqual(state.read_bytes(), original)

    def test_malformed_id_and_unusual_exception_text_still_return_json_errors(self):
        self.fails("enable", "ASCII letter", id=[])
        self.install(prefix='raise ValueError("\\ud800")\n')
        response = self.fails("enable", "ValueError", id="sample")
        self.assertTrue(response["error"].encode("utf-8"))

    def test_documented_example_load_message_settings_and_cancel(self):
        repo = Path(__file__).resolve().parents[6]
        example = repo / ("TMessagesProj_App/src/main/java/org/telegram/messenger/"
                          "plugins/extera/examples/prefix.plugin")
        self.ok("install", path=str(example), expected_id="prefix_example")
        self.ok("set_setting", id="prefix_example", key="prefix", value_json='"[Test] "')
        self.ok("enable", id="prefix_example")
        self.assertEqual(self.event()["payload"]["text"], "[Test] hello")
        self.assertTrue(self.event(payload={"text": "/local_cancel"})["cancelled"])
        self.event("message", {"text": "received"})
        plugin = self.runtime.scopes["prefix_example"].instance
        self.assertEqual(plugin.host.get_storage("received_count"), 1)
        self.ok("disable", id="prefix_example")
        self.assertEqual(self.host.logs[-1][2], "Unloaded")


if __name__ == "__main__":
    unittest.main()
