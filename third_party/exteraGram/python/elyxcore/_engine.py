# This is the source code of the exteraGram plugins SDK.
#
# We do not and cannot prevent the use of our code,
# but be respectful and credit the original author.
#
# Copyright @exteraGram, 2022-2026
#
# Licensed under the GNU GPL v. 3 or later, with the additional terms
# in ADDITIONAL_TERMS.md at the root of the repository.

from __future__ import annotations

import traceback

from android_utils import log
from com.exteragram.messenger.plugins import PluginsController

from elyxcore._dev_server import ElyxDevServer
from elyxcore._importer import setup as setup_importer, stop as stop_importer
from elyxcore._plugin_engine import ElyxEngine


engine: ElyxEngine | None = None


def _setup():
    global engine

    if engine is not None:
        return

    setup_importer()

    try:
        engine = ElyxEngine.new_instance()
        engine.init(None, True)
        if not engine.inited:
            raise RuntimeError("Structured plugin engine failed to initialize")
        # SDK startup already runs on the plugins queue. Register before its
        # queued restore work, so settings and imports resolve the right engine.
        PluginsController.getEngines().put(ElyxEngine.ID, engine.java)
        engine.checkDevServer()
    except BaseException:
        _stop()
        raise

def _stop():
    global engine

    current = engine
    engine = None

    PluginsController.getEngines().remove(ElyxEngine.ID)

    if current is not None:
        try:
            current.shutdown(None)
        except Exception:
            log("[ElyxCore] Failed to stop engine:\n" + traceback.format_exc())

    ElyxDevServer.teardown()
    stop_importer()
