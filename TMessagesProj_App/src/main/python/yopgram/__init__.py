"""Yopgram plugin API, compatible with the bundled exteraGram SDK.

Use BasePlugin for existing plugins or YopgramPlugin for new ones. Both names
refer to the same base class, so hook discovery and lifecycle cleanup are shared.
"""

from base_plugin import (
    AppEvent, BasePlugin, HookResult, HookStrategy, MenuItemData, MenuItemType,
    MethodHook, MethodReplacement, PluginError,
)
from android_utils import run_on_ui_thread
from client_utils import get_client, get_last_fragment, run_on_queue
from hook_utils import find_class, get_private_field, set_private_field

YopgramPlugin = BasePlugin
__version__ = "1.0.0"
