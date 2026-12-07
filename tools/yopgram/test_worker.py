# SPDX-License-Identifier: GPL-3.0-or-later
"""Exercise the real worker process and persisted plugin lifecycle, without C++ builds."""
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
WORKER = ROOT / "Telegram/Resources/yopgram/python/worker.py"


class WorkerTests(unittest.TestCase):
    def test_lifecycle_persistence_unicode_and_unsupported_api(self):
        with tempfile.TemporaryDirectory(prefix="yopgram-worker-") as directory:
            root = Path(directory)
            source = root / "sample.plugin"
            source.write_text('''__id__ = "sample"
__name__ = "Sample"
__version__ = "1.0"
__description__ = "Transport test"
from base_plugin import BasePlugin, HookResult
class Plugin(BasePlugin):
    def on_plugin_load(self):
        print("plugin stdout must not corrupt the JSON protocol")
        self.host.set_storage("loads", self.host.get_storage("loads", 0) + 1)
        self.add_hook("probe", self.probe)
    def probe(self, account, payload):
        info = self.host.call("get_app_info")
        return HookResult.replace({"text": payload["text"],
            "loads": self.host.get_storage("loads"), "app": info["app"]})
''', encoding="utf-8")

            def start():
                process = subprocess.Popen([sys.executable, "-I", "-u", str(WORKER),
                    str(root / "state")], stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                    stderr=subprocess.DEVNULL)
                self.addCleanup(lambda: process.kill() if process.poll() is None else None)
                return process

            def command(process, operation, **args):
                process.stdin.write((json.dumps({"operation": operation, "args": args}) + "\n").encode())
                process.stdin.flush()
                line = process.stdout.readline()
                self.assertTrue(line, "worker terminated")
                response = json.loads(line)
                self.assertTrue(response["response"]["ok"], response)
                return response

            process = start()
            command(process, "initialize")
            installed = command(process, "install", path=str(source))
            self.assertFalse(installed["plugins"][0]["enabled"])
            command(process, "enable", id="sample")
            answer = command(process, "dispatch", event="probe", account=7,
                             payload_json=json.dumps({"text": "Привіт 🌙"}))
            payload = answer["response"]["result"]["payload"]
            self.assertEqual(payload["text"], "Привіт 🌙")
            self.assertEqual(payload["loads"], 1)
            self.assertEqual(payload["app"], "Yopgram Desktop")
            command(process, "shutdown")
            self.assertEqual(process.wait(timeout=5), 0)
            process.stdin.close()
            process.stdout.close()

            process = start()
            restored = command(process, "initialize")
            self.assertTrue(restored["plugins"][0]["enabled"])
            answer = command(process, "dispatch", event="probe", account=7,
                             payload_json='{"text":"restart"}')
            self.assertEqual(answer["response"]["result"]["payload"]["loads"], 2)
            command(process, "disable", id="sample")
            command(process, "uninstall", id="sample")
            self.assertEqual(command(process, "list")["plugins"], [])
            command(process, "shutdown")
            self.assertEqual(process.wait(timeout=5), 0)
            process.stdin.close()
            process.stdout.close()

    def test_unsupported_host_method_fails_explicitly(self):
        sys.path.insert(0, str(WORKER.parent))
        import worker
        with self.assertRaisesRegex(RuntimeError, "UNSUPPORTED_API"):
            worker.Bridge().call("sample", "send_message", "{}")


if __name__ == "__main__":
    unittest.main(verbosity=2)