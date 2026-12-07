// Yopgram Desktop. SPDX-License-Identifier: GPL-3.0-or-later
#include "core/yopgram_python.h"

#include "settings.h"
#include <QtCore/QDir>
#include <QtCore/QDebug>
#include <QtCore/QFile>
#include <QtCore/QFileInfo>
#include <QtCore/QJsonArray>
#include <QtCore/QJsonDocument>
#include <QtCore/QJsonObject>
#include <QtCore/QProcess>
#include <QtCore/QSaveFile>
#include <QtCore/QTimer>
#include <memory>

namespace Yopgram {
namespace {
constexpr auto kMaxResponse = 2 * 1024 * 1024;
constexpr auto kMaxCommand = 128 * 1024;

class PythonHost final : public QObject {
public:
	PythonHost() {
		_timeout.setSingleShot(true);
		QObject::connect(&_timeout, &QTimer::timeout, this, [=] {
			fail(QStringLiteral("Python plugin timed out; host stopped"));
		});
		QObject::connect(&_process, &QProcess::started, this, [=] {
			command(QStringLiteral("initialize"), {});
		});
		QObject::connect(&_process, &QProcess::readyReadStandardOutput, this, [=] {
			read();
		});
		QObject::connect(&_process, &QProcess::readyReadStandardError, this, [=] {
			// Drain output so a noisy plugin cannot fill a pipe and block the host.
			const auto bytes = _process.readAllStandardError();
			if (!bytes.isEmpty()) {
				qWarning().noquote() << QString::fromUtf8(bytes.left(8192));
			}
		});
		QObject::connect(&_process, &QProcess::errorOccurred, this, [=](QProcess::ProcessError) {
			fail(_process.errorString());
		});
		QObject::connect(&_process, &QProcess::finished, this, [=](int, QProcess::ExitStatus) {
			if (!_stopping) {
				fail(QStringLiteral("Python plugin host exited"));
			}
		});
	}

	~PythonHost() override {
		_stopping = true;
		_process.disconnect(this);
		_timeout.stop();
		if (_process.state() != QProcess::NotRunning) {
			const auto request = QByteArray("{\"operation\":\"shutdown\"}\n");
			_process.write(request);
			_process.closeWriteChannel();
			if (!_process.waitForFinished(1000)) {
				_process.kill();
				_process.waitForFinished(1000);
			}
		}
	}

	void start() {
		const auto python = qEnvironmentVariable("YOPGRAM_PLUGIN_PYTHON");
		if (python.isEmpty() || !QFileInfo(python).isAbsolute() || !QFileInfo(python).isFile()) {
			_status = QStringLiteral("Set YOPGRAM_PLUGIN_PYTHON to a CPython 3.11+ executable");
			return;
		}
		const auto scripts = cWorkingDir() + QStringLiteral("tdata/yopgram-python-host/");
		const auto files = {
			QStringLiteral("worker.py"),
			QStringLiteral("yopgram_extera/__init__.py"),
			QStringLiteral("yopgram_extera/base_plugin.py"),
			QStringLiteral("yopgram_extera/runtime.py"),
		};
		for (const auto &name : files) {
			const auto target = scripts + name;
			if (!QDir().mkpath(QFileInfo(target).absolutePath())) {
				_status = QStringLiteral("Cannot create Python host directory");
				return;
			}
			auto source = QFile(QStringLiteral(":/gui/yopgram/python/") + name);
			auto output = QSaveFile(target);
			if (!source.open(QIODevice::ReadOnly) || !output.open(QIODevice::WriteOnly)) {
				_status = QStringLiteral("Cannot extract Python host resources");
				return;
			}
			const auto bytes = source.readAll();
			if (output.write(bytes) != bytes.size() || !output.commit()) {
				_status = QStringLiteral("Cannot write Python host resources");
				return;
			}
		}
		_status = QStringLiteral("Starting Python host");
		_process.setProgram(python);
		_process.setArguments({ QStringLiteral("-I"), QStringLiteral("-u"),
			scripts + QStringLiteral("worker.py"),
			cWorkingDir() + QStringLiteral("tdata/yopgram-python-plugins") });
		_process.start();
		_timeout.start(30000);
	}

	void command(const QString &operation, const QJsonObject &args) {
		if (_process.state() != QProcess::Running || _pending >= 32 || _stopping) {
			return;
		}
		auto object = QJsonObject();
		object.insert(QStringLiteral("operation"), operation);
		object.insert(QStringLiteral("args"), args);
		const auto bytes = QJsonDocument(object).toJson(QJsonDocument::Compact) + '\n';
		if (bytes.size() > kMaxCommand || _process.write(bytes) != bytes.size()) {
			fail(QStringLiteral("Cannot send Python command"));
			return;
		}
		if (++_pending == 1) {
			_timeout.start(30000);
		}
	}

	std::vector<PluginInfo> plugins() const { return _plugins; }
	QString status() const { return _status; }

private:
	void fail(const QString &error) {
		if (_stopping) {
			return;
		}
		_stopping = true;
		_timeout.stop();
		_status = error.left(1024);
		_plugins.clear();
		_process.kill();
		NotifyPluginsChanged();
	}

	void read() {
		_buffer += _process.readAllStandardOutput();
		if (_buffer.size() > kMaxResponse + 1) {
			fail(QStringLiteral("Oversized Python response"));
			return;
		}
		while (_buffer.contains('\n')) {
			const auto newline = _buffer.indexOf('\n');
			const auto line = _buffer.left(newline);
			_buffer.remove(0, newline + 1);
			const auto document = QJsonDocument::fromJson(line);
			if (!document.isObject() || _pending <= 0) {
				fail(QStringLiteral("Invalid Python response"));
				return;
			}
			--_pending;
			const auto object = document.object();
			const auto response = object.value(QStringLiteral("response")).toObject();
			_status = response.value(QStringLiteral("ok")).toBool()
				? QStringLiteral("Python host ready")
				: response.value(QStringLiteral("error")).toString().right(1024);
			_plugins.clear();
			const auto list = object.value(QStringLiteral("plugins")).toArray();
			for (const auto &value : list) {
				if (_plugins.size() >= 64) {
					break;
				}
				const auto item = value.toObject();
				_plugins.push_back({
					.id = QStringLiteral("python:") + item.value(QStringLiteral("id")).toString(),
					.name = item.value(QStringLiteral("name")).toString(),
					.error = item.value(QStringLiteral("last_error")).toString().right(1024),
					.enabled = item.value(QStringLiteral("enabled")).toBool(),
				});
			}
			NotifyPluginsChanged();
		}
		if (_pending) {
			_timeout.start(30000);
		} else {
			_timeout.stop();
		}
	}

	QProcess _process;
	QTimer _timeout;
	QByteArray _buffer;
	std::vector<PluginInfo> _plugins;
	QString _status;
	int _pending = 0;
	bool _stopping = false;
};
std::unique_ptr<PythonHost> Host;
} // namespace

void StartPythonPlugins() {
	Host = std::make_unique<PythonHost>();
	Host->start();
	NotifyPluginsChanged();
}

void StopPythonPlugins() { Host = nullptr; }

void DispatchPythonEvent(const QString &event, int account, const QString &payload) {
	if (Host) {
		auto args = QJsonObject();
		args.insert(QStringLiteral("event"), event);
		args.insert(QStringLiteral("account"), account);
		args.insert(QStringLiteral("payload_json"), payload);
		Host->command(QStringLiteral("dispatch"), args);
	}
}

void ImportPythonPlugin(const QString &path) {
	if (Host) {
		auto args = QJsonObject();
		args.insert(QStringLiteral("path"), path);
		Host->command(QStringLiteral("install"), args);
	}
}

void SetPythonPluginEnabled(const QString &id, bool enabled) {
	if (Host) {
		auto args = QJsonObject();
		args.insert(QStringLiteral("id"), id);
		Host->command(enabled ? QStringLiteral("enable") : QStringLiteral("disable"), args);
	}
}

std::vector<PluginInfo> PythonPlugins() {
	return Host ? Host->plugins() : std::vector<PluginInfo>();
}

QString PythonPluginsStatus() {
	return Host ? Host->status() : QStringLiteral("Python host is stopped");
}
} // namespace Yopgram