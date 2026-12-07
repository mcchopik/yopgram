// SPDX-License-Identifier: GPL-2.0-or-later
package org.telegram.messenger.plugins.yougram;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

final class PluginFiles {
    private PluginFiles() { }

    static void directory(File dir) throws IOException {
        if ((!dir.isDirectory() && !dir.mkdirs()) || !dir.getCanonicalFile().equals(dir.getAbsoluteFile())) {
            throw new PluginException("UNSAFE_PATH", "Directory is unavailable or contains a symlink");
        }
    }

    static File inside(File root, String path) throws IOException {
        File file = new File(root, path).getAbsoluteFile();
        if (!file.getCanonicalFile().equals(file) || !file.getPath().startsWith(root.getCanonicalPath() + File.separator)) {
            throw new PluginException("UNSAFE_PATH", "Path escapes the private plugin directory");
        }
        return file;
    }

    static byte[] read(File file, int limit) throws IOException {
        try (InputStream in = new FileInputStream(file)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[16384];
            int n;
            while ((n = in.read(buffer)) != -1) {
                if (out.size() > limit - n) throw new PluginException("SIZE_LIMIT", "File size limit exceeded");
                out.write(buffer, 0, n);
            }
            return out.toByteArray();
        }
    }

    /** Same-directory POSIX rename publishes either the old complete file or the new complete file. */
    static void atomic(File file, byte[] bytes) throws IOException {
        directory(file.getParentFile());
        File temp = File.createTempFile(".write-", ".tmp", file.getParentFile());
        try {
            try (FileOutputStream out = new FileOutputStream(temp)) {
                out.write(bytes);
                out.getFD().sync();
            }
            if (!temp.renameTo(file)) throw new PluginException("IO_ERROR", "Could not publish plugin state");
        } finally {
            if (temp.exists() && !temp.delete()) temp.deleteOnExit();
        }
    }

    static MessageDigest digest() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    static String hash(File file, long limit) throws IOException {
        MessageDigest digest = digest();
        long size = 0;
        try (InputStream in = new FileInputStream(file)) {
            byte[] buffer = new byte[16384];
            int n;
            while ((n = in.read(buffer)) != -1) {
                size += n;
                if (size > limit) throw new PluginException("SIZE_LIMIT", "File size limit exceeded");
                digest.update(buffer, 0, n);
            }
        }
        return hex(digest.digest());
    }

    static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) out.append("0123456789abcdef".charAt((b & 255) >> 4)).append("0123456789abcdef".charAt(b & 15));
        return out.toString();
    }

    static void deleteTree(File file) throws IOException {
        // Never follow a symlink, including one introduced by a native plugin.
        if (file.getCanonicalFile().equals(file.getAbsoluteFile()) && file.isDirectory()) {
            File[] children = file.listFiles();
            if (children == null) throw new IOException("Could not enumerate plugin directory");
            for (File child : children) deleteTree(child);
        }
        if (file.exists() && !file.delete()) throw new IOException("Could not remove plugin file");
    }
}
