// SPDX-License-Identifier: GPL-2.0-or-later
#include "plugin_runtime.h"
#include "yougram_plugin.h"

#include <atomic>
#include <cassert>
#include <cstddef>
#include <iostream>
#include <future>
#include <string>
#include <type_traits>

static_assert(std::is_standard_layout<YgHost>::value && std::is_standard_layout<YgPlugin>::value, "C layouts required");
static_assert(offsetof(YgHost, ctx) == sizeof(void*), "SDK ctx offset");
static_assert(offsetof(YgHost, call) == 4 * sizeof(void*), "SDK call offset");
static_assert(offsetof(YgHost, api_minor) == 6 * sizeof(void*), "SDK minor offset");
static_assert(offsetof(YgHost, plugin_id) == 7 * sizeof(void*), "SDK id offset");
static_assert(sizeof(YgHost) == 9 * sizeof(void*) && sizeof(YgPlugin) == 6 * sizeof(void*), "SDK struct size");

int main(int argc, char** argv) {
    assert(argc == 4);
    std::atomic<int> calls{0}, notifications{0}, logs{0};
    std::atomic<bool> blockBackground{false};
    std::promise<void> entered, release;
    auto released = release.get_future().share();
    yougram::Callbacks callbacks;
    callbacks.call = [&](const auto& id, const auto& method, const auto& args) {
        assert(id == "test.fixture"); assert(!args.empty()); ++calls;
        if (method == "get_app_info" && blockBackground.exchange(false)) { entered.set_value(); released.wait(); }
        if (method == "td_call") return std::string(R"({"ok":false,"error":"Unsupported","code":"UNSUPPORTED_API"})");
        return std::string(R"({"ok":true,"result":"2.4"})");
    };
    callbacks.notify = [&](const auto&, const auto& title, const auto& message) {
        assert(title == u8"Тест 😀" && message == u8"Привет 🌍"); ++notifications;
    };
    callbacks.log = [&](const auto&, int level, const auto& message) { assert(level == 1 && message == u8"Загрузка 😀"); ++logs; };
    yougram::Runtime first(callbacks), second(callbacks);
    assert(!first.load("test.fixture", argv[1], "/tmp"));
    assert(second.load("test.fixture", argv[1], "/tmp").code == "PLUGIN_IN_USE");
    blockBackground = true;
    assert(!first.setEnabled("test.fixture", true));
    entered.get_future().get();
    assert(!first.setEnabled("test.fixture", true));
    assert(!first.event("test.fixture", "message_received", u8R"({"text":"Привет 😀"})"));
    auto hook = first.hook("test.fixture", "before_send", "{}");
    assert(!hook.failure && hook.changed && hook.json == u8R"({"text":"Изменено 😀"})");
    assert(first.hook("test.fixture", "before_send", R"({"text":"bad_utf8"})").failure.code == "INVALID_HOOK_RESULT");
    auto unloading = std::async(std::launch::async, [&] { return first.unload("test.fixture"); });
    assert(unloading.wait_for(std::chrono::milliseconds(20)) == std::future_status::timeout);
    release.set_value();
    assert(!unloading.get());
    assert(!first.unload("test.fixture"));
    assert(!second.load("test.fixture", argv[1], "/tmp"));
    assert(!second.unload("test.fixture"));
    assert(first.load("test.old", argv[2], "/tmp").code == "ABI_MISMATCH");
    assert(first.load("test.missing", argv[3], "/tmp").code == "ENTRY_MISSING");
    assert(calls >= 10 && notifications == 1 && logs == 2);
    assert(!yougram::validUtf8("\xc0\x80", 2));
    assert(!yougram::validUtf8("\xed\xa0\x80", 3));
    assert(!yougram::validUtf8("a\0b", 3));
    assert(yougram::validUtf8(u8"😀", 4));
    std::cout << "Native ABI layout, dlopen, lifecycle, callbacks, UTF-8 and unload smoke passed\n";
}
