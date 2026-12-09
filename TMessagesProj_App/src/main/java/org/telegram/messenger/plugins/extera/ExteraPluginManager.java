/* SPDX-License-Identifier: GPL-3.0-or-later
 * Yopgram host adapter for the original exteraGram plugin engine; see third_party/exteraGram.
 */
package org.telegram.messenger.plugins.extera;

import android.content.Context;
import android.util.Log;

import com.exteragram.messenger.plugins.Plugin;
import com.exteragram.messenger.plugins.PluginsController;
import com.exteragram.messenger.plugins.PythonPluginsEngine;
import com.google.gson.Gson;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.NativeLoader;

import java.io.File;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;

/** Reflection-stable bridge. Python modules and native hooks are supplied by exteraGram itself. */
public final class ExteraPluginManager implements ExteraRuntimeApi {
    private static ExteraPluginManager instance;
    private boolean initialized;

    public static synchronized ExteraRuntimeApi create(Context context, ExteraHost host) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(host, "host");
        if (instance == null) instance = new ExteraPluginManager();
        return instance;
    }

    private PluginsController controller() { return PluginsController.getInstance(); }
    private PythonPluginsEngine engine() { return (PythonPluginsEngine) PluginsController.getEngines().get("python"); }
    private interface Operation { Object run() throws Exception; }

    private static String success(Object value) throws Exception {
        return new JSONObject().put("ok", true).put("result", value == null ? JSONObject.NULL : value).toString();
    }

    private Future<String> submit(Operation operation) {
        CompletableFuture<String> result = new CompletableFuture<>();
        PluginsController.runOnPluginsQueue(() -> {
            if (result.isCancelled()) return;
            try { result.complete(success(operation.run())); }
            catch (Exception | LinkageError error) { result.completeExceptionally(error); }
        });
        return result;
    }

    private Future<String> command(java.util.function.Consumer<Utilities.Callback<String>> operation) {
        CompletableFuture<String> result = new CompletableFuture<>();
        PluginsController.runOnPluginsQueue(() -> {
            if (result.isCancelled()) return;
            try {
                operation.accept(error -> {
                    if (error != null) result.completeExceptionally(new IllegalStateException(error));
                    else {
                        try { result.complete(success(null)); }
                        catch (Exception failure) { result.completeExceptionally(failure); }
                    }
                });
            } catch (Exception | LinkageError error) { result.completeExceptionally(error); }
        });
        return result;
    }

    @Override public synchronized Future<String> initialize() {
        if (initialized && engine().isEngineAvailable()) return submit(() -> null);
        CompletableFuture<String> result = new CompletableFuture<>();
        PluginsController.runOnPluginsQueue(() -> {
            try {
                if (!NativeLoader.initializeExteraHooks()) {
                    result.completeExceptionally(new IllegalStateException(
                            "Extera native hook runtime could not be registered for this process"));
                    return;
                }
                // Use the same embedded ART hook runtime as exteraGram's ApplicationLoader.
                com.exteragram.hook.ExteraHook.useEmbeddedRuntime();
                if (!com.exteragram.hook.ExteraHook.initialize()) {
                    throw new IllegalStateException("Extera ART hook runtime initialization failed");
                }
                controller().init(() -> {
                    initialized = engine().isEngineAvailable();
                    if (!initialized) {
                        String reason = engine().isSafeModeActive()
                                ? "Extera safe mode is active"
                                : engine().getInitializationError();
                        result.completeExceptionally(new IllegalStateException(
                                reason == null ? "Extera Python SDK could not start" : reason));
                    }
                    else {
                        try { ExteraTelegramHooks.register(new NativeTelegramHooks()); result.complete(success(null)); }
                        catch (Exception error) { result.completeExceptionally(error); }
                    }
                });
            } catch (Exception | LinkageError error) { result.completeExceptionally(error); Log.e("YopgramExtera", "Failed to initialize Extera plugins", error); }
        });
        return result;
    }

    @Override public Future<String> install(File source, String expectedId, boolean replace) {
        return command(callback -> {
            PluginsController.PluginsEngine selectedEngine = PluginsController.getPluginEngine(source);
            if (selectedEngine == null || !selectedEngine.isEngineAvailable()) {
                callback.run("Plugin format is not supported by the running engine");
                return;
            }
            if (!(selectedEngine instanceof PythonPluginsEngine)) {
                java.util.Map<String, String> metadata = selectedEngine.parsePluginMetadata(source.getAbsolutePath());
                String id = metadata == null ? null : metadata.get("id");
                if (id == null || (expectedId != null && !expectedId.equals(id))) {
                    callback.run("Invalid plugin metadata or unexpected plugin ID");
                } else if (!replace && controller().getPlugins().containsKey(id)) {
                    callback.run("Plugin is already installed");
                } else {
                    selectedEngine.loadPluginFromFile(source.getAbsolutePath(), null, callback, null);
                }
                return;
            }
            PluginsController.PluginValidationResult validation = engine().validatePluginFromFile(source.getAbsolutePath());
            if (validation.getError() != null || validation.getPlugin() == null) {
                callback.run(validation.getError() == null ? "Invalid plugin" : validation.getError());
                return;
            }
            String id = validation.getPlugin().getId();
            if (expectedId != null && !expectedId.equals(id)) {
                callback.run("Plugin ID does not match the selected module");
                return;
            }
            if (!replace && controller().getPlugins().containsKey(id)) {
                callback.run("Plugin is already installed");
                return;
            }
            engine().loadPluginFromFile(source.getAbsolutePath(), validation.getPlugin(), callback);
        });
    }

    @Override public Future<String> enable(String id) { return command(callback -> controller().setPluginEnabled(id, true, callback)); }
    @Override public Future<String> disable(String id) { return command(callback -> controller().setPluginEnabled(id, false, callback)); }
    @Override public Future<String> uninstall(String id) { return command(callback -> controller().deletePlugin(id, callback)); }
    @Override public Future<String> reload(String id) {
        return command(callback -> {
            Plugin plugin = controller().getPlugins().get(id);
            if (plugin == null) { callback.run("Plugin not found: " + id); return; }
            boolean enabled = plugin.isEnabled();
            controller().setPluginEnabled(id, false, error -> {
                if (error != null || !enabled) callback.run(error);
                else controller().setPluginEnabled(id, true, callback);
            });
        });
    }
    @Override public Future<String> listPlugins() {
        return submit(() -> {
            ArrayList<Plugin> plugins = new ArrayList<>(controller().getPlugins().values());
            plugins.sort(Comparator.comparing(Plugin::getName, String.CASE_INSENSITIVE_ORDER));
            JSONArray entries = new JSONArray();
            for (Plugin plugin : plugins) {
                entries.put(new JSONObject().put("id", plugin.getId()).put("name", plugin.getName())
                        .put("version", plugin.getVersion()).put("description", plugin.getDescription())
                        .put("enabled", plugin.isEnabled()).put("last_error", plugin.getError() == null
                                ? JSONObject.NULL : plugin.getError().getMessage()));
            }
            return entries;
        });
    }
    @Override public Future<String> dispatch(String event, int account, String payloadJson) {
        return submit(() -> {
            if (event.startsWith("app_")) controller().executeOnAppEvent(event);
            return new JSONObject().put("cancelled", false).put("payload", new JSONObject(payloadJson));
        });
    }
    @Override public Future<String> setSetting(String id, String key, String valueJson) {
        return submit(() -> { controller().setPluginSetting(id, key, new Gson().fromJson(valueJson, Object.class)); return null; });
    }
    @Override public Future<String> shutdown() {
        ExteraTelegramHooks.register(null);
        CompletableFuture<String> result = new CompletableFuture<>();
        controller().shutdown(() -> {
            initialized = false;
            try { result.complete(success(null)); }
            catch (Exception error) { result.completeExceptionally(error); }
        });
        return result;
    }
}
