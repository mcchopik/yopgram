// Yopgram Desktop. SPDX-License-Identifier: GPL-3.0-or-later
#include "core/yopgram_settings.h"

#include "core/application.h"
#include "core/core_settings.h"
#include "window/themes/window_theme.h"
#include "ui/power_saving.h"
#include "lang/lang_tag.h"

#include <QtCore/QLibrary>
#include <QtCore/QPropertyAnimation>
#include <QtCore/QEasingCurve>
#include <QtWidgets/QApplication>
#include <QtWidgets/QWidget>
#include <algorithm>
#include <atomic>
#include <rpl/event_stream.h>

#ifdef Q_OS_WIN
#include <windows.h>
#include <dwmapi.h>
#endif

namespace Yopgram {
namespace {
rpl::event_stream<> Events;
bool Seconds = false;
std::atomic<bool> Counts = false;
bool MessageEvents = false;
bool Scroll = true;
bool Avatar = true;
int DurationPercent = 100;
AppIcon Icon = AppIcon::White;
constexpr auto kAnimations = "yopgram/animations";
constexpr auto kOpacity = "yopgram/opacity";
constexpr auto kBlur = "yopgram/blur";
} // namespace

rpl::producer<> Changes() {
	return Events.events();
}

bool ShowSeconds() { return Seconds; }
bool ExactCounts() { return Counts; }

AppIcon SelectedAppIcon() {
	return Icon;
}

void SetAppIcon(AppIcon icon) {
	if ((icon != AppIcon::White && icon != AppIcon::Cyan) || Icon == icon) {
		return;
	}
	Icon = icon;
	Core::App().settings().writePref<bool>("yopgram/cyan-icon", icon == AppIcon::Cyan);
	Core::App().saveSettingsDelayed();
	Core::App().refreshApplicationIcon();
	Events.fire({});
}

void InitializeCustomization() {
	Icon = Core::App().settings().readPref<bool>("yopgram/cyan-icon", false)
		? AppIcon::Cyan : AppIcon::White;
	Core::App().refreshApplicationIcon();
	MessageEvents = Core::App().settings().readPref<bool>("yopgram/message-events", false);
	Scroll = Core::App().settings().readPref<bool>("yopgram/scroll", true);
	Avatar = Core::App().settings().readPref<bool>("yopgram/avatar", true);
	DurationPercent = std::clamp(Core::App().settings().readPref<int>("yopgram/duration", 100), 50, 200);
	Seconds = Core::App().settings().readPref<bool>("yopgram/seconds", false);
	Counts = Core::App().settings().readPref<bool>("yopgram/counts", false);
	Lang::SetExactCountsEnabled(Counts);
}

bool MessageEventsEnabled() { return MessageEvents; }

void SetMessageEventsEnabled(bool enabled) {
	MessageEvents = enabled;
	Core::App().settings().writePref<bool>("yopgram/message-events", enabled);
	Core::App().saveSettingsDelayed();
	Events.fire({});
}

bool MotionEnabled(Motion motion) {
	return (motion == Motion::Scroll) ? Scroll : Avatar;
}

void SetMotionEnabled(Motion motion, bool enabled) {
	const auto key = (motion == Motion::Scroll) ? "yopgram/scroll" : "yopgram/avatar";
	((motion == Motion::Scroll) ? Scroll : Avatar) = enabled;
	Core::App().settings().writePref<bool>(key, enabled);
	Core::App().saveSettingsDelayed();
	Events.fire({});
}

int AnimationPercent() { return DurationPercent; }

void SetAnimationPercent(int percent) {
	DurationPercent = std::clamp(percent, 50, 200);
	Core::App().settings().writePref<int>("yopgram/duration", DurationPercent);
	Core::App().saveSettingsDelayed();
	Events.fire({});
}

std::int64_t AnimationDuration(std::int64_t duration) {
	return std::max<std::int64_t>(1, duration * DurationPercent / 100);
}

void SetShowSeconds(bool value) {
	Seconds = value;
	Core::App().settings().writePref<bool>("yopgram/seconds", value);
	Core::App().saveSettingsDelayed();
	Events.fire({});
}

void SetExactCounts(bool value) {
	Counts = value;
	Lang::SetExactCountsEnabled(value);
	Core::App().settings().writePref<bool>("yopgram/counts", value);
	Core::App().saveSettingsDelayed();
	Events.fire({});
}

bool AnimationsEnabled() {
	return Core::App().settings().readPref<bool>(kAnimations, true);
}

void SetAnimationsEnabled(bool enabled) {
	Core::App().settings().writePref<bool>(kAnimations, enabled);
	PowerSaving::SetYopgramAnimationsEnabled(enabled);
	Core::App().saveSettingsDelayed();
	Events.fire({});
}

int WindowOpacity() {
	return std::clamp(Core::App().settings().readPref<int>(kOpacity, 100), 70, 100);
}

void SetWindowOpacity(int percent) {
	Core::App().settings().writePref<int>(kOpacity, std::clamp(percent, 70, 100));
	Core::App().saveSettingsDelayed();
	Events.fire({});
	RefreshWindowEffects();
}

int BlurPreset() {
	return std::clamp(Core::App().settings().readPref<int>(kBlur, 4), 0, 4);
}

void SetBlurPreset(int preset) {
	Core::App().settings().writePref<int>(kBlur, std::clamp(preset, 0, 4));
	Core::App().saveSettingsDelayed();
	Events.fire({});
	RefreshWindowEffects();
}

void ApplyWindowEffects(QWidget *window) {
	window->setProperty("yopgramMainWindow", true);
	const auto targetOpacity = WindowOpacity() / 100.;
	if (window->isVisible() && AnimationsEnabled()) {
		if (const auto previous = window->findChild<QPropertyAnimation*>(
				QStringLiteral("yopgramOpacityTransition"), Qt::FindDirectChildrenOnly)) {
			previous->stop();
			delete previous;
		}
		const auto animation = new QPropertyAnimation(window, "windowOpacity", window);
		animation->setObjectName(QStringLiteral("yopgramOpacityTransition"));
		animation->setDuration(int(AnimationDuration(240)));
		animation->setStartValue(window->windowOpacity());
		animation->setEndValue(targetOpacity);
		animation->setEasingCurve(QEasingCurve::InOutCubic);
		animation->start(QAbstractAnimation::DeleteWhenStopped);
	} else {
		window->setWindowOpacity(targetOpacity);
	}
#ifdef Q_OS_WIN
	// Windows 10 and Windows 11 both support the composition attribute API.
	// It is the only reliable way to get a visible acrylic/frosted surface on
	// Windows 10, while the DWM system backdrop remains the Windows 11 fallback.
	struct AccentPolicy {
		DWORD state;
		DWORD flags;
		DWORD gradientColor;
		DWORD animationId;
	};
	struct WindowCompositionAttributeData {
		DWORD attribute;
		PVOID data;
		SIZE_T sizeOfData;
	};
	using SetWindowCompositionAttribute = BOOL (WINAPI *)(
		HWND,
		WindowCompositionAttributeData *);
	constexpr DWORD kWcaAccentPolicy = 19;
	constexpr DWORD kAccentDisabled = 0;
	constexpr DWORD kAccentBlurBehind = 3;
	constexpr DWORD kAccentAcrylicBlurBehind = 4;
	const auto hwnd = reinterpret_cast<HWND>(window->winId());
	const auto accent = reinterpret_cast<SetWindowCompositionAttribute>(
		QLibrary::resolve(QStringLiteral("user32"), "SetWindowCompositionAttribute"));
	if (accent) {
		const auto preset = BlurPreset();
		const auto alpha = DWORD(std::clamp(
			WindowOpacity() * 255 / 100,
			150,
			255));
		const auto state = (preset == 0)
			? kAccentDisabled
			: (preset >= 3 ? kAccentAcrylicBlurBehind : kAccentBlurBehind);
		AccentPolicy policy{
			.state = state,
			.flags = 2,
			.gradientColor = (alpha << 24) | 0x161B26,
			.animationId = 0,
		};
		WindowCompositionAttributeData data{
			.attribute = kWcaAccentPolicy,
			.data = &policy,
			.sizeOfData = sizeof(policy),
		};
		accent(hwnd, &data);
	}
	// Windows 11 22H2+ also exposes DWMWA_SYSTEMBACKDROP_TYPE.  Keep it as
	// a fallback for hosts where the accent API is unavailable.
	using SetAttribute = HRESULT (WINAPI *)(HWND, DWORD, LPCVOID, DWORD);
	static const auto setAttribute = reinterpret_cast<SetAttribute>(
		QLibrary::resolve(QStringLiteral("dwmapi"), "DwmSetWindowAttribute"));
	if (setAttribute) {
		const auto preset = BlurPreset();
		const int backdrop = (preset == 0) ? 1 : (preset >= 3 ? 3 : 2);
		setAttribute(reinterpret_cast<HWND>(window->winId()), 38,
			&backdrop, sizeof(backdrop));
	}
#endif
}

void RefreshWindowEffects() {
	for (const auto window : QApplication::topLevelWidgets()) {
		if (window->property("yopgramMainWindow").toBool()) {
			ApplyWindowEffects(window);
		}
	}
}

void ApplyAmoledTheme() {
	if (Window::Theme::Apply(QStringLiteral(":/gui/yopgram-amoled.tdesktop-theme"))) {
		Window::Theme::KeepApplied();
	}
}
} // namespace Yopgram
