// SPDX-License-Identifier: GPL-2.0-or-later
#include "plugin_runtime.h"

#include <jni.h>
#include <atomic>
#include <cstring>
#include <map>
#include <memory>
#include <mutex>
#include <new>
#include <string>

namespace {

using yougram::Failure;
constexpr char kCallbackFailure[] = "{\"ok\":false,\"error\":\"Java host callback failed\",\"code\":\"HOST_ERROR\"}";

struct AttachedEnv {
    JavaVM* vm;
    JNIEnv* env = nullptr;
    bool attached = false;
    explicit AttachedEnv(JavaVM* vm) : vm(vm) {
        jint status = vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6);
        if (status == JNI_EDETACHED) {
#if defined(__ANDROID__)
            attached = vm->AttachCurrentThread(&env, nullptr) == JNI_OK;
#else
            attached = vm->AttachCurrentThread(reinterpret_cast<void**>(&env), nullptr) == JNI_OK;
#endif
            if (!attached) env = nullptr;
        } else if (status != JNI_OK) env = nullptr;
    }
    ~AttachedEnv() { if (attached) vm->DetachCurrentThread(); }
};

struct LocalFrame {
    JNIEnv* env;
    bool pushed;
    explicit LocalFrame(JNIEnv* env) : env(env), pushed(env->PushLocalFrame(16) == JNI_OK) { }
    ~LocalFrame() { if (pushed) env->PopLocalFrame(nullptr); }
};

jbyteArray bytes(JNIEnv* env, const char* data, std::size_t size) {
    if (env->ExceptionCheck() || size > yougram::kMaxPayload) return nullptr;
    jbyteArray array = env->NewByteArray(static_cast<jsize>(size));
    if (array && size) env->SetByteArrayRegion(array, 0, static_cast<jsize>(size), reinterpret_cast<const jbyte*>(data));
    return array;
}

jbyteArray bytes(JNIEnv* env, const std::string& text) { return bytes(env, text.data(), text.size()); }

std::string read(JNIEnv* env, jbyteArray array, std::size_t limit) {
    if (!array) throw Failure{"INVALID_ARGUMENT", "Required UTF-8 byte array is null"};
    const auto size = static_cast<std::size_t>(env->GetArrayLength(array));
    if (size > limit) throw Failure{"SIZE_LIMIT", "JNI byte array exceeds its limit"};
    std::string result(size, '\0');
    if (size) env->GetByteArrayRegion(array, 0, static_cast<jsize>(size), reinterpret_cast<jbyte*>(&result[0]));
    if (env->ExceptionCheck()) throw Failure{"JNI_ERROR", "Could not read JNI bytes"};
    if (!yougram::validUtf8(result.data(), result.size())) throw Failure{"INVALID_UTF8", "Invalid UTF-8 or embedded NUL in JNI bytes"};
    return result;
}

std::string quoted(const std::string& text) {
    std::string out = "\"";
    for (unsigned char c : text) {
        if (c == '\\' || c == '"') { out += '\\'; out += static_cast<char>(c); }
        else if (c < 32) {
            out += "\\u00";
            out += "0123456789abcdef"[c >> 4]; out += "0123456789abcdef"[c & 15];
        } else out += static_cast<char>(c);
    }
    return out + '"';
}

jbyteArray error(JNIEnv* env, const Failure& failure) {
    if (!failure) return nullptr;
    return bytes(env, "{\"ok\":false,\"code\":" + quoted(failure.code) + ",\"error\":" + quoted(failure.message) + "}");
}

template<class Fn> jbyteArray boundary(JNIEnv* env, Fn fn) noexcept {
    try { return fn(); }
    catch (const Failure& failure) {
        if (env->ExceptionCheck()) return nullptr; // Preserve a real Java allocation exception.
        try { return error(env, failure); } catch (...) { }
    } catch (...) { }
    constexpr char failure[] = "{\"ok\":false,\"error\":\"Native allocation or host failure\",\"code\":\"NATIVE_ERROR\"}";
    return env->ExceptionCheck() ? nullptr : bytes(env, failure, sizeof(failure) - 1);
}

struct JavaCallbacks {
    JavaVM* vm = nullptr;
    jclass bridge = nullptr;
    jmethodID call = nullptr, notify = nullptr, log = nullptr;
    jlong token;

    JavaCallbacks(JNIEnv* env, jclass cls, jlong token) : token(token) {
        if (env->GetJavaVM(&vm) != JNI_OK) throw Failure{"JNI_ERROR", "Could not obtain Java VM"};
        bridge = static_cast<jclass>(env->NewGlobalRef(cls));
        if (!bridge) throw std::bad_alloc();
        call = env->GetStaticMethodID(cls, "onCall", "(J[B[B[B)[B");
        if (!env->ExceptionCheck()) notify = env->GetStaticMethodID(cls, "onNotify", "(J[B[B[B)V");
        if (!env->ExceptionCheck()) log = env->GetStaticMethodID(cls, "onLog", "(J[BI[B)V");
        if (!call || !notify || !log || env->ExceptionCheck()) {
            env->DeleteGlobalRef(bridge); bridge = nullptr;
            throw Failure{"JNI_ERROR", "Java callback signatures are unavailable"};
        }
    }

    ~JavaCallbacks() {
        AttachedEnv attached(vm);
        if (attached.env && bridge) attached.env->DeleteGlobalRef(bridge);
    }

    std::string invoke(const std::string& id, const std::string& method, const std::string& args) {
        AttachedEnv attached(vm);
        if (!attached.env) return kCallbackFailure;
        JNIEnv* env = attached.env;
        LocalFrame frame(env);
        if (!frame.pushed) { if (env->ExceptionCheck()) env->ExceptionClear(); return kCallbackFailure; }
        auto pid = bytes(env, id), name = bytes(env, method), input = bytes(env, args);
        if (!pid || !name || !input || env->ExceptionCheck()) { if (env->ExceptionCheck()) env->ExceptionClear(); return kCallbackFailure; }
        auto result = static_cast<jbyteArray>(env->CallStaticObjectMethod(bridge, call, token, pid, name, input));
        if (env->ExceptionCheck()) { env->ExceptionClear(); return kCallbackFailure; }
        try { return read(env, result, yougram::kMaxPayload); }
        catch (...) { if (env->ExceptionCheck()) env->ExceptionClear(); return kCallbackFailure; }
    }

    void notification(const std::string& id, const std::string& title, const std::string& message) {
        AttachedEnv attached(vm);
        if (!attached.env) return;
        JNIEnv* env = attached.env;
        LocalFrame frame(env);
        if (frame.pushed) {
            auto pid = bytes(env, id), t = bytes(env, title), m = bytes(env, message);
            if (pid && t && m && !env->ExceptionCheck()) env->CallStaticVoidMethod(bridge, notify, token, pid, t, m);
        }
        if (env->ExceptionCheck()) env->ExceptionClear();
    }

    void logging(const std::string& id, int level, const std::string& message) {
        AttachedEnv attached(vm);
        if (!attached.env) return;
        JNIEnv* env = attached.env;
        LocalFrame frame(env);
        if (frame.pushed) {
            auto pid = bytes(env, id), m = bytes(env, message);
            if (pid && m && !env->ExceptionCheck()) env->CallStaticVoidMethod(bridge, log, token, pid, static_cast<jint>(level), m);
        }
        if (env->ExceptionCheck()) env->ExceptionClear();
    }
};

std::atomic<jlong> nextRuntime{1};
std::mutex registryMutex;
std::map<jlong, std::shared_ptr<yougram::Runtime>> runtimes;

std::shared_ptr<yougram::Runtime> runtime(jlong handle) {
    std::lock_guard<std::mutex> lock(registryMutex);
    auto it = runtimes.find(handle);
    if (it == runtimes.end()) throw Failure{"HOST_CLOSED", "Native runtime is closed"};
    return it->second; // Pins runtime, libraries and Java global refs through the entire JNI invocation.
}

} // namespace

extern "C" {

JNIEXPORT jlong JNICALL Java_org_telegram_messenger_plugins_yougram_NativeBridge_create(JNIEnv* env, jclass cls, jlong token) {
    try {
        auto java = std::make_shared<JavaCallbacks>(env, cls, token);
        yougram::Callbacks callbacks;
        callbacks.call = [java](const auto& id, const auto& method, const auto& args) { return java->invoke(id, method, args); };
        callbacks.notify = [java](const auto& id, const auto& title, const auto& message) { java->notification(id, title, message); };
        callbacks.log = [java](const auto& id, int level, const auto& message) { java->logging(id, level, message); };
        auto host = std::make_shared<yougram::Runtime>(std::move(callbacks));
        jlong handle = nextRuntime.fetch_add(1);
        if (handle <= 0) return 0;
        std::lock_guard<std::mutex> lock(registryMutex);
        runtimes.emplace(handle, std::move(host));
        return handle;
    } catch (...) { return 0; }
}

JNIEXPORT jbyteArray JNICALL Java_org_telegram_messenger_plugins_yougram_NativeBridge_load(
        JNIEnv* env, jclass, jlong handle, jbyteArray id, jbyteArray path, jbyteArray data) {
    return boundary(env, [&] { return error(env, runtime(handle)->load(read(env, id, 120), read(env, path, 4096), read(env, data, 4096))); });
}

JNIEXPORT jbyteArray JNICALL Java_org_telegram_messenger_plugins_yougram_NativeBridge_setEnabled(
        JNIEnv* env, jclass, jlong handle, jbyteArray id, jboolean enabled) {
    return boundary(env, [&] { return error(env, runtime(handle)->setEnabled(read(env, id, 120), enabled == JNI_TRUE)); });
}

JNIEXPORT jbyteArray JNICALL Java_org_telegram_messenger_plugins_yougram_NativeBridge_unload(
        JNIEnv* env, jclass, jlong handle, jbyteArray id) {
    return boundary(env, [&] { return error(env, runtime(handle)->unload(read(env, id, 120))); });
}

JNIEXPORT jbyteArray JNICALL Java_org_telegram_messenger_plugins_yougram_NativeBridge_event(
        JNIEnv* env, jclass, jlong handle, jbyteArray id, jbyteArray name, jbyteArray json) {
    return boundary(env, [&] { return error(env, runtime(handle)->event(read(env, id, 120), read(env, name, 64), read(env, json, yougram::kMaxPayload))); });
}

JNIEXPORT jbyteArray JNICALL Java_org_telegram_messenger_plugins_yougram_NativeBridge_hook(
        JNIEnv* env, jclass, jlong handle, jbyteArray id, jbyteArray name, jbyteArray json) {
    return boundary(env, [&]() -> jbyteArray {
        auto result = runtime(handle)->hook(read(env, id, 120), read(env, name, 64), read(env, json, yougram::kMaxPayload));
        if (result.failure) return error(env, result.failure);
        return result.changed ? bytes(env, result.json) : nullptr;
    });
}

JNIEXPORT void JNICALL Java_org_telegram_messenger_plugins_yougram_NativeBridge_destroy(JNIEnv*, jclass, jlong handle) {
    std::shared_ptr<yougram::Runtime> removed;
    {
        std::lock_guard<std::mutex> lock(registryMutex);
        auto it = runtimes.find(handle);
        if (it == runtimes.end()) return;
        removed = std::move(it->second);
        runtimes.erase(it);
    }
    // No registry lock held while disabling plugins, joining callbacks or releasing Java global references.
    removed.reset();
}

} // extern "C"
