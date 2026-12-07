# SPDX-License-Identifier: GPL-3.0-or-later
"""Windows JSON-lines transport for the existing Yopgram Python engine.

Run with CPython 3.11+: python -I -u worker.py PRIVATE_PLUGIN_DIRECTORY.
stdout is reserved for the bounded protocol; plugin print output goes to stderr.
This process boundary supplies termination, not a security sandbox.
"""
import contextlib
import json
from pathlib import Path
import sys

sys.stdout.reconfigure(encoding="utf-8")
sys.stderr.reconfigure(encoding="utf-8", errors="replace")

sys.path.insert(0, str(Path(__file__).resolve().parent))
from yopgram_extera.runtime import Runtime, MAX_COMMAND, MAX_RESULT


class Bridge:
    def log(self, plugin_id, level, message):
        print(f"{plugin_id} [{level}] {message}", file=sys.stderr)

    def onError(self, plugin_id, phase, trace):
        print(f"{plugin_id} [{phase}] {trace}", file=sys.stderr)

    def call(self, plugin_id, method, args_json):
        if method != "get_app_info":
            raise RuntimeError("UNSUPPORTED_API")
        return json.dumps({"app": "Yopgram Desktop", "platform": "windows",
                           "tdlib": False, "methods": ["get_app_info"]})


def main():
    if sys.version_info < (3, 11):
        raise RuntimeError("Python plugins require CPython 3.11 or later")
    with contextlib.redirect_stdout(sys.stderr):
        runtime = Runtime(sys.argv[1], Bridge())
    try:
        while True:
            line = sys.stdin.buffer.readline(MAX_COMMAND + 2)
            if not line:
                break
            if len(line) > MAX_COMMAND or not line.endswith(b"\n"):
                raise ValueError("Oversized command")
            request = json.loads(line)
            operation = request["operation"]
            with contextlib.redirect_stdout(sys.stderr):
                response = json.loads(runtime.execute(
                    operation, json.dumps(request.get("args", {}))))
                plugins = runtime.list_plugins()
            result = json.dumps({"response": response, "plugins": plugins},
                                ensure_ascii=False, allow_nan=False)
            if len(result.encode("utf-8")) > MAX_RESULT:
                raise ValueError("Oversized response")
            sys.stdout.write(result + "\n")
            sys.stdout.flush()
            if operation == "shutdown":
                break
    finally:
        if not runtime.closed:
            with contextlib.redirect_stdout(sys.stderr):
                runtime.shutdown()


if __name__ == "__main__":
    main()