// SPDX-License-Identifier: GPL-2.0-or-later
package org.telegram.messenger.plugins.yougram;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

public final class PluginHostTest {
    private static int assertions;
    private static void check(boolean value) { assertions++; if (!value) throw new AssertionError("Assertion " + assertions); }
    private interface Checked { void run() throws Exception; }
    private static void rejects(Checked task) throws Exception {
        try { task.run(); throw new AssertionError("Expected rejection"); }
        catch (PluginException expected) { assertions++; }
    }
    private static byte[] bytes(String text) { return text.getBytes(StandardCharsets.UTF_8); }
    private static Map<String, Object> json(String text) throws PluginException { return PluginJson.object(bytes(text)); }
    private static PluginManifest manifest(String extra) throws Exception {
        return PluginManifest.parse(bytes("{\"id\":\"test.fixture\",\"name\":\"Fixture\",\"version\":\"1\",\"api\":\"2.4\"" + extra + "}"));
    }

    private static void core(File fixtures, String abi) throws Exception {
        for (int minor = 1; minor <= 4; minor++) {
            check(PluginManifest.parse(bytes("{\"id\":\"x\",\"name\":\"X\",\"version\":\"1\",\"api\":\"2." + minor + "\"}")).minor == minor);
        }
        for (String api : new String[]{"1.0", "2.0", "2", "2.5", "3.1", "2.4.0"}) {
            rejects(() -> PluginManifest.parse(bytes("{\"id\":\"x\",\"name\":\"X\",\"version\":\"1\",\"api\":\"" + api + "\"}")));
        }
        rejects(() -> manifest(",\"id\":\"other\""));
        rejects(() -> manifest(",\"entry\":\"../lib.so\""));
        rejects(() -> manifest(",\"bundled\":true"));
        rejects(() -> manifest(",\"permissions\":[\"root\"]"));
        rejects(() -> manifest(",\"permissions\":[\"ui\",\"ui\"]"));
        rejects(() -> manifest(",\"priority\":100.5"));
        rejects(() -> manifest(",\"settings\":[{\"key\":\"x\"},{\"key\":\"x\"}]"));
        rejects(() -> manifest(",\"settings\":[{\"key\":\"x\",\"type\":\"choice\"}]"));
        rejects(() -> manifest(",\"settings\":[{\"key\":\"x\",\"type\":\"number\",\"default\":4,\"max\":3}]"));
        rejects(() -> json("{\"x\":1,\"x\":2}"));
        rejects(() -> json("{\"x\":01}"));
        rejects(() -> json("{\"x\":NaN}"));
        rejects(() -> json("{\"x\":\"\\uD800\"}"));
        rejects(() -> json("{\"x\":\"\\u１２３４\"}"));
        rejects(() -> json("{\"x\":true} garbage"));
        rejects(() -> json("{\"x\":'single quotes'}"));
        rejects(() -> PluginJson.object(new byte[]{(byte) 0xc0, (byte) 0x80}));
        check(json(new String(PluginJson.bytes(PluginJson.of("text", "Привет 😀", "id", 9007199254740991L)), StandardCharsets.UTF_8))
                .get("id").equals(9007199254740991L));
        for (String path : new String[]{"../a", "/a", "a/../b", "a\\b", "a//b", "a/./b", "C:/a", "a/ b", "a\0b"}) rejects(() -> PluginInstaller.safePath(path, false));
        PluginInstaller importer = new PluginInstaller(new File(fixtures, "imported"), Collections.singletonList(abi));
        PluginInstaller.Package pkg;
        try (FileInputStream in = new FileInputStream(new File(fixtures, "valid.ygplugin"))) { pkg = importer.install(in); }
        check(pkg.abi.equals(abi) && pkg.sha256.matches("[a-f0-9]{64}"));
        check(pkg.sha256.equals(PluginFiles.hash(new File(fixtures, "valid.ygplugin"), PluginInstaller.MAX_ARCHIVE)));
        check(importer.read(pkg.directory, pkg.sha256).manifest.id.equals("test.fixture"));
        try (FileInputStream in = new FileInputStream(new File(fixtures, "directories.ygplugin"))) {
            check(importer.install(in).manifest.id.equals("test.fixture"));
        }
        ByteArrayOutputStream descriptorBytes = new ByteArrayOutputStream();
        try (ZipOutputStream out = new ZipOutputStream(descriptorBytes); ZipFile input = new ZipFile(new File(fixtures, "valid.ygplugin"))) {
            java.util.Enumeration<? extends ZipEntry> entries = input.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                out.putNextEntry(new ZipEntry(entry.getName()));
                try (java.io.InputStream stream = input.getInputStream(entry)) { stream.transferTo(out); }
                out.closeEntry();
            }
        }
        check(importer.install(new ByteArrayInputStream(descriptorBytes.toByteArray())).manifest.id.equals("test.fixture"));
        for (File file : fixtures.listFiles()) if (file.getName().startsWith("bad-") && file.getName().endsWith(".ygplugin")) {
            rejects(() -> { try (FileInputStream in = new FileInputStream(file)) { importer.install(in); } });
        }
        rejects(() -> new PluginInstaller(new File(fixtures, "wrong-abi"), Collections.singletonList("unknown")).install(new FileInputStream(new File(fixtures, "valid.ygplugin"))));
        rejects(() -> importer.install(new ByteArrayInputStream(new byte[(int) PluginInstaller.MAX_ARCHIVE + 1])));
        File library = pkg.library;
        check(library.setWritable(true));
        Files.write(library.toPath(), new byte[]{0});
        rejects(() -> importer.read(pkg.directory, pkg.sha256));
        PluginManifest schema = manifest(",\"settings\":[{\"key\":\"count\",\"type\":\"number\",\"default\":3,\"min\":1,\"max\":10},"
                + "{\"key\":\"on\",\"type\":\"switch\"},{\"key\":\"mode\",\"type\":\"choice\",\"options\":[\"a\",\"b\"]}]");
        File storeDirectory = new File(fixtures, "store");
        PluginStorage store = new PluginStorage(storeDirectory);
        check(store.settings(schema).get("count").equals(3L));
        store.setSettings(schema, PluginJson.of("count", "7", "on", "true", "mode", "b"));
        check(new PluginStorage(storeDirectory).settings(schema).get("count").equals(7L));
        rejects(() -> store.setSettings(schema, PluginJson.of("on", false, "count", 11)));
        check(store.settings(schema).get("on").equals(true)); // Failed multi-key update is atomic.
        rejects(() -> store.setSettings(schema, PluginJson.of("count", "Infinity")));
        rejects(() -> store.setSettings(schema, PluginJson.of("mode", "c")));
        store.set("привет", "😀");
        check(new PluginStorage(storeDirectory).get("привет").equals("😀"));
        rejects(() -> store.set("key", 3));
        String big = new String(new char[64 * 1024]).replace('\0', 'x');
        for (int i = 0; i < 7; i++) store.set("large" + i, big);
        rejects(() -> store.set("large7", big));
        check(store.keys("large").size() == 7);
        store.clear();
        check(store.keys("").isEmpty() && store.settings(schema).get("count").equals(7L));
    }

    private static Object call(YougramPluginManager manager, String method, Map<String, ?> args) throws Exception {
        Map<String, Object> response = PluginJson.object(manager.onNativeCall(bytes("test.fixture"), bytes(method), PluginJson.bytes(args)));
        check(Boolean.TRUE.equals(response.get("ok")));
        return response.get("result");
    }

    private static void jni(File fixtures, String abi) throws Exception {
        System.load(new File(fixtures, "libyougram_test.so").getAbsolutePath());
        AtomicInteger toasts = new AtomicInteger(), logs = new AtomicInteger();
        YougramPluginManager.Platform platform = new YougramPluginManager.Platform() {
            public String appVersion() { return "test"; }
            public int sdk() { return 36; }
            public String language() { return "en"; }
            public void toast(String id, String title, String message) { check(title.equals("Тест 😀") && message.equals("Привет 🌍")); toasts.incrementAndGet(); }
            public void log(String id, int level, String message) { check(message.equals("Загрузка 😀")); logs.incrementAndGet(); }
        };
        File privateRoot = new File(fixtures, "manager");
        YougramPluginManager manager = new YougramPluginManager(privateRoot, 0, Collections.singletonList(abi), platform);
        rejects(() -> new YougramPluginManager(privateRoot, 0, Collections.singletonList(abi), platform));
        try (FileInputStream in = new FileInputStream(new File(fixtures, "valid.ygplugin"))) {
            check(!manager.install(in).enabled);
        }
        check(manager.list().get(0).grantedPermissions.isEmpty());
        check(manager.enable("test.fixture", new LinkedHashSet<>(Arrays.asList("ui", "hooks", "chat.read"))).enabled);
        check(manager.commands().size() == 1 && manager.actions().size() == 1 && toasts.get() == 1);
        Map<String, Object> app = PluginJson.map(call(manager, "get_app_info", Collections.emptyMap()));
        check(app.get("account").equals(0L) && app.get("tdlib").equals(false));
        check(call(manager, "storage_get", PluginJson.of("key", "loaded")).equals("yes"));
        Map<String, Object> unsupported = PluginJson.object(manager.onNativeCall(bytes("test.fixture"), bytes("send_message"), bytes("{}")));
        check(unsupported.get("code").equals("UNSUPPORTED_API"));
        check(PluginJson.object(manager.onNativeCall(bytes("test.fixture"), bytes("storage_get"), bytes("{bad"))).get("ok").equals(false));
        manager.dispatchEvent("message_received", PluginJson.of("text", "Привет 😀")).get(5, TimeUnit.SECONDS);
        check(call(manager, "storage_get", PluginJson.of("key", "event")).equals("Привет 😀"));
        check(manager.dispatchCommand(1, "/p args 😀", 2));
        manager.invokeAction("test.fixture", "wave", 1, 2);
        manager.dispatchEvent("message_received", PluginJson.of("text", "Привет 😀")).get();
        check(call(manager, "storage_get", PluginJson.of("key", "command")).equals("ping"));
        check(call(manager, "storage_get", PluginJson.of("key", "action")).equals("wave"));
        manager.setSettings("test.fixture", PluginJson.of("count", "5"));
        check(manager.settings("test.fixture").get("count").equals(5L));
        check(call(manager, "storage_get", PluginJson.of("key", "settings_event")).equals("yes"));
        check(manager.interceptHook("before_send", PluginJson.of("chat_id", 1, "text", "original")).get("text").equals("Изменено 😀"));
        check(manager.interceptHook("before_send", PluginJson.of("chat_id", 1, "text", "cancel_me")).get("cancel").equals(true));
        check(manager.interceptHook("before_send", PluginJson.of("text", "bad_json")).get("text").equals("bad_json"));
        check(manager.interceptHook("before_send", PluginJson.of("text", "bad_utf8")).get("text").equals("bad_utf8"));
        long start = System.nanoTime();
        check(manager.interceptHook("before_send", PluginJson.of("text", "slow")).get("text").equals("slow"));
        check(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start) < 1650);
        manager.disable("test.fixture"); // Waits for timed-out native execution before dlclose.
        check(manager.commands().isEmpty() && manager.actions().isEmpty());
        manager.enable("test.fixture", Collections.emptySet());
        check(manager.commands().isEmpty() && manager.actions().isEmpty() && toasts.get() == 1);
        check(manager.interceptHook("before_send", PluginJson.of("text", "original")).get("text").equals("original"));
        call(manager, "storage_set", PluginJson.of("key", "event", "value", "untouched"));
        manager.dispatchEvent("message_received", PluginJson.of("text", "Привет 😀")).get();
        check(call(manager, "storage_get", PluginJson.of("key", "event")).equals("untouched"));
        check(PluginJson.object(manager.onNativeCall(bytes("test.fixture"), bytes("toast"), bytes("{}"))).get("code").equals("PERMISSION_DENIED"));
        manager.enable("test.fixture", new LinkedHashSet<>(Arrays.asList("ui", "hooks", "chat.read")));
        YougramPluginManager other = new YougramPluginManager(privateRoot, 1, Collections.singletonList(abi), platform);
        try (FileInputStream in = new FileInputStream(new File(fixtures, "valid.ygplugin"))) { other.install(in); }
        rejects(() -> other.enable("test.fixture")); // SDK global plugin state cannot be shared across accounts.
        manager.close();
        manager.close();
        rejects(() -> manager.enable("test.fixture"));
        other.enable("test.fixture");
        check(other.settings("test.fixture").get("count").equals(4L));
        other.close();
        try (YougramPluginManager restored = new YougramPluginManager(privateRoot, 0, Collections.singletonList(abi), platform)) {
            check(restored.list().get(0).restoreEnabled && !restored.list().get(0).enabled);
            check(restored.restoreEnabled().get(0).enabled);
            check(call(restored, "storage_get", PluginJson.of("key", "disabled")).equals("yes"));
        }
        check(logs.get() >= 5);
        try (YougramPluginManager throwing = new YougramPluginManager(privateRoot, 2, Collections.singletonList(abi), platform)) {
            try (FileInputStream in = new FileInputStream(new File(fixtures, "throw.ygplugin"))) { throwing.install(in); }
            rejects(() -> throwing.enable("test.fixture"));
            check(!throwing.list().get(0).enabled && throwing.commands().isEmpty());
            check(throwing.list().get(0).errorCode.equals("PLUGIN_EXCEPTION"));
        }
        byte[] invalidRuntime = NativeBridge.event(Long.MAX_VALUE, bytes("x"), bytes("x"), bytes("{}"));
        check(PluginJson.object(invalidRuntime).get("code").equals("HOST_CLOSED"));
        long raw = NativeBridge.create(123456789);
        check(PluginJson.object(NativeBridge.load(raw, new byte[]{0}, bytes("/tmp/x"), bytes("/tmp"))).get("code").equals("INVALID_UTF8"));
        NativeBridge.destroy(raw);
    }

    public static void main(String[] args) throws Exception {
        File fixtures = new File(args[1]);
        if (args[0].equals("core")) core(fixtures, args[2]); else jni(fixtures, args[2]);
        System.out.println(args[0] + ": " + assertions + " assertions passed");
    }
}
