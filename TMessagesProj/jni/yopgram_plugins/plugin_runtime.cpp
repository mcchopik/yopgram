// SPDX-License-Identifier: GPL-2.0-or-later
// Independent implementation of the Yougram SDK C ABI; attribution in yougram_plugin.h.
#include "plugin_runtime.h"
#include "yougram_plugin.h"

#include <condition_variable>
#include <cstdlib>
#include <cstring>
#include <dlfcn.h>
#include <map>
#include <mutex>
#include <utility>

namespace yougram {

bool validUtf8(const char* data, std::size_t size) noexcept {
    if (!data && size) return false;
    for (std::size_t i = 0; i < size;) {
        const auto first = static_cast<unsigned char>(data[i++]);
        if (first == 0) return false; // C ABI strings cannot carry embedded NULs.
        if (first < 0x80) continue;
        unsigned count, cp, minimum;
        if (first >= 0xc2 && first <= 0xdf) { count = 1; cp = first & 0x1f; minimum = 0x80; }
        else if (first >= 0xe0 && first <= 0xef) { count = 2; cp = first & 0x0f; minimum = 0x800; }
        else if (first >= 0xf0 && first <= 0xf4) { count = 3; cp = first & 7; minimum = 0x10000; }
        else return false;
        if (count > size - i) return false;
        while (count--) {
            const auto next = static_cast<unsigned char>(data[i++]);
            if ((next & 0xc0) != 0x80) return false;
            cp = (cp << 6) | (next & 0x3f);
        }
        if (cp < minimum || cp > 0x10ffff || (cp >= 0xd800 && cp <= 0xdfff)) return false;
    }
    return true;
}

namespace {

constexpr char kHostError[] = "{\"ok\":false,\"error\":\"Host callback failed\",\"code\":\"HOST_ERROR\"}";
constexpr char kStopped[] = "{\"ok\":false,\"error\":\"Plugin is stopping\",\"code\":\"PLUGIN_STOPPED\"}";
std::mutex reservationsMutex;
std::map<std::string, const void*> reservations;
std::map<void*, const void*> libraries;

char* copy(const char* data, std::size_t size) noexcept {
    if (size > kMaxPayload) return nullptr;
    auto* result = static_cast<char*>(std::malloc(size + 1));
    if (!result) return nullptr;
    if (size) std::memcpy(result, data, size);
    result[size] = 0;
    return result;
}

char* literal(const char* data) noexcept { return copy(data, std::strlen(data)); }

bool bounded(const char* text, std::size_t limit, std::string& result) {
    if (!text) { result.clear(); return true; }
    const auto size = strnlen(text, limit + 1);
    if (size > limit || !validUtf8(text, size)) return false;
    result.assign(text, size);
    return true;
}

bool identifier(const std::string& id) {
    if (id.empty() || id.size() > 120) return false;
    for (std::size_t i = 0; i < id.size(); ++i) {
        const char c = id[i];
        if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')) continue;
        if (i && (c == '.' || c == '_' || c == '-')) continue;
        return false;
    }
    return true;
}

struct Plugin {
    std::string id, dataDirectory;
    Callbacks callbacks;
    void* library = nullptr;
    const YgPlugin* api = nullptr;
    YgHost host{};
    bool enabled = false;
    bool reserved = false;
    std::mutex callbackMutex;
    std::condition_variable drained;
    bool accepting = true;
    std::size_t inFlight = 0;

    Plugin(std::string id, std::string data, Callbacks callbacks)
            : id(std::move(id)), dataDirectory(std::move(data)), callbacks(std::move(callbacks)) { }

    ~Plugin() {
        // Called only after on_disable and after host callbacks have drained.
        if (library) {
            void* handle = library;
            dlclose(handle); // Destructors may log, but callback admission is closed.
            std::lock_guard<std::mutex> lock(reservationsMutex);
            auto it = libraries.find(handle);
            if (it != libraries.end() && it->second == this) libraries.erase(it);
        }
        if (reserved) {
            std::lock_guard<std::mutex> lock(reservationsMutex);
            auto it = reservations.find(id);
            if (it != reservations.end() && it->second == this) reservations.erase(it);
        }
    }

    struct Callback {
        Plugin* plugin;
        bool entered = false;
        explicit Callback(void* context) : plugin(static_cast<Plugin*>(context)) {
            std::lock_guard<std::mutex> lock(plugin->callbackMutex);
            if (plugin->accepting) { ++plugin->inFlight; entered = true; }
        }
        ~Callback() {
            if (!entered) return;
            std::lock_guard<std::mutex> lock(plugin->callbackMutex);
            if (--plugin->inFlight == 0) plugin->drained.notify_all();
        }
    };

    void drain() {
        std::unique_lock<std::mutex> lock(callbackMutex);
        accepting = false;
        drained.wait(lock, [this] { return inFlight == 0; });
    }

    Failure disable() {
        if (!enabled) return {};
        enabled = false;
        try { if (api->on_disable) api->on_disable(); }
        catch (...) { return {"PLUGIN_EXCEPTION", "Plugin threw from on_disable"}; }
        return {};
    }

    static char* call(void* ctx, const char* method, const char* args) noexcept {
        try {
            Callback lease(ctx);
            if (!lease.entered) return literal(kStopped);
            Plugin& p = *lease.plugin;
            std::string name, json;
            if (!bounded(method, 64, name) || name.empty() || !bounded(args, kMaxPayload, json)) return literal(kHostError);
            for (char c : name) if ((c < 'a' || c > 'z') && c != '_') return literal(kHostError);
            if (json.empty()) json = "{}";
            if (!p.callbacks.call) return literal(kHostError);
            std::string response = p.callbacks.call(p.id, name, json);
            if (response.size() > kMaxPayload || !validUtf8(response.data(), response.size()) || response.empty()) return literal(kHostError);
            return copy(response.data(), response.size());
        } catch (...) { return literal(kHostError); }
    }

    static void notify(void* ctx, const char* title, const char* message) noexcept {
        try {
            Callback lease(ctx);
            if (!lease.entered) return;
            Plugin& p = *lease.plugin;
            std::string t, m;
            if (bounded(title, 4096, t) && bounded(message, 16384, m) && p.callbacks.notify) p.callbacks.notify(p.id, t, m);
        } catch (...) { }
    }

    static void log(void* ctx, int level, const char* message) noexcept {
        try {
            Callback lease(ctx);
            if (!lease.entered) return;
            Plugin& p = *lease.plugin;
            std::string m;
            if (bounded(message, 16384, m) && p.callbacks.log) p.callbacks.log(p.id, level, m);
        } catch (...) { }
    }

    static void freeString(char* text) noexcept { std::free(text); }
};

} // namespace

struct Runtime::Impl {
    Callbacks callbacks;
    std::mutex invocationMutex;
    std::map<std::string, std::unique_ptr<Plugin>> plugins;
    explicit Impl(Callbacks c) : callbacks(std::move(c)) { }
    ~Impl() {
        for (auto& item : plugins) { item.second->disable(); item.second->drain(); }
        plugins.clear();
    }
};

Runtime::Runtime(Callbacks callbacks) : impl_(new Impl(std::move(callbacks))) { }
Runtime::~Runtime() = default;

Failure Runtime::load(const std::string& id, const std::string& library, const std::string& dataDirectory) {
    std::lock_guard<std::mutex> lock(impl_->invocationMutex);
    if (!identifier(id) || library.empty() || library[0] != '/' || dataDirectory.empty() || dataDirectory[0] != '/') return {"INVALID_ARGUMENT", "Invalid plugin id or absolute library/data path"};
    if (impl_->plugins.count(id)) return {"ALREADY_LOADED", "Plugin is already loaded"};
    auto p = std::make_unique<Plugin>(id, dataDirectory, impl_->callbacks);
    {
        std::lock_guard<std::mutex> reservation(reservationsMutex);
        if (reservations.count(id)) return {"PLUGIN_IN_USE", "Plugin is loaded by another account manager"};
        reservations.emplace(id, p.get());
        p->reserved = true;
    }
    dlerror();
    p->library = dlopen(library.c_str(), RTLD_NOW | RTLD_LOCAL);
    if (!p->library) return {"DLOPEN_FAILED", "Could not load plugin library (check ELF dependencies and process ABI)"};
    {
        std::lock_guard<std::mutex> reservation(reservationsMutex);
        if (libraries.count(p->library)) return {"PLUGIN_IN_USE", "This native library is already loaded"};
        libraries.emplace(p->library, p.get());
    }
    dlerror();
    auto entry = reinterpret_cast<YgPluginEntryFn>(dlsym(p->library, "yougram_plugin_entry"));
    if (!entry || dlerror()) return {"ENTRY_MISSING", "Library does not export yougram_plugin_entry"};
    try { p->api = entry(); }
    catch (...) { return {"PLUGIN_EXCEPTION", "Plugin threw from yougram_plugin_entry"}; }
    if (!p->api || p->api->api_version != YG_PLUGIN_API_VERSION) return {"ABI_MISMATCH", "Plugin ABI major must be 2"};
    p->host = {YG_PLUGIN_API_VERSION, p.get(), Plugin::log, Plugin::notify, Plugin::call, Plugin::freeString,
               YG_PLUGIN_API_MINOR, p->id.c_str(), p->dataDirectory.c_str()};
    // Insert before on_load so failure cleanup and host storage initialization have one owner.
    Plugin* active = p.get();
    impl_->plugins.emplace(id, std::move(p));
    try { if (active->api->on_load) active->api->on_load(&active->host); }
    catch (...) {
        try { if (active->api->on_disable) active->api->on_disable(); } catch (...) { }
        active->drain();
        impl_->plugins.erase(id);
        return {"PLUGIN_EXCEPTION", "Plugin threw from on_load"};
    }
    return {};
}

Failure Runtime::setEnabled(const std::string& id, bool enabled) {
    std::lock_guard<std::mutex> lock(impl_->invocationMutex);
    auto it = impl_->plugins.find(id);
    if (it == impl_->plugins.end()) return {"NOT_LOADED", "Plugin is not loaded"};
    Plugin& p = *it->second;
    if (!enabled) return p.disable();
    if (p.enabled) return {};
    p.enabled = true;
    try { if (p.api->on_enable) p.api->on_enable(); }
    catch (...) { p.disable(); return {"PLUGIN_EXCEPTION", "Plugin threw from on_enable"}; }
    return {};
}

Failure Runtime::unload(const std::string& id) {
    std::lock_guard<std::mutex> lock(impl_->invocationMutex);
    auto it = impl_->plugins.find(id);
    if (it == impl_->plugins.end()) return {};
    Failure failure = it->second->disable();
    it->second->drain();
    impl_->plugins.erase(it);
    return failure;
}

Failure Runtime::event(const std::string& id, const std::string& name, const std::string& json) {
    std::lock_guard<std::mutex> lock(impl_->invocationMutex);
    auto it = impl_->plugins.find(id);
    if (it == impl_->plugins.end()) return {"NOT_LOADED", "Plugin is not loaded"};
    Plugin& p = *it->second;
    if (!p.enabled || !p.api->on_event) return {};
    try { p.api->on_event(name.c_str(), json.c_str()); }
    catch (...) { return {"PLUGIN_EXCEPTION", "Plugin threw from on_event"}; }
    return {};
}

HookResult Runtime::hook(const std::string& id, const std::string& name, const std::string& json) {
    std::lock_guard<std::mutex> lock(impl_->invocationMutex);
    auto it = impl_->plugins.find(id);
    if (it == impl_->plugins.end()) return {{"NOT_LOADED", "Plugin is not loaded"}, false, {}};
    Plugin& p = *it->second;
    if (!p.enabled || !p.api->on_hook) return {};
    try {
        std::unique_ptr<char, decltype(&std::free)> result(p.api->on_hook(name.c_str(), json.c_str()), &std::free);
        if (!result) return {};
        std::string out;
        if (!bounded(result.get(), kMaxPayload, out)) return {{"INVALID_HOOK_RESULT", "Hook result exceeds size limit or is not UTF-8"}, false, {}};
        return {{}, true, std::move(out)};
    } catch (...) { return {{"PLUGIN_EXCEPTION", "Plugin threw from on_hook"}, false, {}}; }
}

} // namespace yougram
