# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 Yopgram contributors. See NOTICE.md.
"""Portable engine behind the Chaquopy manager. All entry points belong to one worker thread.

Limits protect ingestion and SDK operations. Executed Python has the application's privileges;
this is deliberately not a sandbox, a code authenticator, or a way to terminate stuck Python.
"""

import ast
import copy
import hashlib
import io
import json
import os
from pathlib import Path
import re
import stat
import sys
import tempfile
import threading
import traceback
import types
import zipfile
from dataclasses import dataclass

from . import base_plugin as sdk

MAX_SOURCE = 1024 * 1024
MAX_ARCHIVE = 2 * 1024 * 1024
MAX_STATE = 512 * 1024
MAX_DATA = 64 * 1024
MAX_EVENT = 64 * 1024
MAX_COMMAND = 128 * 1024
MAX_RESULT = 2 * 1024 * 1024
MAX_PLUGINS = 64
MAX_HOOKS = 128  # per plugin, including automatic callbacks
ID_PATTERN = re.compile(r"[A-Za-z][A-Za-z0-9_.-]{0,63}\Z")
EVENT_PATTERN = re.compile(r"[a-z][a-z0-9_.]{0,95}\Z")
FIELDS = {"id": "__id__", "name": "__name__", "version": "__version__",
          "description": "__description__", "author": "__author__"}


def encode_json(value, limit):
    text = json.dumps(value, ensure_ascii=False, allow_nan=False, separators=(",", ":"))
    if len(text.encode("utf-8")) > limit:
        raise ValueError(f"JSON exceeds {limit} bytes")
    return text


def _unique_object(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise ValueError(f"Duplicate JSON key: {key}")
        result[key] = value
    return result


def decode_json(text, limit):
    if not isinstance(text, str) or len(text.encode("utf-8")) > limit:
        raise ValueError(f"JSON must be text within {limit} bytes")

    def invalid_constant(value):
        raise ValueError(f"Non-finite JSON number: {value}")

    value = json.loads(text, object_pairs_hook=_unique_object, parse_constant=invalid_constant)
    # json.loads may also produce infinity for an exponent such as 1e999.
    encode_json(value, limit)
    return value


def valid_id(value):
    if not isinstance(value, str) or not ID_PATTERN.fullmatch(value):
        raise ValueError("ID must start with an ASCII letter and contain only ASCII letters, digits, '.', '_' or '-' (max 64 characters)")
    return value


def valid_event(value):
    if not isinstance(value, str) or not EVENT_PATTERN.fullmatch(value):
        raise ValueError("Invalid event name")
    return value


def valid_key(value):
    if (not isinstance(value, str) or not 1 <= len(value) <= 128
            or any(ord(char) < 32 for char in value)):
        raise ValueError("Storage/settings key must contain 1..128 printable characters")
    return value


def read_limited(path, limit):
    # Nonblocking open prevents a supplied FIFO from blocking the sole plugin worker.
    flags = os.O_RDONLY | getattr(os, "O_NOFOLLOW", 0) | getattr(os, "O_NONBLOCK", 0)
    descriptor = os.open(path, flags)
    with os.fdopen(descriptor, "rb") as stream:
        info = os.fstat(stream.fileno())
        if not stat.S_ISREG(info.st_mode) or info.st_size > limit:
            raise ValueError(f"Expected a regular file within {limit} bytes")
        data = stream.read(limit + 1)
    if len(data) > limit:
        raise ValueError(f"File exceeds {limit} bytes")
    return data


def atomic_write(path, data):
    descriptor, temporary = tempfile.mkstemp(prefix=".pending-", dir=path.parent)
    try:
        with os.fdopen(descriptor, "wb") as stream:
            stream.write(data)
            stream.flush()
            os.fsync(stream.fileno())
        os.replace(temporary, path)
    finally:
        if os.path.exists(temporary):
            os.unlink(temporary)


def read_source(path):
    """A UTF-8 .plugin, or a .zip transport containing exactly one root .plugin; never extract."""
    path = Path(path)
    if path.suffix == ".plugin":
        return read_limited(path, MAX_SOURCE)
    if path.suffix != ".zip":
        raise ValueError("Only .plugin source or a single-source .zip wrapper is supported")
    raw = read_limited(path, MAX_ARCHIVE)
    with zipfile.ZipFile(io.BytesIO(raw)) as archive:
        entries = archive.infolist()
        if len(entries) != 1:
            raise ValueError("Archive must contain exactly one root .plugin source")
        entry = entries[0]
        mode = entry.external_attr >> 16
        if (not re.fullmatch(r"[A-Za-z0-9_.-]+\.plugin", entry.filename)
                or entry.is_dir() or stat.S_ISLNK(mode)
                or (stat.S_IFMT(mode) not in {0, stat.S_IFREG})
                or entry.flag_bits & 1
                or entry.compress_type not in {zipfile.ZIP_STORED, zipfile.ZIP_DEFLATED}
                or entry.file_size > MAX_SOURCE
                or entry.file_size > max(entry.compress_size, 1) * 200):
            raise ValueError("Unsafe or oversized plugin archive entry")
        with archive.open(entry) as stream:
            source = stream.read(MAX_SOURCE + 1)
        if len(source) > MAX_SOURCE or len(source) != entry.file_size:
            raise ValueError("Archive source size mismatch")
        return source


def validate_metadata(metadata):
    if not isinstance(metadata, dict) or set(metadata) != set(FIELDS):
        raise ValueError("Invalid plugin metadata fields")
    valid_id(metadata["id"])
    for key, limit in {"name": 128, "version": 64, "description": 4096, "author": 256}.items():
        value = metadata[key]
        if (not isinstance(value, str) or len(value) > limit or "\0" in value
                or (key in {"name", "version"} and not value.strip())):
            raise ValueError(f"Invalid metadata: {key}")
    return metadata


def _literal_fields(body, names):
    fields = {}
    for node in body:
        if isinstance(node, ast.Assign):
            targets, value = node.targets, node.value
        elif isinstance(node, ast.AnnAssign):
            targets, value = [node.target], node.value
        else:
            continue
        for target in targets:
            if isinstance(target, ast.Name) and target.id in names:
                if target.id in fields or not isinstance(value, ast.Constant) or not isinstance(value.value, str):
                    raise ValueError(f"Metadata {target.id} must be a single literal string")
                fields[target.id] = value.value
    return fields


@dataclass
class SourceInfo:
    metadata: dict
    class_name: str
    module_fields: dict
    class_fields: dict
    code: types.CodeType


def inspect_source(source, filename="<plugin>"):
    if len(source) > MAX_SOURCE:
        raise ValueError("Source exceeds 1 MiB")
    text = source.decode("utf-8-sig")
    tree = ast.parse(text, filename=filename, feature_version=(3, 11))
    if sum(1 for _ in ast.walk(tree)) > 50000:
        raise ValueError("Plugin AST exceeds 50000 nodes")
    bases = {"BasePlugin", "base_plugin"}
    for node in tree.body:
        if isinstance(node, ast.ImportFrom) and node.module in {"base_plugin", "yopgram_extera.base_plugin"}:
            bases.update(alias.asname or alias.name for alias in node.names
                         if alias.name in {"BasePlugin", "base_plugin"})
    classes = [node for node in tree.body if isinstance(node, ast.ClassDef) and any(
        (isinstance(base, ast.Name) and base.id in bases)
        or (isinstance(base, ast.Attribute) and base.attr in {"BasePlugin", "base_plugin"})
        for base in node.bases)]
    if len(classes) != 1:
        raise ValueError("Define exactly one top-level class directly extending BasePlugin/base_plugin")
    cls = classes[0]
    module_fields = _literal_fields(tree.body, set(FIELDS.values()))
    class_fields = _literal_fields(cls.body, set(FIELDS))
    metadata = {}
    for field, module_name in FIELDS.items():
        if field in class_fields and module_name in module_fields and class_fields[field] != module_fields[module_name]:
            raise ValueError(f"Conflicting module and class metadata: {field}")
        value = module_fields.get(module_name, class_fields.get(field))
        if value is None:
            if field != "author":
                raise ValueError(f"Missing literal metadata: {field}")
            value = ""
        metadata[field] = value
    validate_metadata(metadata)
    # Compilation also catches errors such as a top-level 'return'. Installation never executes.
    return SourceInfo(metadata, cls.name, module_fields, class_fields,
                      compile(tree, filename, "exec", dont_inherit=True))


class Scope:
    def __init__(self, runtime, metadata):
        self.runtime = runtime
        self.metadata = dict(metadata)
        self.plugin_id = metadata["id"]
        self.active = True
        self.instance = None
        self.module_key = "_yopgram_extera_plugin_" + self.plugin_id

    def check(self):
        self.runtime.check_thread()
        if not self.active:
            raise RuntimeError("Plugin instance is no longer active")

    def get_value(self, bucket, key, default):
        self.check()
        return self.runtime.read_data(self.plugin_id)[bucket].get(valid_key(key), default)

    def set_value(self, bucket, key, value):
        self.check()
        self.runtime.set_value(self.plugin_id, bucket, key, value)


@dataclass
class Hook:
    scope: Scope
    event: str
    callback: object
    priority: int
    token: int


class Runtime:
    def __init__(self, directory, bridge):
        self.worker = threading.get_ident()
        self.bridge = bridge
        self.root = Path(directory)
        for path in (self.root, self.root / "sources", self.root / "data"):
            if path.is_symlink():
                raise ValueError("Runtime directories cannot be symlinks")
            path.mkdir(mode=0o700, parents=True, exist_ok=True)
        # Top-level exteraGram import spelling, without writing outside our Python package.
        existing = sys.modules.get("base_plugin")
        if existing is not None and existing is not sdk:
            raise RuntimeError("Another Python package already owns base_plugin")
        sys.modules["base_plugin"] = sdk
        self.records = {}
        self.scopes = {}
        self.hooks = {}
        self.errors = {}
        self.next_token = 0
        self.dispatch_depth = 0
        self.initialized = False
        self.closed = False

    def check_thread(self):
        if threading.get_ident() != self.worker:
            raise RuntimeError("Runtime must be called on its owning worker thread")

    def source_path(self, plugin_id):
        return self.root / "sources" / (valid_id(plugin_id) + ".plugin")

    def data_path(self, plugin_id):
        return self.root / "data" / (valid_id(plugin_id) + ".json")

    def save_records(self, records):
        atomic_write(self.root / "state.json", encode_json(
            {"format": 1, "plugins": records}, MAX_STATE).encode("utf-8"))
        self.records = records

    def update_enabled(self, plugin_id, enabled):
        records = copy.deepcopy(self.records)
        records[plugin_id]["enabled"] = enabled
        self.save_records(records)

    def read_data(self, plugin_id):
        path = self.data_path(plugin_id)
        if not path.exists():
            return {"storage": {}, "settings": {}}
        data = decode_json(read_limited(path, MAX_DATA).decode("utf-8"), MAX_DATA)
        if not isinstance(data, dict) or set(data) != {"storage", "settings"}:
            raise ValueError("Corrupt plugin data")
        for values in data.values():
            if not isinstance(values, dict) or len(values) > 256:
                raise ValueError("Invalid plugin data namespace")
            for key in values:
                valid_key(key)
        return data

    def set_value(self, plugin_id, bucket, key, value):
        valid_key(key)
        data = self.read_data(plugin_id)
        changed = key not in data[bucket] or data[bucket][key] != value
        data[bucket][key] = value
        if len(data[bucket]) > 256:
            raise ValueError("Storage/settings namespace exceeds 256 keys")
        atomic_write(self.data_path(plugin_id), encode_json(data, MAX_DATA).encode("utf-8"))
        if bucket == "settings" and changed and plugin_id in self.scopes:
            self.dispatch("setting_changed", -1, {"key": key, "value": value}, self.scopes[plugin_id])

    def report(self, plugin_id, phase):
        try:
            trace = "".join(traceback.format_exception(*sys.exc_info()))[-16384:]
        except BaseException:
            trace = "Exception while formatting plugin error"
        trace = trace.encode("utf-8", errors="replace").decode("utf-8")
        if isinstance(plugin_id, str) and plugin_id in self.records:
            self.errors[plugin_id] = trace
        try:
            self.bridge.onError(str(plugin_id or "")[:64], phase, trace)
        except BaseException:
            pass  # Error reporting must not mask the original exception or prevent cleanup.
        return trace

    def initialize(self):
        if self.initialized:
            return self.list_plugins()
        path = self.root / "state.json"
        if path.exists():
            state = decode_json(read_limited(path, MAX_STATE).decode("utf-8"), MAX_STATE)
            if (not isinstance(state, dict) or state.get("format") != 1
                    or not isinstance(state.get("plugins"), dict) or len(state["plugins"]) > MAX_PLUGINS):
                raise ValueError("Invalid runtime state")
            for plugin_id, record in state["plugins"].items():
                valid_id(plugin_id)
                if (not isinstance(record, dict) or type(record.get("enabled")) is not bool
                        or not isinstance(record.get("sha256"), str)
                        or not re.fullmatch(r"[a-f0-9]{64}", record["sha256"])
                        or validate_metadata(record.get("metadata"))["id"] != plugin_id):
                    raise ValueError("Invalid installed plugin record")
            self.records = state["plugins"]
        wanted = [key for key in sorted(self.records) if self.records[key]["enabled"]]
        # Persist disabled before executing startup code, so a process death does not loop on load.
        if wanted:
            records = copy.deepcopy(self.records)
            for key in wanted:
                records[key]["enabled"] = False
            self.save_records(records)
        self.initialized = True
        for plugin_id in wanted:
            try:
                self.enable(plugin_id)
            except BaseException:
                self.report(plugin_id, "restore")
        return self.list_plugins()

    def install(self, path, expected_id=None, replace=False):
        if type(replace) is not bool:
            raise ValueError("replace must be boolean")
        if expected_id is not None:
            valid_id(expected_id)
        source = read_source(path)
        info = inspect_source(source, str(path))
        plugin_id = info.metadata["id"]
        if expected_id is not None and expected_id != plugin_id:
            raise ValueError("Source metadata does not match expected ID")
        if plugin_id in self.scopes:
            raise ValueError("Disable an installed plugin before replacing its source")
        if plugin_id in self.records and not replace:
            raise ValueError("Plugin already installed; explicit replace is required")
        if plugin_id not in self.records and len(self.records) >= MAX_PLUGINS:
            raise ValueError("At most 64 plugins may be installed")
        target = self.source_path(plugin_id)
        previous = read_limited(target, MAX_SOURCE) if target.exists() else None
        records = copy.deepcopy(self.records)
        records[plugin_id] = {"metadata": info.metadata, "sha256": hashlib.sha256(source).hexdigest(), "enabled": False}
        # Validate state size before touching the source; roll back ordinary persistence errors.
        encode_json({"format": 1, "plugins": records}, MAX_STATE)
        atomic_write(target, source)
        try:
            self.save_records(records)
        except BaseException:
            if previous is None:
                target.unlink(missing_ok=True)
            else:
                atomic_write(target, previous)
            raise
        self.errors.pop(plugin_id, None)
        return self.plugin_info(plugin_id)

    def require_plugin(self, plugin_id):
        valid_id(plugin_id)
        if plugin_id not in self.records:
            raise ValueError("Plugin is not installed")
        return self.records[plugin_id]

    def enable(self, plugin_id):
        record = self.require_plugin(plugin_id)
        if plugin_id in self.scopes:
            return self.plugin_info(plugin_id)
        path = self.source_path(plugin_id)
        source = read_limited(path, MAX_SOURCE)
        if hashlib.sha256(source).hexdigest() != record["sha256"]:
            raise ValueError("Installed source changed; reinstall it explicitly")
        info = inspect_source(source, str(path))
        if info.metadata != record["metadata"]:
            raise ValueError("Installed metadata mismatch")
        scope = Scope(self, info.metadata)
        module = types.ModuleType(scope.module_key)
        module.__file__ = str(path)
        sys.modules[scope.module_key] = module
        self.scopes[plugin_id] = scope
        context = sdk._scope.set(scope)
        try:
            exec(info.code, module.__dict__)
            cls = module.__dict__.get(info.class_name)
            if not isinstance(cls, type) or cls is sdk.BasePlugin or not issubclass(cls, sdk.BasePlugin):
                raise ValueError("Plugin class must extend the compatibility BasePlugin")
            for key, value in info.module_fields.items():
                if module.__dict__.get(key) != value:
                    raise ValueError("Module metadata changed during execution")
            for key, value in info.class_fields.items():
                if getattr(cls, key, None) != value:
                    raise ValueError("Class metadata changed during execution")
            instance = cls()
            scope.instance = instance
            if any(getattr(instance, key, None) != value for key, value in info.metadata.items()):
                raise ValueError("Instance metadata changed during construction")
            if (cls.on_send_message is not sdk.BasePlugin.on_send_message
                    or cls.on_send_message_hook is not sdk.BasePlugin.on_send_message_hook):
                instance.add_on_send_message_hook()
            if cls.on_message is not sdk.BasePlugin.on_message:
                instance.add_hook("message")
            instance.on_plugin_load()
            self.update_enabled(plugin_id, True)
            self.errors.pop(plugin_id, None)
        except BaseException:
            self.cleanup(scope)
            raise
        finally:
            sdk._scope.reset(context)
        return self.plugin_info(plugin_id)

    def cleanup(self, scope):
        # The unload hook can still log/save state. Always cancel even if it raises SystemExit.
        self.hooks = {token: hook for token, hook in self.hooks.items() if hook.scope is not scope}
        self.scopes.pop(scope.plugin_id, None)
        try:
            if scope.instance is not None:
                scope.instance.on_plugin_unload()
        except BaseException:
            self.report(scope.plugin_id, "unload")
        finally:
            scope.active = False
            self.hooks = {token: hook for token, hook in self.hooks.items() if hook.scope is not scope}
            self.scopes.pop(scope.plugin_id, None)
            sys.modules.pop(scope.module_key, None)

    def disable(self, plugin_id):
        self.require_plugin(plugin_id)
        self.update_enabled(plugin_id, False)
        scope = self.scopes.get(plugin_id)
        if scope is not None:
            self.cleanup(scope)
        return self.plugin_info(plugin_id)

    def reload(self, plugin_id):
        self.require_plugin(plugin_id)
        if plugin_id not in self.scopes:
            raise ValueError("Only an enabled plugin can be reloaded")
        self.disable(plugin_id)
        return self.enable(plugin_id)

    def uninstall(self, plugin_id):
        self.disable(plugin_id)
        records = copy.deepcopy(self.records)
        records.pop(plugin_id)
        self.save_records(records)
        self.source_path(plugin_id).unlink(missing_ok=True)
        self.data_path(plugin_id).unlink(missing_ok=True)
        self.errors.pop(plugin_id, None)

    def add_hook(self, scope, event, callback, priority, replace):
        scope.check()
        valid_event(event)
        if (not callable(callback) or type(priority) is not int or not -10000 <= priority <= 10000
                or type(replace) is not bool):
            raise ValueError("Invalid event callback, priority or replace flag")
        owned = [hook for hook in self.hooks.values() if hook.scope is scope]
        retained = [hook for hook in owned if not (replace and hook.event == event)]
        if len(retained) >= MAX_HOOKS:
            raise ValueError("Plugin exceeds 128 hooks")
        if replace:
            self.remove_event(scope, event)
        self.next_token += 1
        self.hooks[self.next_token] = Hook(scope, event, callback, priority, self.next_token)
        return sdk.HookHandle(scope, self.next_token)

    def remove_token(self, scope, token):
        hook = self.hooks.get(token)
        if hook is not None and hook.scope is scope:
            del self.hooks[token]
            return True
        return False

    def remove_event(self, scope, event):
        valid_event(event)
        tokens = [key for key, hook in self.hooks.items() if hook.scope is scope and hook.event == event]
        for token in tokens:
            del self.hooks[token]
        return bool(tokens)

    def dispatch(self, event, account, payload, only_scope=None):
        valid_event(event)
        if type(account) is not int or not -1 <= account <= 2147483647:
            raise ValueError("Invalid account number")
        if not isinstance(payload, dict):
            raise ValueError("Event payload must be a JSON object")
        current = decode_json(encode_json(payload, MAX_EVENT), MAX_EVENT)
        if self.dispatch_depth >= 8:
            raise RuntimeError("Event recursion exceeds 8 levels")
        hooks = sorted((hook for hook in self.hooks.values() if hook.event == event
                        and (only_scope is None or hook.scope is only_scope)),
                       key=lambda hook: (-hook.priority, hook.token))
        errors, error_count = [], 0
        cancelled = False
        self.dispatch_depth += 1
        try:
            for hook in hooks:
                if hook.token not in self.hooks or not hook.scope.active:
                    continue
                try:
                    # Mutations by a failing/default callback must not leak into subsequent hooks.
                    result = hook.callback(account, copy.deepcopy(current))
                    if result is None:
                        continue
                    if not isinstance(result, sdk.HookResult) or not isinstance(result.strategy, sdk.HookStrategy):
                        raise ValueError("Event callbacks must return HookResult or None")
                    if result.strategy is sdk.HookStrategy.CANCEL:
                        cancelled = True
                        break
                    if result.strategy in {sdk.HookStrategy.MODIFY, sdk.HookStrategy.MODIFY_FINAL}:
                        if not isinstance(result.params, dict):
                            raise ValueError("Replacement params must be a JSON object")
                        replacement = decode_json(encode_json(result.params, MAX_EVENT), MAX_EVENT)
                        current = replacement
                        if result.strategy is sdk.HookStrategy.MODIFY_FINAL:
                            break
                except BaseException:
                    trace = self.report(hook.scope.plugin_id, "event:" + event)
                    error_count += 1
                    if len(errors) < 32:
                        errors.append({"id": hook.scope.plugin_id, "traceback": trace})
        finally:
            self.dispatch_depth -= 1
        return {"cancelled": cancelled, "payload": current, "errors": errors, "error_count": error_count}

    def plugin_info(self, plugin_id):
        return {**self.records[plugin_id]["metadata"], "enabled": plugin_id in self.scopes,
                "sha256": self.records[plugin_id]["sha256"], "last_error": self.errors.get(plugin_id)}

    def list_plugins(self):
        return [self.plugin_info(key) for key in sorted(self.records)]

    def shutdown(self):
        # Preserve desired enabled flags for the next explicit initialize().
        for scope in list(self.scopes.values()):
            self.cleanup(scope)
        self.closed = True

    def execute(self, operation, args_json="{}"):
        """The sole Java entry point. Plugin exceptions, including SystemExit, become JSON errors."""
        self.check_thread()
        args = {}
        try:
            if self.closed:
                raise RuntimeError("Runtime is closed")
            args = decode_json(args_json, MAX_COMMAND)
            if not isinstance(args, dict):
                raise ValueError("Command arguments must be a JSON object")
            if not self.initialized and operation not in {"initialize", "shutdown"}:
                raise RuntimeError("Call initialize before other runtime operations")
            if operation == "initialize":
                result = self.initialize()
            elif operation == "install":
                result = self.install(args["path"], args.get("expected_id"), args.get("replace", False))
            elif operation in {"enable", "disable", "reload", "uninstall"}:
                result = getattr(self, operation)(args["id"])
            elif operation == "list":
                result = self.list_plugins()
            elif operation == "dispatch":
                result = self.dispatch(args["event"], args["account"], decode_json(args["payload_json"], MAX_EVENT))
            elif operation == "set_setting":
                self.require_plugin(args["id"])
                self.set_value(args["id"], "settings", args["key"], decode_json(args["value_json"], MAX_DATA))
                result = None
            elif operation == "shutdown":
                result = self.shutdown()
            else:
                raise ValueError("Unknown runtime operation")
            return encode_json({"ok": True, "result": result}, MAX_RESULT)
        except BaseException:
            plugin_id = args.get("id", args.get("expected_id")) if isinstance(args, dict) else None
            trace = self.report(plugin_id, str(operation)[:96])
            return encode_json({"ok": False, "error": trace}, MAX_RESULT)
