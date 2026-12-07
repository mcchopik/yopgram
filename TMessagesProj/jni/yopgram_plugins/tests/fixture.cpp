// SPDX-License-Identifier: GPL-2.0-or-later
// Deliberately independent declarations of the pinned upstream SDK contract.
// The fixture does not include the host's ABI header, so field order mistakes are observable.
#include <cstdint>
#include <cstdlib>
#include <cstring>
#include <atomic>
#include <chrono>
#include <string>
#include <thread>

struct SdkHost {
    uint32_t api_version;
    void* ctx;
    void (*log)(void*, int, const char*);
    void (*notify)(void*, const char*, const char*);
    char* (*call)(void*, const char*, const char*);
    void (*free_string)(char*);
    uint32_t api_minor;
    const char* plugin_id;
    const char* data_dir;
};
struct SdkPlugin {
    uint32_t api_version;
    void (*on_load)(const SdkHost*);
    void (*on_enable)();
    void (*on_disable)();
    void (*on_event)(const char*, const char*);
    char* (*on_hook)(const char*, const char*);
};

namespace {
const SdkHost* host;
std::thread background;
std::atomic<bool> running{false};
std::atomic<bool> callbackDone{false};

std::string call(const char* method, const char* args = "{}") {
    char* response = host->call(host->ctx, method, args);
    if (!response) std::abort();
    std::string result(response);
    host->free_string(response);
    return result;
}

void load(const SdkHost* h) {
    host = h;
    if (h->api_version != 2 || h->api_minor != 4 || !h->ctx || !h->plugin_id || !h->data_dir || !h->free_string) std::abort();
    h->log(h->ctx, 1, u8"Загрузка 😀");
    call("storage_set", R"({"key":"loaded","value":"yes"})");
    if (call("get_app_info").find("2.4") == std::string::npos) std::abort();
}

void enable() {
#ifdef FIXTURE_THROW
    throw 1;
#endif
    call("register_command", R"({"name":"ping","aliases":["p"],"description":"fixture"})");
    call("register_action", R"({"id":"wave","title":"Wave","where":"chat_menu"})");
    call("settings_set", R"({"key":"count","value":4})");
    if (call("td_call").find("UNSUPPORTED_API") == std::string::npos) std::abort();
    host->notify(host->ctx, u8"Тест 😀", u8"Привет 🌍");
    running = true;
    callbackDone = false;
    background = std::thread([] {
        call("get_app_info"); // Exercises JVM AttachCurrentThread on a plugin-created native thread.
        callbackDone = true;
        while (running) std::this_thread::yield();
    });
}

void disable() {
    running = false;
    if (background.joinable()) background.join();
    call("storage_set", R"({"key":"disabled","value":"yes"})");
}

void event(const char* name, const char* json) {
    if (std::strcmp(name, "message_received") == 0) {
        if (!std::strstr(json, u8"Привет 😀")) std::abort();
        call("storage_set", u8R"({"key":"event","value":"Привет 😀"})");
    } else if (std::strcmp(name, "command") == 0) call("storage_set", R"({"key":"command","value":"ping"})");
    else if (std::strcmp(name, "action") == 0) call("storage_set", R"({"key":"action","value":"wave"})");
    else if (std::strcmp(name, "settings_changed") == 0) call("storage_set", R"({"key":"settings_event","value":"yes"})");
}

char* hook(const char*, const char* json) {
    if (std::strstr(json, "slow")) std::this_thread::sleep_for(std::chrono::milliseconds(1700));
    if (std::strstr(json, "bad_json")) return strdup("{broken");
    if (std::strstr(json, "bad_utf8")) return strdup("\xf0\x80\x80\x80");
    if (std::strstr(json, "cancel_me")) return strdup(R"({"cancel":true})");
    return strdup(u8R"({"text":"Изменено 😀"})");
}
}

#ifndef FIXTURE_NO_ENTRY
extern "C" __attribute__((visibility("default"))) const SdkPlugin* yougram_plugin_entry() {
#ifdef FIXTURE_OLD
    static const SdkPlugin plugin{1, load, enable, disable, event, hook};
#else
    static const SdkPlugin plugin{2, load, enable, disable, event, hook};
#endif
    return &plugin;
}
#endif
