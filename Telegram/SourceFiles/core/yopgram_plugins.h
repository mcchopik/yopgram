// Yopgram Desktop. SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include <QtCore/QString>
#include <vector>
#include <rpl/producer.h>

class HistoryItem;
namespace Main { class Session; }

namespace Yopgram {
struct PluginInfo {
	QString id;
	QString name;
	QString error;
	bool enabled = false;
};
[[nodiscard]] QString PluginsDirectory();
[[nodiscard]] std::vector<PluginInfo> InstalledPlugins();
[[nodiscard]] rpl::producer<> PluginsChanged();
void NotifyPluginsChanged();
void SetPluginEnabled(const QString &id, bool enabled);
void PublishMessageSnapshot(Main::Session *session, HistoryItem *item, bool edited = false);
void ReloadPlugins();
void StopPlugins();
} // namespace Yopgram