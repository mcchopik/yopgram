// SPDX-License-Identifier: GPL-3.0-or-later
#include "core/yougram_plugin.h"

namespace {
const YgHost *Host = nullptr;
void Load(const YgHost *host) { Host = host; }
void Enable() { Host->log(Host->ctx, YG_LOG_INFO, "Hello from Yopgram on Windows"); }
void Disable() { Host = nullptr; }
void Event(const char *event, const char *) {
	Host->log(Host->ctx, YG_LOG_INFO, event);
}
const YgPlugin Plugin = { YG_PLUGIN_API_VERSION, &Load, &Enable, &Disable, &Event, nullptr };
} // namespace

extern "C" YG_EXPORT const YgPlugin *yougram_plugin_entry(void) { return &Plugin; }