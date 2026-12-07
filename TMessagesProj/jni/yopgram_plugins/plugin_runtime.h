// SPDX-License-Identifier: GPL-2.0-or-later
#pragma once

#include <cstddef>
#include <functional>
#include <memory>
#include <string>

namespace yougram {

constexpr std::size_t kMaxPayload = 1024 * 1024;
bool validUtf8(const char* data, std::size_t size) noexcept;

struct Failure {
    std::string code;
    std::string message;
    explicit operator bool() const { return !code.empty(); }
};

struct Callbacks {
    std::function<std::string(const std::string&, const std::string&, const std::string&)> call;
    std::function<void(const std::string&, const std::string&, const std::string&)> notify;
    std::function<void(const std::string&, int, const std::string&)> log;
};

struct HookResult {
    Failure failure;
    bool changed = false;
    std::string json;
};

/**
 * Serializes library entrypoints. Host callbacks do not acquire the invocation mutex.
 * A plugin MUST join its threads in on_disable and retain no host pointers after unload.
 * The ABI has no on_unload; work must start in on_enable, and stop in on_disable.
 */
class Runtime final {
public:
    explicit Runtime(Callbacks callbacks);
    ~Runtime();
    Runtime(const Runtime&) = delete;
    Runtime& operator=(const Runtime&) = delete;
    Failure load(const std::string& id, const std::string& library, const std::string& dataDirectory);
    Failure setEnabled(const std::string& id, bool enabled);
    Failure unload(const std::string& id);
    Failure event(const std::string& id, const std::string& name, const std::string& json);
    HookResult hook(const std::string& id, const std::string& name, const std::string& json);

private:
    struct Impl;
    std::unique_ptr<Impl> impl_;
};

} // namespace yougram
