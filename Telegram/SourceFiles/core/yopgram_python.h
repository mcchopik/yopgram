// Yopgram Desktop. SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include "core/yopgram_plugins.h"

namespace Yopgram {
void StartPythonPlugins();
void StopPythonPlugins();
void DispatchPythonEvent(const QString &event, int account, const QString &payload);
void ImportPythonPlugin(const QString &path);
void SetPythonPluginEnabled(const QString &id, bool enabled);
[[nodiscard]] std::vector<PluginInfo> PythonPlugins();
[[nodiscard]] QString PythonPluginsStatus();
} // namespace Yopgram