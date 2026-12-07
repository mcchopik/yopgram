// SPDX-License-Identifier: GPL-2.0-or-later
package org.telegram.messenger.plugins.yougram;

import java.io.File;
import java.io.FileOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.zip.CRC32;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;
import java.util.zip.ZipException;

/** Strict ZIP importer. Installation never dlopen()s code. All limits apply before publishing. */
final class PluginInstaller {
    static final long MAX_ARCHIVE = 32L * 1024 * 1024;
    static final long MAX_TOTAL = 64L * 1024 * 1024;
    static final int MAX_FILE = 16 * 1024 * 1024;
    static final int MAX_ENTRIES = 256;
    static final int MAX_RATIO = 200;
    final File root;
    final List<String> abis;

    static final class Package {
        final PluginManifest manifest;
        final File directory, library;
        final String sha256, abi;
        final Map<String, Object> hashes;

        Package(PluginManifest manifest, File directory, File library, String sha256, String abi, Map<String, Object> hashes) {
            this.manifest = manifest;
            this.directory = directory;
            this.library = library;
            this.sha256 = sha256;
            this.abi = abi;
            this.hashes = Collections.unmodifiableMap(hashes);
        }
    }

    PluginInstaller(File root, List<String> abis) throws IOException {
        this.root = root.getAbsoluteFile();
        this.abis = new ArrayList<>(abis);
        PluginFiles.directory(this.root);
        PluginFiles.directory(new File(root, "packages"));
    }

    /** Caller owns the InputStream. A read error, invalid archive or limit violation leaves no installed pointer. */
    Package install(InputStream input) throws IOException {
        File stage = new File(root, ".stage-" + UUID.randomUUID());
        PluginFiles.directory(stage);
        try {
            File archive = new File(stage, "archive.zip");
            MessageDigest digest = PluginFiles.digest();
            long total = 0;
            try (FileOutputStream out = new FileOutputStream(archive)) {
                byte[] buffer = new byte[16384];
                int n;
                while ((n = input.read(buffer)) != -1) {
                    if (n == 0) throw bad("InputStream made no progress");
                    total += n;
                    if (total > MAX_ARCHIVE) throw bad("Archive exceeds 32 MiB");
                    digest.update(buffer, 0, n);
                    out.write(buffer, 0, n);
                }
            }
            String sha = PluginFiles.hex(digest.digest());
            File payload = new File(stage, "payload");
            PluginFiles.directory(payload);
            Map<String, Object> hashes = extract(archive, payload);
            if (!archive.delete()) throw new IOException("Could not remove staging archive");
            PluginManifest manifest = PluginManifest.parse(PluginFiles.read(new File(payload, "manifest.json"), 128 * 1024));
            checkIcon(payload, manifest);
            String abi = selectAbi(payload, manifest);
            File parent = PluginFiles.inside(new File(root, "packages"), manifest.id);
            PluginFiles.directory(parent);
            File destination = PluginFiles.inside(parent, sha);
            PluginFiles.atomic(new File(stage, "receipt.json"), PluginJson.bytes(PluginJson.of("sha256", sha, "hashes", hashes)));
            if (destination.exists()) return read(destination, sha); // Verify before deduplicating.
            for (String name : hashes.keySet()) {
                if (!PluginFiles.inside(payload, name).setReadOnly()) throw new IOException("Could not protect installed file");
            }
            if (!stage.renameTo(destination)) throw new IOException("Could not publish package");
            return new Package(manifest, destination, new File(destination, "payload/lib/" + abi + "/" + manifest.entry), sha, abi, hashes);
        } catch (EOFException | ZipException e) {
            throw new PluginException("INVALID_PACKAGE", "Truncated or corrupt ZIP/ELF data", e);
        } finally {
            if (stage.exists()) PluginFiles.deleteTree(stage);
        }
    }

    Package read(File directory, String sha) throws IOException {
        if (!sha.matches("[a-f0-9]{64}")) throw bad("Invalid package digest");
        Map<String, Object> receipt = PluginJson.object(PluginFiles.read(PluginFiles.inside(directory, "receipt.json"), 128 * 1024));
        if (!sha.equals(receipt.get("sha256"))) throw bad("Package receipt mismatch");
        Map<String, Object> hashes = PluginJson.map(receipt.get("hashes"));
        if (hashes.isEmpty() || hashes.size() > MAX_ENTRIES) throw bad("Invalid package inventory");
        File payload = PluginFiles.inside(directory, "payload");
        Set<String> actual = new HashSet<>();
        inventory(payload, payload, actual, 0, new int[1]);
        if (!actual.equals(hashes.keySet())) throw bad("Package files changed");
        long total = 0;
        for (Map.Entry<String, Object> entry : hashes.entrySet()) {
            safePath(entry.getKey(), false);
            File file = PluginFiles.inside(payload, entry.getKey());
            total += file.length();
            if (total > MAX_TOTAL || !PluginFiles.hash(file, MAX_FILE).equals(entry.getValue())) throw bad("Package SHA-256 mismatch");
        }
        PluginManifest manifest = PluginManifest.parse(PluginFiles.read(new File(payload, "manifest.json"), 128 * 1024));
        checkIcon(payload, manifest);
        String abi = selectAbi(payload, manifest);
        return new Package(manifest, directory, new File(payload, "lib/" + abi + "/" + manifest.entry), sha, abi, new LinkedHashMap<>(hashes));
    }

    private static void inventory(File root, File dir, Set<String> files, int depth, int[] entries) throws IOException {
        if (depth > 12) throw bad("Package directory depth exceeded");
        File[] children = dir.listFiles();
        if (children == null) throw bad("Missing package payload");
        if (children.length > MAX_ENTRIES) throw bad("Package entry limit exceeded");
        for (File child : children) {
            if (++entries[0] > MAX_ENTRIES * 12) throw bad("Package directory entry limit exceeded");
            String relative = child.getAbsolutePath().substring(root.getAbsolutePath().length() + 1);
            PluginFiles.inside(root, relative);
            if (child.isDirectory()) inventory(root, child, files, depth + 1, entries);
            else if (!child.isFile() || !files.add(relative) || files.size() > MAX_ENTRIES) throw bad("Invalid package inventory");
        }
    }

    private static void checkIcon(File payload, PluginManifest manifest) throws IOException {
        if (manifest.icon.isEmpty()) return;
        File icon = PluginFiles.inside(payload, manifest.icon);
        String name = manifest.icon.toLowerCase(Locale.ROOT);
        int limit = name.endsWith(".svg") || name.endsWith(".xml") ? 64 * 1024 : 512 * 1024;
        if (!icon.isFile() || icon.length() == 0 || icon.length() > limit) throw bad("Icon is missing or oversized");
    }

    private String selectAbi(File payload, PluginManifest manifest) throws IOException {
        for (String abi : abis) {
            if (!Arrays.asList("arm64-v8a", "armeabi-v7a", "x86", "x86_64").contains(abi)) continue;
            File file = PluginFiles.inside(payload, "lib/" + abi + "/" + manifest.entry);
            if (file.isFile()) {
                try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
                    if (in.length() < 64) throw bad("Truncated ELF header");
                    byte[] h = new byte[64];
                    in.readFully(h);
                    int elfClass = abi.equals("arm64-v8a") || abi.equals("x86_64") ? 2 : 1;
                    int machine = abi.equals("arm64-v8a") ? 183 : abi.equals("armeabi-v7a") ? 40 : abi.equals("x86_64") ? 62 : 3;
                    if (h[0] != 127 || h[1] != 'E' || h[2] != 'L' || h[3] != 'F' || h[4] != elfClass
                            || h[5] != 1 || h[6] != 1 || u16(h, 16) != 3 || u16(h, 18) != machine || u32(h, 20) != 1) {
                        throw bad("Library ELF header does not match " + abi);
                    }
                }
                return abi;
            }
        }
        throw new PluginException("UNSUPPORTED_ABI", "No plugin library for the running process ABI");
    }

    static void safePath(String name, boolean directory) throws PluginException {
        if (name == null || name.length() == 0 || name.length() > 240 || name.indexOf('\\') >= 0 || name.indexOf(':') >= 0
                || name.startsWith("/") || name.indexOf('\0') >= 0) throw bad("Unsafe archive path");
        String path = directory && name.endsWith("/") ? name.substring(0, name.length() - 1) : name;
        String[] parts = path.split("/", -1);
        if (parts.length > 12) throw bad("Archive path depth exceeds 12");
        for (String part : parts) {
            if (part.isEmpty() || part.equals(".") || part.equals("..") || !part.equals(part.trim())) throw bad("Unsafe archive path component");
            for (int i = 0; i < part.length(); i++) if (Character.isISOControl(part.charAt(i))) throw bad("Control character in archive path");
        }
    }

    private static final class Entry {
        String name;
        byte[] rawName;
        int flags, method;
        long crc, compressed, size, offset, data;
        boolean directory;
    }

    private static Map<String, Object> extract(File archive, File payload) throws IOException {
        try (RandomAccessFile in = new RandomAccessFile(archive, "r")) {
            List<Entry> entries = directory(in);
            Map<String, Object> hashes = new LinkedHashMap<>();
            byte[] buffer = new byte[16384];
            long total = 0;
            for (Entry e : entries) {
                File target = PluginFiles.inside(payload, e.name);
                if (e.directory) PluginFiles.directory(target);
                else {
                    PluginFiles.directory(target.getParentFile());
                    if (!target.createNewFile()) throw bad("Conflicting archive paths");
                }
                CRC32 crc = new CRC32();
                MessageDigest digest = PluginFiles.digest();
                in.seek(e.data);
                Inflater inflater = e.method == 8 ? new Inflater(true) : null;
                Slice slice = new Slice(in, e.compressed);
                InputStream stream = inflater == null ? slice : new InflaterInputStream(slice, inflater, 16384);
                long written = 0;
                try (FileOutputStream out = e.directory ? null : new FileOutputStream(target)) {
                    int n;
                    while ((n = stream.read(buffer)) != -1) {
                        written += n;
                        total += n;
                        if (n == 0 || written > e.size || written > MAX_FILE || total > MAX_TOTAL) throw bad("Extraction size limit exceeded");
                        crc.update(buffer, 0, n);
                        digest.update(buffer, 0, n);
                        if (out != null) out.write(buffer, 0, n);
                    }
                    if (written != e.size || crc.getValue() != e.crc || slice.remaining != 0
                            || (inflater != null && (!inflater.finished() || inflater.getBytesRead() != e.compressed))) throw bad("Invalid ZIP data or CRC");
                    if (out != null) out.getFD().sync();
                } finally {
                    if (inflater != null) inflater.end();
                }
                if (!e.directory) hashes.put(e.name, PluginFiles.hex(digest.digest()));
            }
            if (!hashes.containsKey("manifest.json")) throw bad("Root manifest.json is required");
            return hashes;
        }
    }

    /** Inspect both central and local records: ZipInputStream alone cannot reject Unix symlinks. */
    private static List<Entry> directory(RandomAccessFile in) throws IOException {
        long length = in.length();
        if (length < 22) throw bad("Truncated ZIP");
        long end = -1;
        byte[] footer = new byte[(int) Math.min(length, 65557)];
        in.seek(length - footer.length);
        in.readFully(footer);
        for (int i = footer.length - 22; i >= 0; i--) {
            if (u32(footer, i) == 0x06054b50L && i + 22 + u16(footer, i + 20) == footer.length) {
                end = length - footer.length + i;
                break;
            }
        }
        if (end < 0) throw bad("ZIP end record missing");
        in.seek(end);
        byte[] eocd = new byte[22];
        in.readFully(eocd);
        int count = u16(eocd, 10);
        long centralSize = u32(eocd, 12), central = u32(eocd, 16);
        if (u16(eocd, 4) != 0 || u16(eocd, 6) != 0 || u16(eocd, 8) != count || count == 0 || count > MAX_ENTRIES
                || centralSize == 0xffffffffL || central == 0xffffffffL || central + centralSize != end) throw bad("Unsupported ZIP layout (ZIP64/multidisk)");
        in.seek(central);
        List<Entry> entries = new ArrayList<>();
        Set<String> names = new HashSet<>();
        Map<String, String> pathSpellings = new LinkedHashMap<>();
        long expanded = 0;
        for (int i = 0; i < count; i++) {
            byte[] h = new byte[46];
            in.readFully(h);
            if (u32(h, 0) != 0x02014b50L) throw bad("Invalid ZIP central record");
            Entry e = new Entry();
            e.flags = u16(h, 8);
            e.method = u16(h, 10);
            e.crc = u32(h, 16);
            e.compressed = u32(h, 20);
            e.size = u32(h, 24);
            e.offset = u32(h, 42);
            int nameSize = u16(h, 28), extraSize = u16(h, 30), commentSize = u16(h, 32);
            int mode = (int) (u32(h, 38) >>> 16) & 0170000;
            if (nameSize < 1 || nameSize > 960 || (e.flags & ~0x080e) != 0 || (e.method != 0 && e.method != 8)
                    || u16(h, 34) != 0 || (mode != 0 && mode != 0100000 && mode != 0040000)
                    || e.size > MAX_FILE || e.compressed > MAX_ARCHIVE || e.offset >= central
                    || e.size > Math.max(1, e.compressed) * MAX_RATIO) throw bad("Unsupported or oversized ZIP entry");
            e.rawName = new byte[nameSize];
            in.readFully(e.rawName);
            if ((e.flags & 0x800) == 0) for (byte b : e.rawName) if (b < 0) throw bad("Non-UTF-8 ZIP name");
            e.name = PluginJson.utf8(e.rawName);
            e.directory = e.name.endsWith("/");
            safePath(e.name, e.directory);
            if ((mode == 0040000 && !e.directory) || (mode == 0100000 && e.directory)
                    || (e.directory && (e.size != 0 || e.crc != 0 || e.compressed > 2))) throw bad("Invalid ZIP file type");
            String key = e.directory ? e.name.substring(0, e.name.length() - 1) : e.name;
            if (!names.add(key.toLowerCase(Locale.ROOT))) throw bad("Duplicate archive path");
            // Also reject case aliases of implicit parent directories, e.g. Lib/a and lib/b.
            String prefix = "";
            for (String part : key.split("/")) {
                prefix = prefix.isEmpty() ? part : prefix + "/" + part;
                String folded = prefix.toLowerCase(Locale.ROOT);
                String spelling = pathSpellings.put(folded, prefix);
                if (spelling != null && !spelling.equals(prefix)) throw bad("Case aliases in archive paths");
            }
            extra(in, extraSize);
            in.seek(in.getFilePointer() + commentSize);
            if (in.getFilePointer() > end) throw bad("Truncated ZIP directory");
            expanded += e.size;
            if (expanded > MAX_TOTAL) throw bad("Archive exceeds 64 MiB expanded");
            entries.add(e);
        }
        if (in.getFilePointer() != end) throw bad("ZIP directory size mismatch");
        entries.sort(Comparator.comparingLong(e -> e.offset));
        long next = 0;
        for (Entry e : entries) {
            if (e.offset != next) throw bad("Overlapping ZIP records or archive preamble");
            in.seek(e.offset);
            byte[] h = new byte[30];
            in.readFully(h);
            if (u32(h, 0) != 0x04034b50L || u16(h, 6) != e.flags || u16(h, 8) != e.method || u16(h, 26) != e.rawName.length) throw bad("ZIP local header mismatch");
            if ((e.flags & 8) == 0 && (u32(h, 14) != e.crc || u32(h, 18) != e.compressed || u32(h, 22) != e.size)) throw bad("ZIP size mismatch");
            if ((e.flags & 8) != 0 && ((u32(h, 14) != 0 && u32(h, 14) != e.crc)
                    || (u32(h, 18) != 0 && u32(h, 18) != e.compressed) || (u32(h, 22) != 0 && u32(h, 22) != e.size))) throw bad("ZIP descriptor header mismatch");
            byte[] name = new byte[e.rawName.length];
            in.readFully(name);
            if (!Arrays.equals(name, e.rawName)) throw bad("ZIP local filename mismatch");
            extra(in, u16(h, 28));
            e.data = in.getFilePointer();
            next = e.data + e.compressed;
            if (next > central) throw bad("ZIP data overlaps directory");
            if ((e.flags & 8) != 0) {
                in.seek(next);
                byte[] descriptor = new byte[12];
                in.readFully(descriptor);
                if (u32(descriptor, 0) == 0x08074b50L) {
                    in.seek(next + 4);
                    in.readFully(descriptor);
                    next += 4;
                }
                if (u32(descriptor, 0) != e.crc || u32(descriptor, 4) != e.compressed || u32(descriptor, 8) != e.size) throw bad("ZIP data descriptor mismatch");
                next += 12;
            }
        }
        if (next != central) throw bad("ZIP record boundary mismatch");
        return entries;
    }

    private static void extra(RandomAccessFile in, int size) throws IOException {
        byte[] extra = new byte[size];
        in.readFully(extra);
        int pos = 0;
        while (pos < size) {
            if (size - pos < 4 || u16(extra, pos) == 1) throw bad("Malformed extra field or ZIP64");
            pos += 4 + u16(extra, pos + 2);
            if (pos > size) throw bad("Malformed ZIP extra field");
        }
    }

    private static final class Slice extends InputStream {
        final RandomAccessFile file;
        long remaining;
        Slice(RandomAccessFile file, long size) { this.file = file; remaining = size; }
        @Override public int read() throws IOException {
            byte[] one = new byte[1];
            return read(one, 0, 1) == -1 ? -1 : one[0] & 255;
        }
        @Override public int read(byte[] bytes, int offset, int length) throws IOException {
            if (length == 0) return 0;
            if (remaining == 0) return -1;
            int n = file.read(bytes, offset, (int) Math.min(length, remaining));
            if (n < 0) throw bad("Truncated ZIP data");
            remaining -= n;
            return n;
        }
    }

    private static int u16(byte[] h, int i) { return (h[i] & 255) | ((h[i + 1] & 255) << 8); }
    private static long u32(byte[] h, int i) { return (u16(h, i) | ((long) u16(h, i + 2) << 16)); }
    private static PluginException bad(String message) { return new PluginException("INVALID_PACKAGE", message); }
}
