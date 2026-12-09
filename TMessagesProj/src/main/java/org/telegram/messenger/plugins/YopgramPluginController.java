/* SPDX-License-Identifier: GPL-2.0-or-later */
package org.telegram.messenger.plugins;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.provider.OpenableColumns;
import android.util.Log;

import androidx.annotation.Keep;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.NativeLoader;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.plugins.extera.ExteraHost;
import org.telegram.messenger.plugins.extera.ReflectiveExteraRuntime;
import org.telegram.messenger.plugins.yougram.YougramPluginManager;
import org.telegram.tgnet.TLRPC;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Main-process host. The controller worker is the only owner of runtime lifecycle and disk work. */
@Keep
public final class YopgramPluginController implements NotificationCenter.NotificationCenterDelegate,
        Application.ActivityLifecycleCallbacks, ExteraHost {
    private static final String TAG = "YopgramPlugins";
    private static final int MAX_JSON_BYTES = 64 * 1024;
    private static volatile YopgramPluginController instance;

    public enum Type { EXTERA, YOUGRAM }

    public interface Callback<T> {
        /** Always on the main thread. A non-null error means the operation failed. */
        void onResult(T result, String error);
    }

    public static final class Entry {
        public final Type type;
        public final String id, name, version, description, error;
        public final boolean enabled;
        public final Set<String> permissions, grants;

        private Entry(Type type, String id, String name, String version, String description,
                      boolean enabled, Set<String> permissions, Set<String> grants, String error) {
            this.type = type;
            this.id = id;
            this.name = name;
            this.version = version;
            this.description = description;
            this.enabled = enabled;
            this.permissions = Collections.unmodifiableSet(new LinkedHashSet<>(permissions));
            this.grants = Collections.unmodifiableSet(new LinkedHashSet<>(grants));
            this.error = error == null ? null : bounded(error, 4096);
        }
    }

    public static final class Snapshot {
        public final int account;
        public final List<Entry> plugins;
        public final String yougramError, exteraError;

        private Snapshot(int account, List<Entry> plugins, String yougramError, String exteraError) {
            this.account = account;
            this.plugins = Collections.unmodifiableList(plugins);
            this.yougramError = yougramError;
            this.exteraError = exteraError;
        }
    }

    /** A proposal for a future sender integration. No Telegram send or mutation occurs here. */
    public static final class TextDecision {
        public final int account;
        public final long dialogId;
        public final String originalText, text;
        public final boolean cancelled;

        private TextDecision(int account, long dialogId, String originalText, String text, boolean cancelled) {
            this.account = account;
            this.dialogId = dialogId;
            this.originalText = originalText;
            this.text = text;
            this.cancelled = cancelled;
        }
    }

    private interface Work<T> { T run() throws Exception; }

    private static final class AccountSelection {
        final int account;
        final long userId;
        AccountSelection(int account, long userId) {
            this.account = account;
            this.userId = userId;
        }
    }

    private final Application application;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ThreadPoolExecutor serial = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(128), task -> {
                Thread thread = new Thread(task, "YopgramPluginController");
                thread.setDaemon(true);
                return thread;
            }, new ThreadPoolExecutor.AbortPolicy());
    private final PluginAccountSession<YougramPluginManager> session = new PluginAccountSession<>();
    private volatile AccountSelection selection = new AccountSelection(-1, 0);
    private ReflectiveExteraRuntime extera; // controller worker only
    private boolean exteraReady;
    private String exteraError, yougramError;
    private int startedActivities, resumedActivities; // main thread only

    private YopgramPluginController(Application application) {
        this.application = application;
    }

    /** Called only after ApplicationLoader has loaded native code and every UserConfig. */
    public static void onApplicationReady() {
        Context context = ApplicationLoader.applicationContext;
        if (context == null || !NativeLoader.loaded()) {
            return;
        }
        for (int account = 0; account < UserConfig.MAX_ACCOUNT_COUNT; account++) {
            if (!UserConfig.getInstance(account).isConfigLoaded()) {
                return;
            }
        }
        Runnable start = () -> {
            if (instance != null || !isMainProcess(context)) {
                return;
            }
            YopgramPluginController controller = new YopgramPluginController((Application) context);
            instance = controller;
            controller.attach();
        };
        if (Looper.myLooper() == Looper.getMainLooper()) {
            start.run();
        } else {
            new Handler(Looper.getMainLooper()).post(start);
        }
    }

    /** Public commands entry point for settings or another in-app caller. Null until app startup is ready. */
    public static YopgramPluginController commands() {
        return instance;
    }

    /** Settings can call startActivity(createActivityIntent(context)); no app-module dependency here. */
    public static Intent createActivityIntent(Context context) {
        return new Intent().setClassName(context.getPackageName(), "org.telegram.ui.YopgramPluginsActivity");
    }

    private static boolean isMainProcess(Context context) {
        if (Build.VERSION.SDK_INT >= 28) {
            return context.getPackageName().equals(Application.getProcessName());
        }
        ActivityManager manager = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        List<ActivityManager.RunningAppProcessInfo> processes = manager == null ? null : manager.getRunningAppProcesses();
        if (processes != null) {
            for (ActivityManager.RunningAppProcessInfo process : processes) {
                if (process.pid == Process.myPid()) {
                    return context.getPackageName().equals(process.processName);
                }
            }
        }
        return false; // Fail closed when the process cannot be identified.
    }

    private void attach() {
        application.registerActivityLifecycleCallbacks(this);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.activeAccountChanged);
        for (int account = 0; account < UserConfig.MAX_ACCOUNT_COUNT; account++) {
            NotificationCenter center = NotificationCenter.getInstance(account);
            center.addObserver(this, NotificationCenter.appDidLogout);
            center.addObserver(this, NotificationCenter.didReceiveNewMessages);
            center.addObserver(this, NotificationCenter.messageReceivedByServer);
            center.addObserver(this, NotificationCenter.replaceMessagesObjects);
        }
        selectAccount(true);
        background(() -> {
            try {
                extera = ReflectiveExteraRuntime.connect(application, this);
                awaitExtera(extera.initialize()); // Initialization restores saved enablement.
                exteraReady = true;
                awaitExtera(extera.dispatch("app_start", selection.account, "{}"));
            } catch (Exception | LinkageError error) {
                exteraError = describe(error);
                Log.e(TAG, "Extera initialization: " + exteraError);
            }
            return null;
        });
    }

    private void selectAccount(boolean force) {
        int next = UserConfig.selectedAccount;
        long user = UserConfig.isValidAccount(next) ? UserConfig.getInstance(next).getClientUserId() : 0;
        if (user == 0) {
            next = -1;
        }
        AccountSelection previous = selection;
        if (!force && next == previous.account && user == previous.userId) {
            return;
        }
        AccountSelection ticket = new AccountSelection(next, user);
        selection = ticket; // Atomically invalidate queued work and pending UI callbacks.
        scheduleBinding(ticket);
    }

    private void scheduleBinding(AccountSelection ticket) {
        if (ticket != selection) {
            return;
        }
        try {
            serial.execute(() -> {
                if (ticket != selection) {
                    return;
                }
                try {
                    bindYougram(ticket);
                    yougramError = null;
                } catch (Exception | LinkageError error) {
                    yougramError = describe(error);
                    Log.e(TAG, "Yougram account binding: " + yougramError);
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException busy) {
            // A busy event queue must not lose an account switch. Stale work already fails its ticket check.
            main.postDelayed(() -> scheduleBinding(ticket), 100);
        }
    }

    private void bindYougram(AccountSelection ticket) throws IOException {
        session.bind(ticket.account, ticket.userId, new PluginAccountSession.Factory<YougramPluginManager>() {
            @Override public YougramPluginManager create(int selected) throws IOException {
                if (ticket != selection) {
                    throw new IOException("The plugin account changed during initialization");
                }
                checkCurrentAccount(selected);
                return new YougramPluginManager(application, selected);
            }
            @Override public void restore(YougramPluginManager manager) throws IOException {
                if (ticket != selection) {
                    throw new IOException("The plugin account changed during initialization");
                }
                checkCurrentAccount(ticket.account);
                manager.restoreEnabled();
            }
        });
    }

    public void list(int account, Callback<Snapshot> callback) {
        submit(account, () -> snapshot(account), callback);
    }

    /** Extera-only listing for the app's Python plugin manager. */
    public void listExtera(int account, Callback<Snapshot> callback) {
        submit(account, () -> {
            requireExtera();
            return snapshotExtera(account);
        }, callback);
    }

    /** SAF URI metadata, reads, validation and installation all happen on the controller worker. */
    public void importPlugin(int account, Uri uri, Callback<Snapshot> callback) {
        submit(account, () -> {
            if (uri == null || !("content".equals(uri.getScheme()) || "file".equals(uri.getScheme()))) {
                throw new IOException("Choose a plugin using the document picker");
            }
            String name = "file".equals(uri.getScheme()) ? uri.getLastPathSegment() : null;
            try (Cursor cursor = "content".equals(uri.getScheme()) ? application.getContentResolver().query(uri,
                    new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null) : null) {
                if (cursor != null && cursor.moveToFirst()) {
                    name = cursor.getString(0);
                }
            }
            String lower = name == null ? "" : name.toLowerCase(Locale.ROOT);
            String extension = lower.endsWith(".plugin") ? ".plugin"
                    : lower.endsWith(".elyx") || lower.endsWith(".elyx.zip") ? ".elyx"
                    : lower.endsWith(".eaf") || lower.endsWith(".eaf.zip") ? ".eaf" : null;
            if (extension == null) {
                throw new IOException("Choose a .plugin, .elyx or .eaf file");
            }
            requireExtera();
            try (InputStream input = "file".equals(uri.getScheme()) ? new FileInputStream(new File(uri.getPath()))
                    : application.getContentResolver().openInputStream(uri)) {
                if (input == null) {
                    throw new IOException("The document provider did not open the plugin");
                }
                File source = File.createTempFile("plugin-import-", extension, application.getCacheDir());
                try {
                    try (FileOutputStream output = new FileOutputStream(source)) {
                        byte[] buffer = new byte[16384];
                        int count, total = 0;
                        while ((count = input.read(buffer)) != -1) {
                            total += count;
                            if (total > (extension.equals(".plugin") ? 1024 * 1024 : 64 * 1024 * 1024)) {
                                throw new IOException("Plugin file exceeds the supported size");
                            }
                            output.write(buffer, 0, count);
                        }
                    }
                    checkCurrentAccount(account);
                    awaitExtera(extera.install(source, null, false));
                } finally {
                    if (!source.delete()) {
                        Log.w(TAG, "Could not remove temporary plugin import");
                    }
                }
            }
            return snapshotExtera(account);
        }, callback);
    }

    public void setExteraEnabled(int account, String id, boolean enabled, Callback<Snapshot> callback) {
        submit(account, () -> {
            requireExtera();
            awaitExtera(enabled ? extera.enable(id) : extera.disable(id));
            return snapshotExtera(account);
        }, callback);
    }

    public void uninstallExtera(int account, String id, Callback<Snapshot> callback) {
        submit(account, () -> {
            requireExtera();
            awaitExtera(extera.uninstall(id));
            return snapshotExtera(account);
        }, callback);
    }

    public void setEnabled(int account, Type type, String id, boolean enabled, Set<String> grants,
                           Callback<Snapshot> callback) {
        Set<String> chosen = grants == null ? Collections.emptySet() : new LinkedHashSet<>(grants);
        submit(account, () -> {
            if (type == Type.YOUGRAM) {
                if (enabled) {
                    yougram(account).enable(id, chosen);
                } else {
                    yougram(account).disable(id);
                }
            } else if (type == Type.EXTERA) {
                requireExtera();
                awaitExtera(enabled ? extera.enable(id) : extera.disable(id));
            } else {
                throw new IllegalArgumentException("Unknown plugin type");
            }
            return snapshot(account);
        }, callback);
    }

    public void uninstall(int account, Type type, String id, Callback<Snapshot> callback) {
        submit(account, () -> {
            if (type == Type.YOUGRAM) {
                yougram(account).disable(id);
                session.close(); // Wait for all native work and dlclose before deleting executable files.
                try {
                    PluginPrivateFiles.uninstallYougram(new File(application.getNoBackupFilesDir(), "yougram"), account, id);
                } finally {
                    // Recreate only for the still-selected account, restoring other plugins and grants.
                    bindYougram(selection);
                }
            } else if (type == Type.EXTERA) {
                requireExtera();
                awaitExtera(extera.uninstall(id));
            } else {
                throw new IllegalArgumentException("Unknown plugin type");
            }
            return snapshot(account);
        }, callback);
    }

    public void commands(int account, Callback<List<YougramPluginManager.Command>> callback) {
        submit(account, () -> yougram(account).commands(), callback);
    }

    /**
     * Asynchronous extension point only: SendMessagesHelper does not call this yet. A future sender
     * must preserve the original account, reply, entities, scheduling, retry state and message identity.
     * Only text/cancel are consumed; plugin-supplied identity fields are ignored. Errors preserve text.
     */
    public void evaluateOutgoingText(int account, long dialogId, String original, Callback<TextDecision> callback) {
        submit(account, () -> {
            if (original == null || original.length() > 8192 || DialogObject.isEncryptedDialog(dialogId)) {
                throw new IllegalArgumentException("Only ordinary text snapshots up to 8192 characters are supported");
            }
            String text = original;
            boolean cancelled = false;
            try {
                Map<String, Object> payload = messagePayload(account, dialogId, 0, 0, 0, true, original);
                boundedJson(payload);
                Map<String, Object> result = yougram(account).interceptHook("before_send", payload);
                cancelled = Boolean.TRUE.equals(result.get("cancel"));
                if (result.get("text") instanceof String) {
                    text = (String) result.get("text");
                }
                if (!cancelled && exteraReady) {
                    payload.put("text", text);
                    JSONObject response = awaitExtera(extera.dispatch("send_message", account, boundedJson(payload)), 1500);
                    cancelled = response.getBoolean("cancelled");
                    text = response.getJSONObject("payload").getString("text");
                }
                if (text.length() > 8192) {
                    throw new IOException("Plugin text exceeds the snapshot limit");
                }
            } catch (Exception | LinkageError error) {
                Log.w(TAG, "Outgoing proposal failed: " + describe(error));
                text = original;
                cancelled = false;
            }
            return new TextDecision(account, dialogId, original, text, cancelled);
        }, callback);
    }

    private Snapshot snapshot(int account) throws Exception {
        List<Entry> entries = new ArrayList<>();
        try {
            YougramPluginManager manager = yougram(account);
            for (YougramPluginManager.InstalledPlugin plugin : manager.list()) {
                entries.add(new Entry(Type.YOUGRAM, plugin.manifest.id, plugin.manifest.name,
                        plugin.manifest.version, plugin.manifest.description, plugin.enabled,
                        plugin.manifest.permissions, plugin.grantedPermissions, plugin.error));
            }
            yougramError = manager.scanErrors().isEmpty() ? null : "Invalid saved plugins: " + manager.scanErrors();
        } catch (Exception error) {
            if (yougramError == null) {
                yougramError = describe(error);
            }
        }
        if (exteraReady) {
            try {
                JSONArray list = (JSONArray) awaitValue(extera.listPlugins(), 0);
                for (int index = 0; index < list.length(); index++) {
                    JSONObject plugin = list.getJSONObject(index);
                    entries.add(new Entry(Type.EXTERA, plugin.getString("id"), plugin.getString("name"),
                            plugin.getString("version"), plugin.optString("description", ""),
                            plugin.getBoolean("enabled"), Collections.emptySet(), Collections.emptySet(),
                            plugin.isNull("last_error") ? null : plugin.optString("last_error")));
                }
                exteraError = null;
            } catch (Exception | LinkageError error) {
                exteraError = describe(error);
            }
        }
        return new Snapshot(account, entries, yougramError, exteraError);
    }

    private Snapshot snapshotExtera(int account) throws Exception {
        JSONArray list = (JSONArray) awaitValue(extera.listPlugins(), 0);
        List<Entry> entries = new ArrayList<>();
        for (int index = 0; index < list.length(); index++) {
            JSONObject plugin = list.getJSONObject(index);
            entries.add(new Entry(Type.EXTERA, plugin.getString("id"), plugin.getString("name"),
                    plugin.getString("version"), plugin.optString("description", ""),
                    plugin.getBoolean("enabled"), Collections.emptySet(), Collections.emptySet(),
                    plugin.isNull("last_error") ? null : plugin.optString("last_error")));
        }
        exteraError = null;
        return new Snapshot(account, entries, null, null);
    }

    private YougramPluginManager yougram(int account) {
        checkCurrentAccount(account);
        return session.require(account, selection.userId);
    }

    private void checkCurrentAccount(int account) {
        if (!isCurrentAccount(account)) {
            throw new IllegalStateException("The plugin account changed; refresh and try again");
        }
    }

    private boolean isCurrentAccount(int account) {
        AccountSelection current = selection;
        return account >= 0 && account == current.account && account == UserConfig.selectedAccount
                && UserConfig.isValidAccount(account)
                && current.userId == UserConfig.getInstance(account).getClientUserId();
    }

    private void requireExtera() throws Exception {
        if (!exteraReady) {
            try {
                if (extera == null) extera = ReflectiveExteraRuntime.connect(application, this);
                awaitExtera(extera.initialize());
                exteraReady = true;
                exteraError = null;
                awaitExtera(extera.dispatch("app_start", selection.account, "{}"));
            } catch (Exception | LinkageError error) {
                exteraError = describe(error);
                throw error;
            }
        }
    }

    private <T> void submit(int account, Work<T> operation, Callback<T> callback) {
        AccountSelection ticket = selection;
        try {
            serial.execute(() -> {
                T result = null;
                String error = null;
                try {
                    if (ticket != selection) {
                        throw new IllegalStateException("The plugin account changed; refresh and try again");
                    }
                    checkCurrentAccount(account);
                    result = operation.run();
                } catch (Exception | LinkageError failure) {
                    error = describe(failure);
                }
                T value = result;
                String problem = error;
                main.post(() -> callback.onResult(value, ticket != selection || !isCurrentAccount(account)
                        ? "The plugin account changed; refresh and try again" : problem));
            });
        } catch (java.util.concurrent.RejectedExecutionException busy) {
            main.post(() -> callback.onResult(null, "The plugin queue is busy; try again"));
        }
    }

    private void background(Work<?> work) {
        try {
            serial.execute(() -> {
                try { work.run(); }
                catch (Exception | LinkageError error) { Log.w(TAG, describe(error)); }
            });
        } catch (java.util.concurrent.RejectedExecutionException busy) {
            Log.w(TAG, "Plugin event dropped: queue is full");
        }
    }

    private void awaitExtera(Future<String> future) throws Exception {
        awaitValue(future, 0);
    }

    private JSONObject awaitExtera(Future<String> future, long timeoutMillis) throws Exception {
        return (JSONObject) awaitValue(future, timeoutMillis);
    }

    private Object awaitValue(Future<String> future, long timeoutMillis) throws Exception {
        String json;
        try {
            json = timeoutMillis == 0 ? future.get() : future.get(timeoutMillis, TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.TimeoutException timeout) {
            future.cancel(false); // No late result can reach a send continuation.
            throw timeout;
        }
        if (json == null || json.length() > 2 * 1024 * 1024
                || json.getBytes(StandardCharsets.UTF_8).length > 2 * 1024 * 1024) {
            throw new IOException("Plugin response exceeds 2 MiB");
        }
        JSONObject response = new JSONObject(json);
        if (!response.getBoolean("ok")) {
            String error = response.optString("error", "Plugin operation failed").trim();
            int lastLine = error.lastIndexOf('\n');
            if (lastLine >= 0) error = error.substring(lastLine + 1).trim();
            if (error.isEmpty()) error = "Plugin operation failed";
            throw new IOException(bounded(error, 512));
        }
        return response.opt("result");
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.activeAccountChanged || id == NotificationCenter.appDidLogout) {
            selectAccount(true);
            return;
        }
        if (!isCurrentAccount(account)) {
            return;
        }
        if (id == NotificationCenter.messageReceivedByServer) {
            if (args.length > 6 && Boolean.TRUE.equals(args[6])) { return; } // Scheduled, not sent yet.
            if (args.length > 3 && args[2] instanceof TLRPC.Message && args[3] instanceof Long) {
                observeMessage("message_sent", account, (Long) args[3], (TLRPC.Message) args[2]);
            }
        } else if (args.length > 1 && args[0] instanceof Long && args[1] instanceof List) {
            if (args.length > 2 && Boolean.TRUE.equals(args[2])) {
                return;
            }
            List<?> messages = (List<?>) args[1];
            for (int index = 0; index < Math.min(32, messages.size()); index++) {
                if (messages.get(index) instanceof MessageObject) {
                    TLRPC.Message message = ((MessageObject) messages.get(index)).messageOwner;
                    if (message != null && id == NotificationCenter.didReceiveNewMessages && !message.out) {
                        observeMessage("message_received", account, (Long) args[0], message);
                    } else if (message != null && id == NotificationCenter.replaceMessagesObjects && message.edit_date != 0) {
                        observeMessage("message_edited", account, (Long) args[0], message);
                    }
                }
            }
        }
    }

    private void observeMessage(String event, int account, long dialogId, TLRPC.Message message) {
        if (DialogObject.isEncryptedDialog(dialogId) || message.id <= 0 || message.message == null
                || message.message.length() > 8192) {
            return;
        }
        // Copy immutable values on the notification thread. Never retain live Telegram objects on a worker.
        Map<String, Object> payload = messagePayload(account, dialogId, message.id, message.date,
                message.edit_date, message.out, message.message);
        AccountSelection ticket = selection;
        background(() -> {
            if (ticket != selection) { return null; }
            checkCurrentAccount(account);
            String json = boundedJson(payload);
            try { yougram(account).dispatchEvent(event, payload).get(); }
            catch (Exception | LinkageError error) { Log.w(TAG, "Yougram event: " + describe(error)); }
            if (ticket == selection && isCurrentAccount(account) && exteraReady) {
                awaitExtera(extera.dispatch("message_received".equals(event) ? "message" : event, account, json));
            }
            return null;
        });
    }

    private static Map<String, Object> messagePayload(int account, long dialogId, int messageId,
                                                     int date, int editDate, boolean outgoing, String text) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("account", account);
        payload.put("chat_id", dialogId);
        payload.put("dialog_id", dialogId);
        payload.put("message_id", messageId);
        payload.put("date", date);
        payload.put("edit_date", editDate);
        payload.put("outgoing", outgoing);
        payload.put("text", text);
        return payload;
    }

    private static String boundedJson(Map<String, Object> payload) throws IOException {
        String json = new JSONObject(payload).toString();
        if (json.getBytes(StandardCharsets.UTF_8).length > MAX_JSON_BYTES) {
            throw new IOException("Plugin event exceeds 64 KiB");
        }
        return json;
    }

    private void lifecycle(String event) {
        selectAccount(false); // Also covers account changes made outside LaunchActivity.
        AccountSelection ticket = selection;
        background(() -> {
            if (ticket == selection && exteraReady) {
                awaitExtera(extera.dispatch(event, ticket.account, "{}"));
            }
            return null;
        });
    }

    @Override public void onActivityStarted(Activity activity) {
        startedActivities++;
        selectAccount(false);
    }
    @Override public void onActivityResumed(Activity activity) {
        if (++resumedActivities == 1) { lifecycle("app_resume"); }
    }
    @Override public void onActivityPaused(Activity activity) {
        if (resumedActivities > 0 && --resumedActivities == 0) { lifecycle("app_pause"); }
    }
    @Override public void onActivityStopped(Activity activity) {
        if (startedActivities > 0 && --startedActivities == 0) { lifecycle("app_stop"); }
    }
    @Override public void onActivityCreated(Activity activity, Bundle state) { }
    @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) { }
    @Override public void onActivityDestroyed(Activity activity) { }

    @Override
    public String call(String pluginId, String method, String payloadJson) throws Exception {
        if (payloadJson == null || payloadJson.length() > MAX_JSON_BYTES
                || payloadJson.getBytes(StandardCharsets.UTF_8).length > MAX_JSON_BYTES) {
            throw new IOException("Host request exceeds 64 KiB");
        }
        new JSONObject(payloadJson); // Host calls accept objects, never arbitrary JSON values.
        if ("get_app_info".equals(method)) {
            return new JSONObject().put("account", selection.account).put("tdlib", false)
                    .put("methods", new JSONArray().put("get_app_info")).toString();
        }
        throw new UnsupportedOperationException("UNSUPPORTED_API: this host does not implement the requested method");
    }

    @Override public void log(String pluginId, String level, String message) {
        Log.i(TAG, bounded(pluginId, 120) + ": " + bounded(message, 8192));
    }
    @Override public void onError(String pluginId, String phase, String traceback) {
        Log.e(TAG, bounded(pluginId, 120) + "/" + bounded(phase, 96) + ": " + bounded(traceback, 16384));
    }

    private static String describe(Throwable error) {
        while (error.getCause() != null && (error instanceof java.util.concurrent.ExecutionException
                || error instanceof java.lang.reflect.InvocationTargetException)) {
            error = error.getCause();
        }
        return bounded(error.getClass().getSimpleName() + ": " + error.getMessage(), 4096);
    }

    private static String bounded(String value, int limit) {
        return value == null ? "" : value.substring(0, Math.min(limit, value.length()));
    }
}
