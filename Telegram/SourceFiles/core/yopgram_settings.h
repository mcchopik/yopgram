// Yopgram Desktop. SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <QtCore/QString>
#include <rpl/producer.h>
#include <cstdint>

class QWidget;

namespace Yopgram {
enum class AppIcon { White, Cyan };
[[nodiscard]] AppIcon SelectedAppIcon();
void SetAppIcon(AppIcon icon);
[[nodiscard]] rpl::producer<> Changes();
[[nodiscard]] bool MessageEventsEnabled();
void SetMessageEventsEnabled(bool enabled);
[[nodiscard]] bool ShowSeconds();
[[nodiscard]] bool ExactCounts();
void InitializeCustomization();
enum class Motion { Scroll, Avatar };
bool MotionEnabled(Motion motion);
void SetMotionEnabled(Motion motion, bool enabled);
int AnimationPercent();
void SetAnimationPercent(int percent);
std::int64_t AnimationDuration(std::int64_t duration);
void SetShowSeconds(bool value);
void SetExactCounts(bool value);
[[nodiscard]] bool AnimationsEnabled();
void SetAnimationsEnabled(bool enabled);
[[nodiscard]] int WindowOpacity();
void SetWindowOpacity(int percent);
[[nodiscard]] int BlurPreset();
void SetBlurPreset(int preset);
void ApplyWindowEffects(QWidget *window);
void RefreshWindowEffects();
void ApplyAmoledTheme();
} // namespace Yopgram
