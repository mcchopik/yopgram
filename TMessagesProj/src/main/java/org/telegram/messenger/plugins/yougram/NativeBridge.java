// SPDX-License-Identifier: GPL-2.0-or-later
package org.telegram.messenger.plugins.yougram;

import androidx.annotation.Keep;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/** JNI name lookup uses this class, not JNI_OnLoad or the application's main JNI registration. */
@Keep
final class NativeBridge {
    private static final AtomicLong NEXT = new AtomicLong(1);
    private static final ConcurrentHashMap<Long, YougramPluginManager> MANAGERS = new ConcurrentHashMap<>();
    private static final byte[] UNAVAILABLE = "{\"ok\":false,\"error\":\"Host unavailable\",\"code\":\"HOST_UNAVAILABLE\"}"
            .getBytes(StandardCharsets.UTF_8);

    private NativeBridge() { }

    static long register(YougramPluginManager manager) {
        long token = NEXT.getAndIncrement();
        MANAGERS.put(token, manager);
        return token;
    }

    static void unregister(long token) { MANAGERS.remove(token); }

    @Keep private static byte[] onCall(long token, byte[] id, byte[] method, byte[] args) {
        YougramPluginManager manager = MANAGERS.get(token);
        if (manager == null) return UNAVAILABLE.clone();
        try { return manager.onNativeCall(id, method, args); }
        catch (Throwable failure) { return UNAVAILABLE.clone(); }
    }

    @Keep private static void onNotify(long token, byte[] id, byte[] title, byte[] message) {
        YougramPluginManager manager = MANAGERS.get(token);
        if (manager != null) manager.onNativeNotify(id, title, message);
    }

    @Keep private static void onLog(long token, byte[] id, int level, byte[] message) {
        YougramPluginManager manager = MANAGERS.get(token);
        if (manager != null) manager.onNativeLog(id, level, message);
    }

    static native long create(long token);
    /** null means success; failures are UTF-8 JSON {ok:false,error,code}. */
    static native byte[] load(long runtime, byte[] id, byte[] path, byte[] dataDirectory);
    static native byte[] setEnabled(long runtime, byte[] id, boolean enabled);
    static native byte[] unload(long runtime, byte[] id);
    static native byte[] event(long runtime, byte[] id, byte[] name, byte[] json);
    static native byte[] hook(long runtime, byte[] id, byte[] name, byte[] json);
    static native void destroy(long runtime);
}
