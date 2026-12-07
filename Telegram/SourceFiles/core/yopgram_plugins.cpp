// Yopgram Desktop. SPDX-License-Identifier: GPL-3.0-or-later
#include "core/yopgram_plugins.h"
#include "core/yopgram_python.h"
#include "core/yopgram_settings.h"
#include "history/history.h"
#include "history/history_item.h"
#include "data/data_peer.h"
#include "main/main_account.h"
#include "main/main_domain.h"
#include "main/main_session.h"

#include "core/application.h"
#include "core/core_settings.h"
#define YG_PLUGIN_HOST
#include "core/yougram_plugin.h"
#include "settings.h"

#include <QtCore/QDebug>
#include <QtCore/QDir>
#include <QtCore/QFile>
#include <QtCore/QFileInfo>
#include <QtCore/QJsonDocument>
#include <QtCore/QJsonArray>
#include <QtCore/QTimer>
#include <QtCore/QCoreApplication>
#include <QtCore/QJsonObject>
#include <QtCore/QLibrary>
#include <QtCore/QRegularExpression>
#include <cstdlib>
#include <cstring>
#include <memory>
#include <rpl/event_stream.h>

namespace Yopgram {
namespace {
struct Loaded {
	QLibrary library;
	QByteArray id;
	QByteArray dataPath;
	YgHost host = {};
	const YgPlugin *api = nullptr;
	bool readMessages = false;
};
std::vector<std::unique_ptr<Loaded>> Active;
std::vector<PluginInfo> Registry;
rpl::event_stream<> PluginEvents;
quint64 Generation = 0;
bool Running = false;

QByteArray EnabledKey(const QString &id) {
	return QByteArray("yopgram/plugin/") + id.toUtf8();
}

void Log(void *, int level, const char *text) {
	qWarning().noquote() << "Yopgram plugin" << level << (text ? text : "");
}

void Notify(void *, const char *title, const char *text) {
	// No account or GUI objects cross the ABI boundary.
	qInfo().noquote() << "Yopgram plugin notification:" << title << text;
}

char *Call(void *, const char *method, const char *) {
	const auto result = (method && std::strcmp(method, "get_app_info") == 0)
		? QByteArray(R"({"app":"Yopgram Desktop","platform":"windows","tdlib":false,"methods":["get_app_info"]})")
		: QByteArray(R"({"error":"UNSUPPORTED_API"})");
	const auto buffer = static_cast<char*>(std::malloc(result.size() + 1));
	if (buffer) {
		std::memcpy(buffer, result.constData(), result.size() + 1);
	}
	return buffer;
}

void FreeString(char *value) {
	std::free(value);
}
} // namespace

QString PluginsDirectory() {
	return cWorkingDir() + QStringLiteral("tdata/yopgram-plugins");
}

rpl::producer<> PluginsChanged() {
	return PluginEvents.events();
}

std::vector<PluginInfo> InstalledPlugins() {
	auto result = Registry;
	const auto python = PythonPlugins();
	result.insert(result.end(), python.begin(), python.end());
	return result;
}

void NotifyPluginsChanged() {
	PluginEvents.fire({});
}

void StopPlugins() {
	Running = false;
	++Generation;
	StopPythonPlugins();
	for (auto i = Active.rbegin(); i != Active.rend(); ++i) {
		if ((*i)->api && (*i)->api->on_disable) {
			(*i)->api->on_disable();
		}
	}
	Active.clear();
	Registry.clear();
}

void ReloadPlugins() {
	StopPlugins();
	const auto root = QDir(PluginsDirectory());
	if (!QDir().mkpath(root.absolutePath())) {
		return;
	}
	const auto manifests = root.entryInfoList(
		{ QStringLiteral("*.json") }, QDir::Files | QDir::NoSymLinks, QDir::Name);
	const auto validId = QRegularExpression(QStringLiteral("^[a-z0-9][a-z0-9_.-]{0,63}$"));
	for (const auto &entry : manifests) {
		if (Registry.size() >= 64 || entry.size() > 65536) {
			continue;
		}
		auto file = QFile(entry.absoluteFilePath());
		if (!file.open(QIODevice::ReadOnly)) {
			continue;
		}
		const auto document = QJsonDocument::fromJson(file.read(65537));
		const auto object = document.object();
		const auto id = object.value(QStringLiteral("id")).toString();
		const auto name = object.value(QStringLiteral("name")).toString();
		const auto dll = object.value(QStringLiteral("library")).toString();
		if (!validId.match(id).hasMatch()
			|| id != entry.completeBaseName()
			|| dll != id + QStringLiteral(".dll")
			|| object.value(QStringLiteral("api_version")).toInt() != 2) {
			continue;
		}
		auto info = PluginInfo{ .id = id, .name = name.isEmpty() ? id : name.left(128) };
		const auto key = EnabledKey(id);
		info.enabled = Core::App().settings().readPref<bool>(key.toStdString(), false);
		if (info.enabled) {
			auto loaded = std::make_unique<Loaded>();
			const auto libraryFile = QFileInfo(root.filePath(dll));
			if (libraryFile.isSymLink() || !libraryFile.isFile()
				|| libraryFile.canonicalPath() != root.canonicalPath()) {
				info.error = QStringLiteral("Missing or invalid DLL");
			} else {
				loaded->library.setFileName(libraryFile.absoluteFilePath());
				const auto entryPoint = reinterpret_cast<YgPluginEntryFn>(
					loaded->library.resolve("yougram_plugin_entry"));
				if (!entryPoint) {
					info.error = loaded->library.errorString();
				} else if (const auto api = entryPoint(); !api || api->api_version != 2) {
					info.error = QStringLiteral("Incompatible Yougram ABI");
				} else {
					loaded->api = api;
					loaded->readMessages = object.value(QStringLiteral("capabilities")).toArray().contains(QJsonValue(QStringLiteral("chat.read")));
					loaded->id = id.toUtf8();
					const auto data = root.filePath(QStringLiteral("data/") + id);
					if (!QDir().mkpath(data)) {
						info.error = QStringLiteral("Cannot create private data directory");
					} else {
						loaded->dataPath = data.toUtf8();
						loaded->host = { 2, loaded.get(), &Log, &Notify, &Call,
							&FreeString, 4, loaded->id.constData(), loaded->dataPath.constData() };
						if (api->on_load) {
							api->on_load(&loaded->host);
						}
						if (api->on_enable) {
							api->on_enable();
						}
						Active.push_back(std::move(loaded));
					}
				}
			}
		}
		Registry.push_back(std::move(info));
	}
	Running = true;
	StartPythonPlugins();
	PluginEvents.fire({});
}

void PublishMessageSnapshot(Main::Session *session, HistoryItem *item, bool edited) {
	if (!Running || !MessageEventsEnabled() || !item || item->id.bare <= 0
		|| item->isService() || item->isScheduled() || item->originalText().text.size() > 8192) {
		return;
	}
	auto index = -1;
	for (const auto &account : session->domain().accounts()) {
		if (account.account.get() == &session->account()) {
			index = account.index;
			break;
		}
	}
	if (index < 0) {
		return;
	}
	const auto peer = item->history()->peer->id;
	const auto dialog = peerToUser(peer)
		? qint64(peerToUser(peer).bare)
		: peerToChat(peer)
		? -qint64(peerToChat(peer).bare)
		: -1000000000000LL - qint64(peerToChannel(peer).bare);
	auto snapshot = QJsonObject();
	snapshot.insert(QStringLiteral("account"), index);
	snapshot.insert(QStringLiteral("account_user_id"), QString::number(session->uniqueId()));
	snapshot.insert(QStringLiteral("chat_id"), dialog);
	snapshot.insert(QStringLiteral("dialog_id"), dialog);
	snapshot.insert(QStringLiteral("message_id"), qint64(item->id.bare));
	snapshot.insert(QStringLiteral("date"), item->date());
	snapshot.insert(QStringLiteral("outgoing"), item->out());
	snapshot.insert(QStringLiteral("text"), item->originalText().text);
	const auto payload = QJsonDocument(snapshot).toJson(QJsonDocument::Compact);
	if (payload.size() > 65536) {
		return;
	}
	const auto event = edited ? QByteArray("message_edited")
		: item->out() ? QByteArray("message_sent") : QByteArray("message_received");
	const auto identity = session->uniqueId();
	const auto generation = Generation;
	// Deliver only detached values after the model finishes updating. Bound queued work.
	static int pending = 0;
	if (pending >= 128) {
		return;
	}
	++pending;
	QTimer::singleShot(0, QCoreApplication::instance(), [=] {
		--pending;
		if (!Running || generation != Generation || !MessageEventsEnabled()) {
			return;
		}
		auto alive = false;
		for (const auto &account : Core::App().domain().accounts()) {
			if (account.index == index && account.account->maybeSession()
				&& account.account->maybeSession()->uniqueId() == identity) {
				alive = true;
				break;
			}
		}
		if (!alive) {
			return;
		}
		for (const auto &loaded : Active) {
			if (loaded->readMessages && loaded->api->on_event) {
				loaded->api->on_event(event.constData(), payload.constData());
			}
		}
		DispatchPythonEvent(event == "message_received" ? QStringLiteral("message")
			: QString::fromLatin1(event), index, QString::fromUtf8(payload));
	});
}

void SetPluginEnabled(const QString &id, bool enabled) {
	if (id.startsWith(QStringLiteral("python:"))) {
		SetPythonPluginEnabled(id.mid(7), enabled);
		return;
	}
	const auto key = EnabledKey(id);
	Core::App().settings().writePref<bool>(key.toStdString(), enabled);
	Core::App().saveSettingsDelayed();
	ReloadPlugins();
}
} // namespace Yopgram