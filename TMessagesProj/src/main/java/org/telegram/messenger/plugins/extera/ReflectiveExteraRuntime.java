/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 Yopgram contributors. See the app runtime's NOTICE.md.
 */
package org.telegram.messenger.plugins.extera;

import android.content.Context;

import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.concurrent.Future;

/** Optional library-to-app entry point: this class has no Chaquopy or app-module dependency. */
public final class ReflectiveExteraRuntime {
    private final Object runtime;
    private final Class<?> api;

    private ReflectiveExteraRuntime(Object runtime, Class<?> api) {
        this.runtime = runtime;
        this.api = api;
    }

    /** Call explicitly after the host is ready. Missing app runtime is a ClassNotFoundException. */
    public static ReflectiveExteraRuntime connect(Context context, ExteraHost host)
            throws ReflectiveOperationException {
        ClassLoader loader = context.getClassLoader();
        Class<?> factory = Class.forName(
                "org.telegram.messenger.plugins.extera.ExteraPluginManager", true, loader);
        Class<?> api = Class.forName(
                "org.telegram.messenger.plugins.extera.ExteraRuntimeApi", true, loader);
        Object runtime = factory.getMethod("create", Context.class, ExteraHost.class)
                .invoke(null, context, host);
        return new ReflectiveExteraRuntime(api.cast(runtime), api);
    }

    @SuppressWarnings("unchecked")
    private Future<String> invoke(String name, Class<?>[] types, Object... args)
            throws ReflectiveOperationException {
        Method method = api.getMethod(name, types);
        try {
            return (Future<String>) method.invoke(runtime, args);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException) {
                throw (RuntimeException) cause;
            }
            throw e;
        }
    }

    public Future<String> initialize() throws ReflectiveOperationException {
        return invoke("initialize", new Class<?>[0]);
    }

    public Future<String> install(File source, String expectedId, boolean replace)
            throws ReflectiveOperationException {
        return invoke("install", new Class<?>[]{File.class, String.class, boolean.class},
                source, expectedId, replace);
    }

    public Future<String> enable(String id) throws ReflectiveOperationException {
        return invoke("enable", new Class<?>[]{String.class}, id);
    }

    public Future<String> disable(String id) throws ReflectiveOperationException {
        return invoke("disable", new Class<?>[]{String.class}, id);
    }

    public Future<String> reload(String id) throws ReflectiveOperationException {
        return invoke("reload", new Class<?>[]{String.class}, id);
    }

    public Future<String> uninstall(String id) throws ReflectiveOperationException {
        return invoke("uninstall", new Class<?>[]{String.class}, id);
    }

    public Future<String> listPlugins() throws ReflectiveOperationException {
        return invoke("listPlugins", new Class<?>[0]);
    }

    public Future<String> dispatch(String event, int account, String payloadJson)
            throws ReflectiveOperationException {
        return invoke("dispatch", new Class<?>[]{String.class, int.class, String.class},
                event, account, payloadJson);
    }

    public Future<String> setSetting(String id, String key, String valueJson)
            throws ReflectiveOperationException {
        return invoke("setSetting", new Class<?>[]{String.class, String.class, String.class},
                id, key, valueJson);
    }

    public Future<String> shutdown() throws ReflectiveOperationException {
        return invoke("shutdown", new Class<?>[0]);
    }
}
