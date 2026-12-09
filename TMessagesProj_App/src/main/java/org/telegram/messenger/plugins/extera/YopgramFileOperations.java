/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 Yopgram contributors. See NOTICE.md.
 */
package org.telegram.messenger.plugins.extera;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Enumeration;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Small, Android-independent file operations used by the Python plugin runtime.
 *
 * The methods deliberately accept {@link File} rather than Android types so they
 * can also be exercised by a plain JVM test.  Both operations use bounded
 * buffers; callers do not need to materialize a wheel or archive entry in
 * Python memory.
 */
public final class YopgramFileOperations {
    private static final int BUFFER_SIZE = 32 * 1024;

    private YopgramFileOperations() {
    }

    /** Returns the lowercase SHA-256 digest of a regular file. */
    public static String sha256(File file) throws IOException {
        requireRegularFile(file, "Input file");

        final MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError("SHA-256 is required by the Java runtime", e);
        }

        byte[] buffer = new byte[BUFFER_SIZE];
        try (InputStream input = new BufferedInputStream(new FileInputStream(file), BUFFER_SIZE)) {
            int count;
            while ((count = input.read(buffer)) != -1) {
                digest.update(buffer, 0, count);
            }
        }
        return toHex(digest.digest());
    }

    /**
     * Extracts an unencrypted ZIP archive below {@code destination}.
     *
     * Each entry is canonicalized before it is created, preventing absolute
     * names and parent traversal from escaping the destination.  The caller
     * intentionally handles encrypted archives with Python's password-aware
     * ZipFile implementation because java.util.zip has no password API.
     */
    public static void extractUnencryptedZip(File archive, File destination) throws IOException {
        requireRegularFile(archive, "ZIP archive");
        if (destination == null) {
            throw new IllegalArgumentException("Destination must not be null");
        }
        if (destination.exists() && !destination.isDirectory()) {
            throw new IOException("Destination is not a directory: " + destination);
        }
        if (!destination.exists() && !destination.mkdirs() && !destination.isDirectory()) {
            throw new IOException("Could not create destination: " + destination);
        }

        final File canonicalDestination = destination.getCanonicalFile();
        final String destinationPrefix = canonicalDestination.getPath() + File.separator;
        byte[] buffer = new byte[BUFFER_SIZE];

        try (ZipFile zip = new ZipFile(archive)) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                File output = checkedEntry(canonicalDestination, destinationPrefix, entry.getName());

                if (entry.isDirectory()) {
                    makeDirectory(output);
                    continue;
                }

                File parent = output.getParentFile();
                if (parent != null) {
                    makeDirectory(parent);
                }
                try (InputStream input = new BufferedInputStream(zip.getInputStream(entry), BUFFER_SIZE);
                     OutputStream outputStream = new BufferedOutputStream(new FileOutputStream(output), BUFFER_SIZE)) {
                    int count;
                    while ((count = input.read(buffer)) != -1) {
                        outputStream.write(buffer, 0, count);
                    }
                }
            }
        }
    }

    private static File checkedEntry(File destination, String destinationPrefix, String name) throws IOException {
        if (name == null || name.isEmpty()) {
            throw new IOException("ZIP entry has no name");
        }
        File output = new File(destination, name).getCanonicalFile();
        String path = output.getPath();
        if (!path.equals(destination.getPath()) && !path.startsWith(destinationPrefix)) {
            throw new IOException("ZIP entry escapes destination: " + name);
        }
        return output;
    }

    private static void makeDirectory(File directory) throws IOException {
        if (directory.exists()) {
            if (!directory.isDirectory()) {
                throw new IOException("ZIP path is not a directory: " + directory);
            }
            return;
        }
        if (!directory.mkdirs() && !directory.isDirectory()) {
            throw new IOException("Could not create directory: " + directory);
        }
    }

    private static void requireRegularFile(File file, String description) throws IOException {
        if (file == null || !file.isFile()) {
            throw new IOException(description + " is not a regular file: " + file);
        }
    }

    private static String toHex(byte[] bytes) {
        char[] digits = "0123456789abcdef".toCharArray();
        char[] result = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int value = bytes[i] & 0xff;
            result[i * 2] = digits[value >>> 4];
            result[i * 2 + 1] = digits[value & 0x0f];
        }
        return new String(result);
    }
}
