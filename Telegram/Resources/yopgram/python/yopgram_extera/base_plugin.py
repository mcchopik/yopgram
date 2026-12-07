# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 Yopgram contributors. See NOTICE.md.
"""Independently implemented event SDK; see NOTICE.md for upstream API attribution."""

from contextvars import ContextVar
from dataclasses import dataclass
from enum import Enum
from typing import Any

_scope = ContextVar("yopgram_extera_scope", default=None)


class HookStrategy(Enum):
    DEFAULT = "default"
    CANCEL = "cancel"
    MODIFY = "modify"
    MODIFY_FINAL = "modify_final"


@dataclass(frozen=True)
class HookResult:
    strategy: HookStrategy = HookStrategy.DEFAULT
    params: Any = None

    @classmethod
    def cancel(cls):
        return cls(HookStrategy.CANCEL)

    @classmethod
    def replace(cls, params, final=False):
        return cls(HookStrategy.MODIFY_FINAL if final else HookStrategy.MODIFY, params)


class HookHandle:
    def __init__(self, scope, token):
        self._scope = scope
        self._token = token

    def cancel(self):
        """Idempotent; also valid after the owning plugin has been unloaded."""
        self._scope.runtime.check_thread()
        return self._scope.runtime.remove_token(self._scope, self._token)

    unhook = cancel


class HostAPI:
    def __init__(self, scope):
        self._scope = scope

    def log(self, message, level="info"):
        self._scope.check()
        if level not in {"debug", "info", "warning", "error"}:
            raise ValueError("Invalid log level")
        self._scope.runtime.bridge.log(self._scope.plugin_id, level, str(message)[:8192])

    def call(self, method, payload=None):
        """Invoke an explicitly implemented Java host API using bounded JSON values."""
        self._scope.check()
        from .runtime import decode_json, encode_json, MAX_EVENT
        request = encode_json({} if payload is None else payload, MAX_EVENT)
        response = self._scope.runtime.bridge.call(self._scope.plugin_id, method, request)
        return decode_json(str(response), MAX_EVENT)

    def send_message(self, account, dialog_id, text):
        return self.call("send_message", {"account": account, "dialog_id": dialog_id, "text": text})

    def get_storage(self, key, default=None):
        return self._scope.get_value("storage", key, default)

    def set_storage(self, key, value):
        self._scope.set_value("storage", key, value)

    def get_setting(self, key, default=None):
        return self._scope.get_value("settings", key, default)

    def set_setting(self, key, value):
        self._scope.set_value("settings", key, value)


class base_plugin:
    """One no-argument subclass per source file. Class fields or module __id__/__name__/... fields."""

    name = ""
    version = ""
    description = ""

    def __new__(cls):
        scope = _scope.get()
        if scope is None:
            raise RuntimeError("Plugins can only be constructed by the runtime")
        obj = super().__new__(cls)
        obj._plugin_scope = scope
        obj.host = HostAPI(scope)
        scope.instance = obj
        for key, value in scope.metadata.items():
            setattr(obj, key, value)
        return obj

    def on_plugin_load(self):
        pass

    def on_plugin_unload(self):
        pass

    def on_send_message(self, account, params):
        return HookResult()

    def on_send_message_hook(self, account, params):
        return self.on_send_message(account, params)

    def on_message(self, account, message):
        return HookResult()

    def on_event(self, event, account, payload):
        return HookResult()

    def add_hook(self, name, callback=None, *, priority=0, replace=False):
        """Callbacks receive (account, dict); replace removes this plugin's hooks for name."""
        scope = self._plugin_scope
        scope.check()
        if callback is None:
            if name == "send_message":
                callback = self.on_send_message_hook
            elif name == "message":
                callback = self.on_message
            else:
                callback = lambda account, payload: self.on_event(name, account, payload)
        return scope.runtime.add_hook(scope, name, callback, priority, replace)

    def add_on_send_message_hook(self, priority=0):
        return self.add_hook("send_message", priority=priority, replace=True)

    def remove_hook(self, hook):
        scope = self._plugin_scope
        scope.check()
        if isinstance(hook, HookHandle):
            if hook._scope is not scope:
                raise ValueError("Hook belongs to another plugin instance")
            return hook.cancel()
        return scope.runtime.remove_event(scope, hook)

    def log(self, message, level="info"):
        self.host.log(message, level)

    def get_setting(self, key, default=None):
        return self.host.get_setting(key, default)

    def set_setting(self, key, value):
        self.host.set_setting(key, value)

    def hook_method(self, *args, **kwargs):
        raise NotImplementedError("PyMethodHook/Xposed Java method hooks are unsupported")


BasePlugin = base_plugin
