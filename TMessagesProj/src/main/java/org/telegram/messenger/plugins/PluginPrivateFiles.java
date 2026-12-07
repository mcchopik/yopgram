/* SPDX-License-Identifier: GPL-2.0-or-later */
package org.telegram.messenger.plugins;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;

/** Integration-owned uninstall; the runtime currently exposes disable/close, but no uninstall. */
final class PluginPrivateFiles {
    private PluginPrivateFiles() { }

    static void uninstallYougram(File privateRoot, int account, String id) throws IOException {
        if (account < 0 || id == null || !id.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,119}")) {
            throw new IOException("Invalid plugin identity");
        }
        File root = new File(privateRoot.getCanonicalFile(), "account-" + account);
        requireOrdinaryPath(root);
        File lockPath = new File(root, ".host.lock");
        requireOrdinaryPath(lockPath);
        // The manager must already be closed. Retake its lock across all filesystem mutations.
        try (RandomAccessFile lockFile = new RandomAccessFile(lockPath, "rw");
             FileLock lock = lockFile.getChannel().tryLock()) {
            if (lock == null) {
                throw new IOException("The plugin account is in use");
            }
            File registry = new File(root, "registry");
            requireOrdinaryPath(registry);
            // Remove the pointer first: a partial cleanup can never restore the uninstalled plugin.
            delete(new File(registry, id + ".json"));
            int[] remaining = {10000};
            for (String area : new String[]{"stores", "data", "packages"}) {
                File parent = new File(root, area);
                requireOrdinaryPath(parent);
                deleteTree(new File(parent, id), remaining, 0);
            }
        } catch (OverlappingFileLockException busy) {
            throw new IOException("The plugin account is in use", busy);
        }
    }

    private static void requireOrdinaryPath(File file) throws IOException {
        if (!file.getAbsoluteFile().equals(file.getCanonicalFile())) {
            throw new IOException("Refusing a linked plugin directory");
        }
    }

    private static void deleteTree(File file, int[] remaining, int depth) throws IOException {
        if (--remaining[0] < 0 || depth > 64) {
            throw new IOException("Plugin cleanup limit exceeded; some private files remain");
        }
        // Delete links themselves, including dangling links; never traverse their targets.
        if (file.getAbsoluteFile().equals(file.getCanonicalFile()) && file.isDirectory()) {
            File[] children = file.listFiles();
            if (children == null) {
                throw new IOException("Cannot list plugin files");
            }
            for (File child : children) {
                deleteTree(child, remaining, depth + 1);
            }
        }
        delete(file);
    }

    private static void delete(File file) throws IOException {
        if (!file.delete() && file.exists()) {
            throw new IOException("Cannot remove plugin file: " + file.getName());
        }
    }
}
