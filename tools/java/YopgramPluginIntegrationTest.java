/* SPDX-License-Identifier: GPL-2.0-or-later */
package org.telegram.messenger.plugins;

import java.io.Closeable;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** Behavioral checks for integration-owned lifecycle and filesystem code; no Android stand-ins. */
public final class YopgramPluginIntegrationTest {
    private static final List<String> events = new ArrayList<>();
    private static int live;

    private static final class Manager implements Closeable {
        final int account;
        boolean failClose;
        Manager(int account) {
            check(live++ == 0, "Two account managers overlapped");
            this.account = account;
            events.add("open:" + account);
        }
        @Override public void close() throws IOException {
            if (failClose) { throw new IOException("Still running native code"); }
            check(--live == 0, "Manager closed twice");
            events.add("close:" + account);
        }
    }

    private static final PluginAccountSession.Factory<Manager> FACTORY = new PluginAccountSession.Factory<Manager>() {
        @Override public Manager create(int account) {
            check(!Thread.currentThread().getName().equals("main"), "Lifecycle ran on UI thread");
            return new Manager(account);
        }
        @Override public void restore(Manager manager) {
            events.add("restore:" + manager.account);
        }
    };

    private static void accountHandoff() throws Exception {
        PluginAccountSession<Manager> session = new PluginAccountSession<>();
        Manager first = session.bind(0, 100, FACTORY);
        check(session.bind(0, 100, FACTORY) == first, "Unchanged selection recreated a manager");
        session.bind(1, 200, FACTORY);
        check(events.equals(Arrays.asList("open:0", "restore:0", "close:0", "open:1", "restore:1")),
                "Old account was not closed before new restore: " + events);
        expectFailure(() -> session.require(0, 100));
        expectFailure(() -> session.require(1, 999));
        Manager second = session.require(1, 200);
        second.failClose = true;
        expectFailure(() -> session.bind(2, 300, FACTORY));
        check(live == 1, "Failed close lost ownership of a live manager");
        expectFailure(() -> session.require(1, 200));
        second.failClose = false;
        session.bind(2, 300, FACTORY);
        Manager oldIdentity = session.require(2, 300);
        session.bind(2, 301, FACTORY);
        check(oldIdentity != session.require(2, 301), "Reused account slot retained the old identity");
        session.bind(-1, 0, FACTORY);
        check(live == 0, "Logout left a native manager live");
        session.close();

        Manager[] failed = {null};
        PluginAccountSession.Factory<Manager> brokenRestore = new PluginAccountSession.Factory<Manager>() {
            @Override public Manager create(int account) { return failed[0] = new Manager(account); }
            @Override public void restore(Manager manager) throws IOException {
                manager.failClose = true;
                throw new IOException("Restore failed");
            }
        };
        expectFailure(() -> session.bind(0, 100, brokenRestore));
        expectFailure(() -> session.bind(1, 200, FACTORY));
        expectFailure(() -> session.bind(-1, 0, FACTORY));
        check(live == 1, "Restore cleanup failure allowed another manager");
        failed[0].failClose = false;
        session.bind(-1, 0, FACTORY);
        check(live == 0, "Logout did not retry a previously failed close");
        session.bind(1, 200, FACTORY);
        session.close();
        check(live == 0, "Lifecycle test leaked a manager");
    }

    private static void uninstall(Path output) throws Exception {
        Path root = Files.createDirectories(output.resolve("yougram"));
        Path account = Files.createDirectories(root.resolve("account-0"));
        for (String area : new String[]{"registry", "stores", "data", "packages"}) {
            Files.createDirectories(account.resolve(area));
        }
        Path registry = account.resolve("registry/demo.json");
        Files.writeString(registry, "installed");
        Path store = Files.createDirectories(account.resolve("stores/demo"));
        Files.writeString(store.resolve("host-store.json"), "settings");
        Path data = Files.createDirectories(account.resolve("data/demo"));
        Path outside = Files.createDirectories(output.resolve("outside"));
        Path sentinel = outside.resolve("keep.txt");
        Files.writeString(sentinel, "keep");
        Files.createSymbolicLink(data.resolve("linked"), outside);
        Files.createSymbolicLink(data.resolve("dangling"), output.resolve("does-not-exist"));
        Path library = Files.createDirectories(account.resolve("packages/demo/sha/lib/arm64-v8a")).resolve("plugin.so");
        Files.writeString(library, "native");
        check(library.toFile().setReadOnly(), "Could not make fixture library read-only");
        Path other = account.resolve("registry/other.json");
        Files.writeString(other, "other plugin");
        Path otherAccount = Files.createDirectories(root.resolve("account-1/registry")).resolve("demo.json");
        Files.writeString(otherAccount, "another account");

        try (RandomAccessFile lockFile = new RandomAccessFile(account.resolve(".host.lock").toFile(), "rw");
             FileLock lock = lockFile.getChannel().lock()) {
            check(lock.isValid(), "Fixture lock unavailable");
            expectFailure(() -> PluginPrivateFiles.uninstallYougram(root.toFile(), 0, "demo"));
            check(Files.exists(registry) && Files.exists(library), "Busy uninstall modified files");
        }
        expectFailure(() -> PluginPrivateFiles.uninstallYougram(root.toFile(), 0, "../outside"));
        PluginPrivateFiles.uninstallYougram(root.toFile(), 0, "demo");
        for (String path : new String[]{"registry/demo.json", "stores/demo", "data/demo", "packages/demo"}) {
            check(!Files.exists(account.resolve(path)), "Uninstall left " + path);
        }
        check(Files.readString(sentinel).equals("keep"), "Uninstall followed a symlink");
        check(Files.exists(other) && Files.exists(otherAccount), "Uninstall touched another plugin/account");
        PluginPrivateFiles.uninstallYougram(root.toFile(), 0, "demo"); // Idempotent cleanup.

        Files.delete(account.resolve("registry/other.json"));
        Files.delete(account.resolve("registry"));
        Files.createSymbolicLink(account.resolve("registry"), outside);
        expectFailure(() -> PluginPrivateFiles.uninstallYougram(root.toFile(), 0, "demo"));
        check(Files.exists(sentinel), "Linked registry escaped the private root");
    }

    private interface Throwing { void run() throws Exception; }
    private static void expectFailure(Throwing operation) throws Exception {
        try { operation.run(); }
        catch (IOException | IllegalStateException expected) { return; }
        throw new AssertionError("Expected an operation failure");
    }
    private static void check(boolean condition, String message) {
        if (!condition) { throw new AssertionError(message); }
    }

    public static void main(String[] args) throws Exception {
        var executor = Executors.newSingleThreadExecutor(task -> new Thread(task, "PluginControllerTest"));
        try {
            executor.submit(() -> {
                try { accountHandoff(); }
                catch (Exception error) { throw new RuntimeException(error); }
            }).get(10, TimeUnit.SECONDS);
        } finally {
            executor.shutdownNow();
        }
        uninstall(Path.of(args[0]));
        System.out.println("Plugin account handoff, close/restore failure and private uninstall checks passed");
    }
}
