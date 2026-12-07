// SPDX-License-Identifier: GPL-2.0-or-later
// Yougram SDK interface attribution: https://github.com/julfy-0/Yougram, master
// 636782ab13d0e9522a3d4d186cac91fb6d161d8d. This host is an independent implementation.
package org.telegram.messenger.plugins.yougram;

import android.content.Context;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Account-bound SDK 2.1–2.4 host. Lifecycle and plugin invocations run on one bounded worker.
 * Blocking APIs (including construction/install/enable/close) belong off the Android main thread.
 * Native plugins execute with application privileges; permission checks govern host APIs, not native code.
 */
public final class YougramPluginManager implements Closeable {
    /** Platform methods must return promptly and must not synchronously invoke manager lifecycle methods. */
    public interface Platform {
        String appVersion();
        int sdk();
        String language();
        /** Must enqueue UI work and return promptly; do not synchronously call a manager lifecycle API. */
        void toast(String pluginId, String title, String message);
        void log(String pluginId, int level, String message);
    }

    public enum State { INSTALLED, LOADING, LOADED, ENABLING, ENABLED, DISABLING, ERROR }

    public static final class InstalledPlugin {
        public final PluginManifest manifest;
        public final String sha256, abi;
        public final State state;
        public final boolean enabled, restoreEnabled;
        public final Set<String> grantedPermissions;
        public final String errorCode, error;

        private InstalledPlugin(Record r) {
            manifest = r.pkg.manifest;
            sha256 = r.pkg.sha256;
            abi = r.pkg.abi;
            state = r.state;
            enabled = state == State.ENABLED;
            restoreEnabled = r.desired;
            grantedPermissions = Collections.unmodifiableSet(new LinkedHashSet<>(r.grants));
            errorCode = r.errorCode;
            error = r.error;
        }
    }

    public static final class Command {
        public final String pluginId, name, description, usage;
        public final List<String> aliases;
        private Command(String pluginId, String name, String description, String usage, List<String> aliases) {
            this.pluginId = pluginId; this.name = name; this.description = description; this.usage = usage;
            this.aliases = Collections.unmodifiableList(aliases);
        }
        private List<String> names() {
            List<String> all = new ArrayList<>(aliases); all.add(name); return all;
        }
    }

    public static final class Action {
        public final String pluginId, id, title, where, icon;
        private Action(String pluginId, String id, String title, String where, String icon) {
            this.pluginId = pluginId; this.id = id; this.title = title; this.where = where; this.icon = icon;
        }
    }

    private static final class Record {
        final PluginInstaller.Package pkg;
        final PluginStorage store;
        final File data;
        Set<String> grants = new LinkedHashSet<>();
        State state = State.INSTALLED;
        boolean desired;
        long generation;
        String errorCode, error;
        final Map<String, Command> commands = new LinkedHashMap<>();
        final Map<String, Action> actions = new LinkedHashMap<>();
        final ArrayDeque<Long> toasts = new ArrayDeque<>();
        Record(PluginInstaller.Package pkg, PluginStorage store, File data) {
            this.pkg = pkg; this.store = store; this.data = data;
        }
    }

    private static final Map<String, String> METHODS;
    static {
        Map<String, String> methods = new LinkedHashMap<>();
        for (String name : new String[]{"get_app_info", "storage_get", "storage_set", "storage_delete", "storage_keys",
                "storage_clear", "settings_get", "settings_all", "settings_set"}) methods.put(name, null);
        methods.put("toast", "ui");
        methods.put("register_command", "hooks"); methods.put("unregister_command", "hooks");
        methods.put("register_action", "ui"); methods.put("unregister_action", "ui");
        methods.put("send_to_plugin", "ipc");
        METHODS = Collections.unmodifiableMap(methods);
    }

    public final int account;
    private final Platform platform;
    private final File root;
    private final PluginInstaller installer;
    private final RandomAccessFile lockFile;
    private final FileLock fileLock;
    private final Object apiLock = new Object();
    private final Object submissions = new Object();
    private final ConcurrentHashMap<String, Record> records = new ConcurrentHashMap<>();
    private final Map<String, String> scanErrors = new LinkedHashMap<>();
    private final ThreadPoolExecutor worker;
    private volatile Thread workerThread;
    private volatile boolean closing;
    private Future<?> closeTask;
    private long token, runtime;

    public YougramPluginManager(Context context, int account) throws IOException {
        this(new File(context.getApplicationContext().getNoBackupFilesDir(), "yougram"), account,
                AndroidPluginPlatform.processAbis(), new AndroidPluginPlatform(context));
    }

    /** Portable embedding/test entrypoint. processAbis must describe the running process, in preference order. */
    public YougramPluginManager(File privateRoot, int account, List<String> processAbis, Platform platform) throws IOException {
        if (account < 0 || platform == null || processAbis == null || processAbis.isEmpty()) throw new IllegalArgumentException("Account, process ABIs and platform are required");
        this.account = account;
        this.platform = platform;
        root = new File(privateRoot.getCanonicalFile(), "account-" + account);
        PluginFiles.directory(root);
        lockFile = new RandomAccessFile(new File(root, ".host.lock"), "rw");
        FileLock acquired;
        try { acquired = lockFile.getChannel().tryLock(); }
        catch (Exception e) { lockFile.close(); throw new PluginException("ACCOUNT_BUSY", "An account plugin manager is already open", e); }
        if (acquired == null) { lockFile.close(); throw new PluginException("ACCOUNT_BUSY", "An account plugin manager is already open"); }
        fileLock = acquired;
        worker = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(256), task -> {
            Thread t = new Thread(() -> { workerThread = Thread.currentThread(); task.run(); }, "yougram-plugins-" + account);
            t.setDaemon(true);
            return t;
        }, new ThreadPoolExecutor.AbortPolicy());
        try {
            installer = new PluginInstaller(root, processAbis);
            PluginFiles.directory(new File(root, "registry"));
            scan();
            token = NativeBridge.register(this);
        } catch (IOException | RuntimeException e) {
            worker.shutdown();
            fileLock.release(); lockFile.close();
            throw e;
        }
    }

    /** Import and hash a ZIP, then atomically select it. New or updated packages start disabled with no grants. */
    public InstalledPlugin install(InputStream input) throws IOException {
        if (input == null) throw new IllegalArgumentException("input");
        return run(() -> {
            PluginInstaller.Package pkg = installer.install(input);
            if (records.size() >= 64 && !records.containsKey(pkg.manifest.id)) throw new PluginException("PLUGIN_LIMIT", "At most 64 plugins per account");
            Record next = record(pkg);
            Record previous = records.get(pkg.manifest.id);
            if (previous != null) stop(previous);
            persist(next);
            synchronized (apiLock) { records.put(pkg.manifest.id, next); }
            return snapshot(next);
        });
    }

    public List<InstalledPlugin> list() {
        synchronized (apiLock) {
            List<InstalledPlugin> list = new ArrayList<>();
            for (Record r : ordered()) list.add(new InstalledPlugin(r));
            return Collections.unmodifiableList(list);
        }
    }

    /** Invalid on-disk records are reported explicitly, never loaded. */
    public Map<String, String> scanErrors() { synchronized (apiLock) { return Collections.unmodifiableMap(new LinkedHashMap<>(scanErrors)); } }

    public InstalledPlugin load(String id) throws IOException {
        return run(() -> { Record r = get(id); loadRecord(r); return snapshot(r); });
    }

    /** Uses previously granted permissions. Install starts with an empty grant set. */
    public InstalledPlugin enable(String id) throws IOException {
        return run(() -> { Record r = get(id); enableRecord(r); return snapshot(r); });
    }

    /** Grants must be a subset of the manifest; the UI can pass the permissions the user selected. */
    public InstalledPlugin enable(String id, Set<String> grantedPermissions) throws IOException {
        Set<String> copy = new LinkedHashSet<>(grantedPermissions);
        return run(() -> {
            Record r = get(id);
            if (!r.pkg.manifest.permissions.containsAll(copy)) throw new PluginException("PERMISSION_DENIED", "Grant was not declared in the manifest");
            if (!r.grants.equals(copy)) {
                stop(r);
                synchronized (apiLock) { r.grants = copy; }
                persist(r);
            }
            enableRecord(r);
            return snapshot(r);
        });
    }

    /** Disabling calls on_disable, removes registrations and dlcloses the library. */
    public InstalledPlugin disable(String id) throws IOException {
        return run(() -> {
            Record r = get(id);
            synchronized (apiLock) { r.desired = false; }
            IOException error = null;
            try { persist(r); } catch (IOException e) { error = e; }
            try { stop(r); } catch (IOException e) { if (error == null) error = e; else error.addSuppressed(e); }
            if (error != null) { failure(r, error); throw error; }
            return snapshot(r);
        });
    }

    public InstalledPlugin unload(String id) throws IOException { return disable(id); }

    /** Explicit startup entrypoint, after the application's native library has been loaded. */
    public List<InstalledPlugin> restoreEnabled() throws IOException {
        return run(() -> {
            for (Record r : ordered()) if (r.desired) {
                try { enableRecord(r); }
                catch (IOException e) { failure(r, e); }
            }
            return list();
        });
    }

    public Map<String, Object> settings(String id) throws IOException {
        Record r = get(id);
        return Collections.unmodifiableMap(r.store.settings(r.pkg.manifest));
    }

    /** Validate the entire update before persisting; changed keys generate targeted settings_changed events. */
    public void setSettings(String id, Map<String, ?> values) throws IOException {
        Map<String, Object> copy = PluginJson.object(PluginJson.bytes(values));
        run(() -> {
            Record r = get(id);
            Map<String, Object> changed = r.store.setSettings(r.pkg.manifest, copy);
            for (Map.Entry<String, Object> entry : changed.entrySet()) {
                emitNow(r, "settings_changed", PluginJson.bytes(PluginJson.of("key", entry.getKey(), "value", entry.getValue())), null);
            }
            return null;
        });
    }

    /** Broadcast only the SDK's message events. Message data requires chat.read at execution time. */
    public Future<?> dispatchEvent(String event, Map<String, ?> payload) throws IOException {
        if (!isMessageEvent(event)) throw new PluginException("INVALID_EVENT", "Broadcast requires an SDK message event");
        byte[] json = PluginJson.bytes(payload);
        Map<Record, Long> recipients = new LinkedHashMap<>();
        synchronized (apiLock) {
            for (Record r : ordered()) if (r.state == State.ENABLED && r.grants.contains("chat.read")) recipients.put(r, r.generation);
        }
        return enqueue(() -> {
            for (Map.Entry<Record, Long> entry : recipients.entrySet()) {
                Record r = entry.getKey();
                synchronized (apiLock) { if (r.generation != entry.getValue()) continue; }
                emitNow(r, event, json, "chat.read");
            }
            return null;
        });
    }

    public Future<?> dispatchEvent(String pluginId, String event, Map<String, ?> payload) throws IOException {
        String permission = eventPermission(event);
        return queueEvent(get(pluginId), event, PluginJson.bytes(payload), permission);
    }

    /**
     * SDK before_send/before_edit hooks, highest priority first; equal priority uses plugin id order.
     * Returns a defensive copy with patches merged and cancel:true preserved. A 1500 ms timeout
     * returns the original object. Native execution cannot be interrupted; no late result is applied.
     */
    public Map<String, Object> interceptHook(String hook, Map<String, ?> payload) throws IOException {
        if (!hook.equals("before_send") && !hook.equals("before_edit")) throw new PluginException("INVALID_HOOK", "Unsupported hook name");
        byte[] input = PluginJson.bytes(payload);
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(1500);
        Future<Map<String, Object>> task = enqueue(() -> {
            Map<String, Object> current = PluginJson.object(input);
            for (Record r : ordered()) {
                if (System.nanoTime() >= deadline) return PluginJson.object(input);
                synchronized (apiLock) { if (r.state != State.ENABLED || !r.grants.contains("hooks")) continue; }
                try {
                    byte[] result = NativeBridge.hook(runtime, utf8(r.pkg.manifest.id), utf8(hook), PluginJson.bytes(current));
                    if (System.nanoTime() >= deadline) return PluginJson.object(input);
                    if (result == null) continue;
                    Map<String, Object> patch = PluginJson.object(result);
                    if (Boolean.FALSE.equals(patch.get("ok")) && patch.containsKey("code")) { checkNative(result); }
                    if ((patch.containsKey("cancel") && !(patch.get("cancel") instanceof Boolean))
                            || (patch.containsKey("text") && !(patch.get("text") instanceof String))) throw new PluginException("INVALID_HOOK_RESULT", "Invalid hook result");
                    current.putAll(patch);
                    if (Boolean.TRUE.equals(current.get("cancel"))) break;
                } catch (IOException e) { failure(r, e); }
            }
            return current;
        });
        try { return task.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS); }
        catch (TimeoutException e) { return PluginJson.object(input); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new PluginException("INTERRUPTED", "Hook wait interrupted", e); }
        catch (ExecutionException e) { throw io(e.getCause()); }
    }

    public List<Command> commands() {
        synchronized (apiLock) {
            List<Command> list = new ArrayList<>();
            for (Record r : ordered()) if (r.state == State.ENABLED) list.addAll(r.commands.values());
            return Collections.unmodifiableList(list);
        }
    }

    public List<Action> actions() {
        synchronized (apiLock) {
            List<Action> list = new ArrayList<>();
            for (Record r : ordered()) if (r.state == State.ENABLED) list.addAll(r.actions.values());
            return Collections.unmodifiableList(list);
        }
    }

    /** Returns true if the UI should consume this slash command instead of sending a message. */
    public boolean dispatchCommand(long chatId, String text, long replyTo) throws IOException {
        if (!text.startsWith("/")) return false;
        int split = 0;
        while (split < text.length() && !Character.isWhitespace(text.charAt(split))) split++;
        String name = text.substring(1, split).split("@", 2)[0].toLowerCase(java.util.Locale.ROOT);
        synchronized (apiLock) {
            for (Record r : ordered()) if (r.state == State.ENABLED && r.grants.contains("hooks")) {
                for (Command command : r.commands.values()) if (command.names().contains(name)) {
                    queueEvent(r, "command", PluginJson.bytes(PluginJson.of("chat_id", chatId, "name", command.name,
                            "args", text.substring(split).trim(), "reply_to", replyTo)), "hooks");
                    return true;
                }
            }
        }
        return false;
    }

    public void invokeAction(String pluginId, String actionId, long chatId, long messageId) throws IOException {
        Record r = get(pluginId);
        synchronized (apiLock) {
            if (r.state != State.ENABLED || !r.actions.containsKey(actionId)) throw new PluginException("NOT_FOUND", "Plugin action is unavailable");
            queueEvent(r, "action", PluginJson.bytes(PluginJson.of("id", actionId, "chat_id", chatId, "message_id", messageId)), "ui");
        }
    }

    @Override public void close() throws IOException {
        if (Thread.currentThread() == workerThread) throw new PluginException("REENTRANT_CLOSE", "Close must be called outside the plugin worker");
        synchronized (submissions) {
            if (closeTask == null) {
                // Bounded queues may be full: finish already accepted work before submitting cleanup.
                closing = true;
                java.util.concurrent.FutureTask<Void> cleanup = new java.util.concurrent.FutureTask<>(() -> {
                    IOException error = null;
                    try {
                        for (Record r : ordered()) try { stop(r); } catch (IOException e) { error = e; }
                        if (runtime != 0) { NativeBridge.destroy(runtime); runtime = 0; }
                    } finally {
                        NativeBridge.unregister(token);
                        try { fileLock.release(); } finally { lockFile.close(); }
                    }
                    if (error != null) throw error;
                    return null;
                });
                closeTask = cleanup;
                // shutdown() drains the queue; a separate cleanup thread can then own native teardown.
                worker.shutdown();
                Thread finisher = new Thread(() -> {
                    boolean interrupted = false;
                    for (;;) {
                        try { if (worker.awaitTermination(1, TimeUnit.SECONDS)) break; }
                        catch (InterruptedException e) { interrupted = true; }
                    }
                    cleanup.run();
                    if (interrupted) Thread.currentThread().interrupt();
                }, "yougram-close-" + account);
                finisher.setDaemon(true);
                finisher.start();
            }
        }
        await(closeTask);
    }

    byte[] onNativeCall(byte[] idBytes, byte[] methodBytes, byte[] args) {
        try {
            String id = PluginJson.utf8(idBytes), method = PluginJson.utf8(methodBytes);
            if (!method.matches("[a-z_]{1,64}") || !METHODS.containsKey(method)) throw new PluginException("UNSUPPORTED_API", "This host does not implement the requested API method");
            Map<String, Object> arguments = PluginJson.object(args);
            synchronized (apiLock) {
                Record r = get(id);
                if (r.state == State.INSTALLED || r.state == State.ERROR) throw new PluginException("PLUGIN_STOPPED", "Plugin is not loaded");
                String need = METHODS.get(method);
                if (need != null && !r.grants.contains(need)) throw new PluginException("PERMISSION_DENIED", "Required permission: " + need);
                if (r.state == State.DISABLING && (method.startsWith("register_") || method.equals("send_to_plugin") || method.equals("toast"))) throw new PluginException("PLUGIN_STOPPING", "Plugin is stopping");
                Object result = call(r, method, arguments);
                return PluginJson.bytes(PluginJson.of("ok", true, "result", result));
            }
        } catch (Throwable e) {
            String code = e instanceof PluginException ? ((PluginException) e).code : e instanceof IOException ? "IO_ERROR" : "HOST_ERROR";
            String message = e instanceof PluginException ? e.getMessage() : "Host operation failed";
            try { return PluginJson.bytes(PluginJson.of("ok", false, "error", message, "code", code)); }
            catch (PluginException impossible) { return utf8("{\"ok\":false,\"error\":\"Host error\",\"code\":\"HOST_ERROR\"}"); }
        }
    }

    void onNativeNotify(byte[] id, byte[] title, byte[] message) {
        try { onNativeCall(id, utf8("toast"), PluginJson.bytes(PluginJson.of("title", PluginJson.utf8(title), "message", PluginJson.utf8(message)))); }
        catch (PluginException ignored) { }
    }

    void onNativeLog(byte[] id, int level, byte[] message) {
        try {
            String pid = PluginJson.utf8(id);
            if (records.containsKey(pid)) platform.log(pid, Math.max(0, Math.min(3, level)), PluginJson.utf8(message));
        } catch (RuntimeException | PluginException ignored) { }
    }

    private Object call(Record r, String method, Map<String, Object> a) throws IOException {
        switch (method) {
            case "get_app_info": return PluginJson.of("api", "2.4", "api_major", 2, "api_minor", 4,
                    "app_version", platform.appVersion(), "sdk", platform.sdk(), "abi", r.pkg.abi, "plugin_id", r.pkg.manifest.id,
                    "data_dir", r.data.getAbsolutePath(), "language", platform.language(), "account", account,
                    "permissions", r.grants, "methods", METHODS.keySet(), "tdlib", false);
            case "storage_get": return r.store.get(PluginJson.string(a, "key"));
            case "storage_set": return r.store.set(PluginJson.string(a, "key"), a.get("value"));
            case "storage_delete": return r.store.delete(PluginJson.string(a, "key"));
            case "storage_clear": return r.store.clear();
            case "storage_keys": return r.store.keys(PluginJson.string(a, "prefix", ""));
            case "settings_get": {
                String key = PluginJson.string(a, "key");
                r.pkg.manifest.setting(key);
                return r.store.settings(r.pkg.manifest).get(key);
            }
            case "settings_all": return r.store.settings(r.pkg.manifest);
            case "settings_set": r.store.setSettings(r.pkg.manifest, PluginJson.of(PluginJson.string(a, "key"), a.get("value"))); return true;
            case "toast": {
                String title = PluginManifest.text(a, "title", "", 120), message = PluginManifest.text(a, "message", "", 2000);
                long now = System.nanoTime();
                while (!r.toasts.isEmpty() && now - r.toasts.peekFirst() >= TimeUnit.SECONDS.toNanos(10)) r.toasts.removeFirst();
                if (r.toasts.size() >= 5) throw new PluginException("RATE_LIMIT", "At most five plugin toasts per ten seconds");
                r.toasts.addLast(now);
                platform.toast(r.pkg.manifest.id, title, message);
                return true;
            }
            case "register_command": return registerCommand(r, a);
            case "unregister_command": r.commands.remove(commandName(PluginJson.string(a, "name"))); return true;
            case "register_action": {
                String id = PluginManifest.text(a, "id", null, 64);
                if (!id.matches("[A-Za-z0-9_.-]{1,64}")) throw new PluginException("INVALID_ARGUMENT", "Invalid action id");
                String title = PluginManifest.text(a, "title", null, 60).trim();
                String where = PluginManifest.text(a, "where", "message_menu", 32);
                if (title.isEmpty() || (!where.equals("chat_menu") && !where.equals("message_menu"))) throw new PluginException("INVALID_ARGUMENT", "Invalid action title or location");
                if (!r.actions.containsKey(id) && r.actions.size() >= 32) throw new PluginException("REGISTRY_LIMIT", "At most 32 actions per plugin");
                r.actions.put(id, new Action(r.pkg.manifest.id, id, title, where, PluginManifest.text(a, "icon", "", 64)));
                return true;
            }
            case "unregister_action": r.actions.remove(PluginJson.string(a, "id")); return true;
            case "send_to_plugin": {
                Record target = get(PluginJson.string(a, "plugin_id"));
                if (target == r || target.state != State.ENABLED || !target.grants.contains("ipc")) throw new PluginException("IPC_UNAVAILABLE", "IPC recipient is unavailable");
                byte[] bytes = PluginJson.bytes(PluginJson.of("from", r.pkg.manifest.id, "payload", a.get("payload")));
                if (bytes.length > 64 * 1024) throw new PluginException("SIZE_LIMIT", "IPC exceeds 64 KiB");
                queueEvent(target, "plugin_message", bytes, "ipc");
                return true;
            }
            default: throw new PluginException("UNSUPPORTED_API", "API method is unavailable");
        }
    }

    private boolean registerCommand(Record r, Map<String, Object> a) throws IOException {
        String name = commandName(PluginJson.string(a, "name"));
        Set<String> aliases = new LinkedHashSet<>();
        for (Object raw : PluginManifest.array(a, "aliases", 8)) {
            if (!(raw instanceof String)) throw new PluginException("INVALID_ARGUMENT", "Command aliases must be strings");
            String alias = commandName((String) raw);
            if (!alias.equals(name)) aliases.add(alias);
        }
        Command candidate = new Command(r.pkg.manifest.id, name, PluginManifest.text(a, "description", "", 200),
                PluginManifest.text(a, "usage", "", 200), new ArrayList<>(aliases));
        for (Record other : records.values()) for (Command command : other.commands.values()) {
            if (other == r && command.name.equals(name)) continue;
            for (String taken : command.names()) if (candidate.names().contains(taken)) throw new PluginException("COMMAND_CONFLICT", "Command name or alias is already registered");
        }
        if (!r.commands.containsKey(name) && r.commands.size() >= 32) throw new PluginException("REGISTRY_LIMIT", "At most 32 commands per plugin");
        r.commands.put(name, candidate);
        return true;
    }

    private void loadRecord(Record r) throws IOException {
        synchronized (apiLock) { if (r.state == State.LOADED || r.state == State.ENABLED) return; }
        try {
            installer.read(r.pkg.directory, r.pkg.sha256); // Recheck all hashes immediately before executing any code.
            if (runtime == 0) {
                try { runtime = NativeBridge.create(token); }
                catch (UnsatisfiedLinkError e) { throw new PluginException("HOST_UNAVAILABLE", "The Yougram JNI host has not been linked or loaded", e); }
                if (runtime == 0) throw new PluginException("HOST_UNAVAILABLE", "Could not initialize native host");
            }
            synchronized (apiLock) { r.state = State.LOADING; r.error = null; r.errorCode = null; r.generation++; }
            checkNative(NativeBridge.load(runtime, utf8(r.pkg.manifest.id), utf8(r.pkg.library.getAbsolutePath()), utf8(r.data.getAbsolutePath())));
            synchronized (apiLock) { r.state = State.LOADED; }
        } catch (IOException e) {
            failure(r, e);
            synchronized (apiLock) { r.commands.clear(); r.actions.clear(); r.state = State.ERROR; }
            throw e;
        }
    }

    private void enableRecord(Record r) throws IOException {
        synchronized (apiLock) { if (r.state == State.ENABLED) return; }
        loadRecord(r);
        boolean previousDesired = r.desired;
        try {
            synchronized (apiLock) { r.state = State.ENABLING; }
            checkNative(NativeBridge.setEnabled(runtime, utf8(r.pkg.manifest.id), true));
            synchronized (apiLock) { r.state = State.ENABLED; r.desired = true; }
            persist(r);
        } catch (IOException e) {
            try { stop(r); } catch (IOException cleanup) { e.addSuppressed(cleanup); }
            synchronized (apiLock) { r.desired = previousDesired; }
            failure(r, e); throw e;
        }
    }

    private void stop(Record r) throws IOException {
        State previous;
        synchronized (apiLock) { previous = r.state; r.state = State.DISABLING; r.generation++; }
        try {
            if (runtime != 0 && previous != State.INSTALLED && previous != State.ERROR) checkNative(NativeBridge.unload(runtime, utf8(r.pkg.manifest.id)));
        } finally {
            synchronized (apiLock) {
                r.commands.clear(); r.actions.clear(); r.toasts.clear(); r.state = State.INSTALLED;
            }
        }
    }

    private Future<?> queueEvent(Record r, String name, byte[] json, String permission) throws IOException {
        final long generation;
        synchronized (apiLock) { generation = r.generation; }
        return enqueue(() -> {
            synchronized (apiLock) { if (generation != r.generation) return null; }
            emitNow(r, name, json, permission);
            return null;
        });
    }

    private void emitNow(Record r, String name, byte[] json, String permission) throws IOException {
        synchronized (apiLock) { if (r.state != State.ENABLED || (permission != null && !r.grants.contains(permission))) return; }
        try { checkNative(NativeBridge.event(runtime, utf8(r.pkg.manifest.id), utf8(name), json)); }
        catch (IOException e) { failure(r, e); throw e; }
    }

    private Record record(PluginInstaller.Package pkg) throws IOException {
        String id = pkg.manifest.id;
        File data = PluginFiles.inside(root, "data/" + id);
        PluginFiles.directory(data);
        return new Record(pkg, new PluginStorage(PluginFiles.inside(root, "stores/" + id)), data);
    }

    private void scan() throws IOException {
        File[] files = new File(root, "registry").listFiles();
        if (files == null || files.length > 64) throw new PluginException("PLUGIN_LIMIT", "Invalid plugin registry or plugin limit exceeded");
        for (File file : files) {
            if (!file.getName().endsWith(".json")) continue;
            String id = file.getName().substring(0, file.getName().length() - 5);
            try {
                if (!id.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,119}")) throw new PluginException("INVALID_MANIFEST", "Invalid registry id");
                PluginFiles.inside(new File(root, "registry"), file.getName());
                Map<String, Object> state = PluginJson.object(PluginFiles.read(file, 16384));
                String sha = PluginJson.string(state, "sha256");
                File directory = PluginFiles.inside(root, "packages/" + id + "/" + sha);
                PluginInstaller.Package pkg = installer.read(directory, sha);
                if (!pkg.manifest.id.equals(id)) throw new PluginException("INVALID_MANIFEST", "Registry and manifest ids differ");
                Record r = record(pkg);
                for (Object permission : PluginManifest.array(state, "grants", 9)) {
                    if (!(permission instanceof String) || !r.pkg.manifest.permissions.contains(permission)) throw new PluginException("PERMISSION_DENIED", "Invalid stored grant");
                    r.grants.add((String) permission);
                }
                if (!(state.get("enabled") instanceof Boolean)) throw new PluginException("INVALID_JSON", "Invalid saved enabled state");
                r.desired = Boolean.TRUE.equals(state.get("enabled"));
                records.put(id, r);
            } catch (IOException e) { scanErrors.put(id, e instanceof PluginException ? ((PluginException) e).code : "IO_ERROR"); }
        }
    }

    private void persist(Record r) throws IOException {
        PluginFiles.atomic(new File(root, "registry/" + r.pkg.manifest.id + ".json"),
                PluginJson.bytes(PluginJson.of("sha256", r.pkg.sha256, "enabled", r.desired, "grants", r.grants)));
    }

    private Record get(String id) throws PluginException {
        Record r = records.get(id);
        if (r == null) throw new PluginException("NOT_FOUND", "Plugin is not installed");
        return r;
    }

    private List<Record> ordered() {
        List<Record> list = new ArrayList<>(records.values());
        list.sort(Comparator.<Record>comparingInt(r -> -r.pkg.manifest.priority).thenComparing(r -> r.pkg.manifest.id));
        return list;
    }

    private InstalledPlugin snapshot(Record r) { synchronized (apiLock) { return new InstalledPlugin(r); } }
    private void failure(Record r, IOException e) {
        synchronized (apiLock) { r.errorCode = e instanceof PluginException ? ((PluginException) e).code : "IO_ERROR"; r.error = e.getMessage(); }
    }

    private <T> Future<T> enqueue(Callable<T> task) throws IOException {
        synchronized (submissions) {
            if (closing) throw new PluginException("HOST_CLOSED", "Plugin manager is closed");
            try { return worker.submit(task); }
            catch (RejectedExecutionException e) { throw new PluginException("HOST_BUSY", "Plugin worker queue is full", e); }
        }
    }

    private <T> T run(Callable<T> task) throws IOException {
        if (Thread.currentThread() == workerThread) {
            try { return task.call(); } catch (Exception e) { throw io(e); }
        }
        return await(enqueue(task));
    }

    private static <T> T await(Future<T> task) throws IOException {
        try { return task.get(); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new PluginException("INTERRUPTED", "Plugin operation wait interrupted", e); }
        catch (ExecutionException e) { throw io(e.getCause()); }
    }

    private static IOException io(Throwable e) {
        return e instanceof IOException ? (IOException) e : new PluginException("HOST_ERROR", "Plugin operation failed", e);
    }

    private static void checkNative(byte[] result) throws IOException {
        if (result == null) return;
        Map<String, Object> error = PluginJson.object(result);
        throw new PluginException(PluginJson.string(error, "code", "NATIVE_ERROR"), PluginJson.string(error, "error", "Native plugin operation failed"));
    }

    private static String commandName(String raw) throws PluginException {
        String name = raw.toLowerCase(java.util.Locale.ROOT);
        if (name.startsWith("/")) name = name.substring(1);
        if (!name.matches("[a-z0-9_]{1,32}")) throw new PluginException("INVALID_ARGUMENT", "Invalid command name");
        return name;
    }

    private static boolean isMessageEvent(String event) {
        return "message_received".equals(event) || "message_sent".equals(event) || "message_edited".equals(event) || "message_deleted".equals(event);
    }

    private static String eventPermission(String event) throws PluginException {
        if (isMessageEvent(event)) return "chat.read";
        if ("command".equals(event)) return "hooks";
        if ("action".equals(event)) return "ui";
        if ("plugin_message".equals(event)) return "ipc";
        if ("settings_changed".equals(event)) return null;
        throw new PluginException("INVALID_EVENT", "Event is not implemented by this host");
    }

    private static byte[] utf8(String text) { return text.getBytes(StandardCharsets.UTF_8); }
}
