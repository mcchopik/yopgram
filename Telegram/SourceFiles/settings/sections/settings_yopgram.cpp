// Yopgram Desktop. SPDX-License-Identifier: GPL-3.0-or-later
#include "settings/sections/settings_yopgram.h"

#include "core/application.h"
#include "core/core_settings.h"
#include "core/yopgram_settings.h"
#include "core/yopgram_plugins.h"
#include "core/yopgram_python.h"
#include "lang/lang_keys.h"
#include "settings/sections/settings_main.h"
#include "settings/sections/settings_active_sessions.h"
#include "settings/settings_builder.h"
#include "settings/settings_common_session.h"
#include "ui/widgets/buttons.h"
#include "ui/boxes/confirm_box.h"
#include "window/window_session_controller.h"
#include "main/main_session.h"
#include "main/main_session_settings.h"
#include "ui/wrap/vertical_layout.h"
#include "ui/vertical_list.h"
#include "styles/style_menu_icons.h"
#include "styles/style_settings.h"

#include <algorithm>
#include <QtCore/QUrl>
#include <QtGui/QDesktopServices>
#include <QtWidgets/QFileDialog>

namespace Settings {
namespace {
using namespace Builder;

template <typename Callback>
auto Value(Callback callback) {
	return rpl::single(callback()) | rpl::then(Yopgram::Changes() | rpl::map(callback));
}

template <typename Callback>
auto PluginValue(const QString &id, Callback callback) {
	const auto read = [=] {
		for (const auto &item : Yopgram::InstalledPlugins()) {
			if (item.id == id) {
				return callback(item);
			}
		}
		return callback(Yopgram::PluginInfo());
	};
	return rpl::single(read()) | rpl::then(Yopgram::PluginsChanged() | rpl::map(read));
}

class YopgramSection final : public Section<YopgramSection> {
public:
	YopgramSection(QWidget *parent, not_null<Window::SessionController*> controller);
	rpl::producer<QString> title() override {
		return tr::lng_yopgram_settings();
	}
};

const auto kMeta = BuildHelper({
	.id = YopgramSection::Id(),
	.parentId = MainId(),
	.title = &tr::lng_yopgram_settings,
	.icon = &st::menuIconManage,
}, [](SectionBuilder &builder) {
	builder.addSubsectionTitle(tr::lng_yopgram_app_icons());
	for (const auto icon : { Yopgram::AppIcon::White, Yopgram::AppIcon::Cyan }) {
		builder.addButton({
			.id = icon == Yopgram::AppIcon::White ? u"yopgram/icon-white"_q : u"yopgram/icon-cyan"_q,
			.title = icon == Yopgram::AppIcon::White ? tr::lng_yopgram_icon_white() : tr::lng_yopgram_icon_cyan(),
			.toggled = Value([=] { return Yopgram::SelectedAppIcon() == icon; }),
			.onClick = [=] { Yopgram::SetAppIcon(icon); },
			.keywords = { u"app icon"_q, u"launcher"_q, u"avatar"_q },
		});
	}
	builder.addDividerText(tr::lng_yopgram_icons_info());
	builder.addButton({
		.id = u"yopgram/amoled"_q,
		.title = tr::lng_yopgram_amoled(),
		.onClick = [] { Yopgram::ApplyAmoledTheme(); },
		.keywords = { u"black"_q, u"theme"_q },
	});
	builder.addButton({
		.id = u"yopgram/opacity"_q,
		.title = tr::lng_yopgram_opacity(),
		.label = Value([] { return QString::number(Yopgram::WindowOpacity()) + '%'; }),
		.onClick = [] {
			const auto value = Yopgram::WindowOpacity();
			Yopgram::SetWindowOpacity(value <= 70 ? 100 : value - 10);
		},
		.keywords = { u"transparency"_q, u"glass"_q },
	});
	builder.addButton({
		.id = u"yopgram/blur"_q,
		.title = tr::lng_yopgram_blur(),
		.label = Value([] { return QString::number(Yopgram::BlurPreset()); }),
		.onClick = [] { Yopgram::SetBlurPreset((Yopgram::BlurPreset() + 1) % 5); },
	});
	builder.addButton({
		.id = u"yopgram/animations"_q,
		.title = tr::lng_yopgram_animations(),
		.toggled = Value([] { return Yopgram::AnimationsEnabled(); }),
		.onClick = [] { Yopgram::SetAnimationsEnabled(!Yopgram::AnimationsEnabled()); },
	});
	builder.addButton({
		.id = u"yopgram/seconds"_q,
		.title = tr::lng_yopgram_seconds(),
		.toggled = Value([] { return Yopgram::ShowSeconds(); }),
		.onClick = [] { Yopgram::SetShowSeconds(!Yopgram::ShowSeconds()); },
	});
	builder.addButton({
		.id = u"yopgram/counts"_q,
		.title = tr::lng_yopgram_counts(),
		.toggled = Value([] { return Yopgram::ExactCounts(); }),
		.onClick = [] { Yopgram::SetExactCounts(!Yopgram::ExactCounts()); },
	});
	const auto session = builder.session();
	builder.addButton({
		.id = u"yopgram/hide-phone"_q,
		.title = tr::lng_yopgram_hide_phone(),
		.toggled = session->settings().phoneNumberHiddenValue(),
		.onClick = [=] {
			session->settings().setPhoneNumberHidden(!session->settings().phoneNumberHidden());
			session->saveSettingsDelayed();
		},
	});
	builder.addSectionButton({
		.title = tr::lng_settings_device_name(),
		.targetSection = SessionsId(),
		.icon = { &st::menuIconManage },
		.keywords = { u"device"_q, u"name"_q },
	});
	builder.addButton({
		.id = u"yopgram/duration"_q,
		.title = tr::lng_yopgram_duration(),
		.label = Value([] { return QString::number(Yopgram::AnimationPercent()) + '%'; }),
		.onClick = [] {
			const auto value = Yopgram::AnimationPercent();
			Yopgram::SetAnimationPercent(value >= 200 ? 50 : value + 50);
		},
	});
	for (const auto motion : { Yopgram::Motion::Scroll, Yopgram::Motion::Avatar }) {
		builder.addButton({
			.id = motion == Yopgram::Motion::Scroll ? u"yopgram/scroll"_q : u"yopgram/avatar"_q,
			.title = motion == Yopgram::Motion::Scroll ? tr::lng_yopgram_scroll() : tr::lng_yopgram_avatar(),
			.toggled = Value([=] { return Yopgram::MotionEnabled(motion); }),
			.onClick = [=] { Yopgram::SetMotionEnabled(motion, !Yopgram::MotionEnabled(motion)); },
		});
	}
	builder.addDividerText(tr::lng_yopgram_effects_info());
	builder.addButton({
		.id = u"yopgram/plugins-folder"_q,
		.title = tr::lng_yopgram_plugins_folder(),
		.onClick = [] {
			QDesktopServices::openUrl(QUrl::fromLocalFile(Yopgram::PluginsDirectory()));
		},
	});
	builder.addButton({
		.id = u"yopgram/plugins-reload"_q,
		.title = tr::lng_yopgram_plugins_reload(),
		.onClick = [] { Yopgram::ReloadPlugins(); },
	});
	builder.addButton({
		.id = u"yopgram/python"_q,
		.title = tr::lng_yopgram_import_python(),
		.label = rpl::single(Yopgram::PythonPluginsStatus()) | rpl::then(
			Yopgram::PluginsChanged() | rpl::map([] { return Yopgram::PythonPluginsStatus(); })),
		.onClick = [] {
			const auto path = QFileDialog::getOpenFileName(
				nullptr, tr::lng_yopgram_import_python(tr::now), QString(),
				QStringLiteral("Yopgram Python plugins (*.plugin *.zip)"));
			if (!path.isEmpty()) {
				Yopgram::ImportPythonPlugin(path);
			}
		},
	});
	builder.addButton({
		.id = u"yopgram/message-events"_q,
		.title = tr::lng_yopgram_message_events(),
		.toggled = Value([] { return Yopgram::MessageEventsEnabled(); }),
		.onClick = [] { Yopgram::SetMessageEventsEnabled(!Yopgram::MessageEventsEnabled()); },
	});
	builder.addDividerText(tr::lng_yopgram_plugins_info());
	builder.addButton({
		.id = u"yopgram/community"_q,
		.title = tr::lng_yopgram_community(),
		.onClick = [] { QDesktopServices::openUrl(QUrl(u"https://t.me/yopgram"_q)); },
	});
	builder.addButton({
		.id = u"yopgram/modules-community"_q,
		.title = tr::lng_yopgram_modules_community(),
		.onClick = [] { QDesktopServices::openUrl(QUrl(u"https://t.me/Yopgrammodules"_q)); },
	});
	// Indexing must never load DLLs or create files.
	if (builder.container()) {
		for (const auto &plugin : Yopgram::InstalledPlugins()) {
			builder.addButton({
				.id = u"yopgram/plugin/"_q + plugin.id,
				.title = rpl::single(plugin.name),
				.label = PluginValue(plugin.id, [](const auto &item) { return item.error; }),
				.toggled = PluginValue(plugin.id, [](const auto &item) { return item.enabled; }),
				.onClick = [id = plugin.id, controller = builder.controller()] {
					const auto list = Yopgram::InstalledPlugins();
					const auto i = std::find_if(list.begin(), list.end(), [&](const auto &item) {
						return item.id == id;
					});
					if (i == list.end()) {
						return;
					} else if (i->enabled) {
						Yopgram::SetPluginEnabled(id, false);
						return;
					}
					controller->show(Ui::MakeConfirmBox({
						.text = tr::lng_yopgram_plugins_info(),
						.confirmed = [=](Fn<void()> close) {
							close();
							Yopgram::SetPluginEnabled(id, true);
						},
						.confirmText = tr::lng_yopgram_enable_plugin(),
					}));
				},
			});
		}
	}
});

YopgramSection::YopgramSection(
	QWidget *parent,
	not_null<Window::SessionController*> controller)
: Section(parent, controller) {
	const auto content = Ui::CreateChild<Ui::VerticalLayout>(this);
	build(content, kMeta.build);
	Ui::ResizeFitChild(this, content);
}
} // namespace

Type YopgramId() {
	return YopgramSection::Id();
}
} // namespace Settings
