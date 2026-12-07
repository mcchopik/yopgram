/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 Yopgram contributors. See NOTICE.md.
 */
package org.telegram.messenger.plugins.extera;

import android.content.Context;

import com.chaquo.python.PyObject;
import com.chaquo.python.Python;
import com.chaquo.python.android.AndroidPlatform;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Lazy Chaquopy Python 3.11 runtime. All Python, disk I/O and host callbacks use one bounded queue. */
public final class ExteraPluginManager implements ExteraRuntimeApi {
    private static ExteraPluginManager instance;
    private final Context context;
    private final ExteraHost host;
    private final ThreadPoolExecutor executor;
    private PyObject runtime; // worker only
    private boolean closing;
    private Future<String> shutdown;

    public static synchronized ExteraRuntimeApi create(Context context, ExteraHost host) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(host, "host");
        if (instance == null || instance.executor.isTerminated()) {
            instance = new ExteraPluginManager(context, host);
        } else if (instance.host != host) {
            throw new IllegalStateException("The runtime already has a different host");
        }
        return instance;
    }

    private ExteraPluginManager(Context context, ExteraHost host) {
        this.context = context.getApplicationContext();
        this.host = host;
        executor = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(128), task -> {
                    Thread thread = new Thread(task, "YopgramExtera");
                    thread.setDaemon(true);
                    return thread;
                }, new ThreadPoolExecutor.AbortPolicy());
    }

    private void startPython() {
        if (runtime != null) {
            return;
        }
        // Coordinate all instances of this manager. Other Chaquopy users must also start once.
        synchronized (Python.class) {
            if (!Python.isStarted()) {
                Python.start(new AndroidPlatform(context));
            }
        }
        PyObject sys = Python.getInstance().getModule("sys");
        PyObject version = sys.get("version_info");
        if (version.asList().get(0).toInt() != 3 || version.asList().get(1).toInt() != 11) {
            throw new IllegalStateException("Configure Chaquopy with Python 3.11");
        }
        runtime = Python.getInstance().getModule("yopgram_extera.runtime").callAttr(
                "Runtime", new File(context.getFilesDir(), "yopgram_extera").getAbsolutePath(),
                new ExteraHostBridge(host));
    }

    private synchronized Future<String> submit(String operation, JSONObject args) {
        if (closing) {
            return failed(new RejectedExecutionException("Plugin runtime is closing"));
        }
        return enqueue(operation, args, false);
    }

    private Future<String> enqueue(String operation, JSONObject args, boolean stop) {
        CompletableFuture<String> result = new CompletableFuture<>();
        final String json = args.toString();
        if (json.length() > 131072) {
            result.completeExceptionally(new IllegalArgumentException("Command exceeds 128 KiB"));
            return result;
        }
        try {
            executor.execute(() -> {
                if (result.isCancelled() && !stop) {
                    return;
                }
                try {
                    if (stop && runtime == null) {
                        result.complete("{\"ok\":true,\"result\":null}");
                    } else {
                        startPython();
                        result.complete(runtime.callAttr("execute", operation, json).toString());
                    }
                } catch (Exception | LinkageError e) {
                    result.completeExceptionally(e);
                } finally {
                    if (stop) {
                        runtime = null; // Chaquopy itself remains process-global.
                    }
                }
            });
        } catch (RejectedExecutionException e) {
            result.completeExceptionally(e);
        }
        return result;
    }

    private static Future<String> failed(Exception error) {
        CompletableFuture<String> result = new CompletableFuture<>();
        result.completeExceptionally(error);
        return result;
    }

    private static JSONObject args(Object... values) {
        JSONObject json = new JSONObject();
        try {
            for (int i = 0; i < values.length; i += 2) {
                json.put((String) values[i], values[i + 1] == null ? JSONObject.NULL : values[i + 1]);
            }
        } catch (JSONException e) {
            throw new IllegalArgumentException(e);
        }
        return json;
    }

    @Override
    public Future<String> initialize() {
        return submit("initialize", args());
    }

    @Override
    public Future<String> install(File source, String expectedId, boolean replace) {
        return submit("install", args("path", source.getAbsolutePath(),
                "expected_id", expectedId, "replace", replace));
    }

    @Override
    public Future<String> enable(String id) {
        return submit("enable", args("id", id));
    }

    @Override
    public Future<String> disable(String id) {
        return submit("disable", args("id", id));
    }

    @Override
    public Future<String> reload(String id) {
        return submit("reload", args("id", id));
    }

    @Override
    public Future<String> uninstall(String id) {
        return submit("uninstall", args("id", id));
    }

    @Override
    public Future<String> listPlugins() {
        return submit("list", args());
    }

    @Override
    public Future<String> dispatch(String event, int account, String payloadJson) {
        return submit("dispatch", args("event", event, "account", account, "payload_json", payloadJson));
    }

    @Override
    public Future<String> setSetting(String id, String key, String valueJson) {
        return submit("set_setting", args("id", id, "key", key, "value_json", valueJson));
    }

    @Override
    public synchronized Future<String> shutdown() {
        if (closing) {
            return shutdown;
        }
        // Leave shutdown retryable if there is no queue slot. submit() uses this same lock.
        if (executor.getQueue().remainingCapacity() == 0) {
            return failed(new RejectedExecutionException("Queue full; retry shutdown after it drains"));
        }
        closing = true;
        shutdown = enqueue("shutdown", args(), true);
        executor.shutdown();
        return shutdown;
    }
}
