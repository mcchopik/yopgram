package org.telegram.messenger;

import java.io.File;
import java.io.EOFException;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Bounded HTTPS transport. Package and APK signer validation belongs to YopgramUpdater. */
public final class YopgramApkDownloader {
    public static final long MAX_APK_SIZE = 256L * 1024 * 1024;
    private static final long PARALLEL_THRESHOLD = 4L * 1024 * 1024;
    private static final int RANGE_WORKERS = 8;
    private static final long CHUNK_SIZE = 4L * 1024 * 1024;
    private static final Pattern CONTENT_RANGE = Pattern.compile("bytes ([0-9]+)-([0-9]+)/([0-9]+)");

    interface ConnectionFactory {
        HttpURLConnection open(URL url) throws IOException;
    }

    private final ConnectionFactory connections;

    public YopgramApkDownloader() {
        this(url -> (HttpURLConnection) url.openConnection());
    }

    // A transport seam for deterministic tests; URL and redirect policy still runs for every connection.
    YopgramApkDownloader(ConnectionFactory connections) {
        this.connections = connections;
    }

    /** Deletes incomplete output, including on cancellation. Reports 0..99 until the caller validates the APK. */
    public void download(String address, long size, String sha256, File file, IntConsumer progress) throws Exception {
        boolean complete = false;
        Operation operation = new Operation(size, progress);
        try {
            if (size <= 0 || size > MAX_APK_SIZE || sha256 == null || !sha256.matches("[a-f0-9]{64}")) {
                throw new IOException("Invalid update metadata");
            }
            operation.check();
            try (RandomAccessFile output = new RandomAccessFile(file, "rw")) {
                output.setLength(0);
            }
            boolean parallel = false;
            String etag = null;
            if (size >= PARALLEL_THRESHOLD) {
                HttpURLConnection probe = open(address, "bytes=0-0", null, operation);
                try {
                    int status = probe.getResponseCode();
                    if (status == HttpURLConnection.HTTP_PARTIAL) {
                        requireRange(probe, 0, 0, size);
                        try (InputStream input = probe.getInputStream()) {
                            if (input.read() == -1 || input.read() != -1) throw new IOException("Invalid range probe");
                        }
                        String validator = probe.getHeaderField("ETag");
                        if (validator != null && validator.startsWith("\"") && validator.endsWith("\"")) etag = validator;
                        // Reuse the validated CDN URL instead of following the release redirect for each part.
                        address = probe.getURL().toExternalForm();
                        parallel = true;
                    } else if (status != HttpURLConnection.HTTP_OK) {
                        throw new IOException("Update server returned HTTP " + status);
                    }
                } finally {
                    operation.close(probe);
                }
            }
            if (parallel) {
                downloadRanges(address, size, etag, file, operation);
            } else {
                transfer(address, 0, size - 1, size, null, false, file, operation);
            }
            operation.check();
            if (file.length() != size) throw new IOException("Incorrect APK size");
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream input = new FileInputStream(file)) {
                byte[] buffer = new byte[65536];
                long read = 0;
                int count;
                while ((count = input.read(buffer)) != -1) {
                    operation.check();
                    read += count;
                    if (read > size || read > MAX_APK_SIZE) throw new IOException("APK byte cap exceeded");
                    digest.update(buffer, 0, count);
                }
                if (read != size) throw new IOException("Incorrect APK size");
            }
            StringBuilder hash = new StringBuilder(64);
            for (byte value : digest.digest()) {
                hash.append(Character.forDigit((value >>> 4) & 15, 16));
                hash.append(Character.forDigit(value & 15, 16));
            }
            if (!hash.toString().equals(sha256)) throw new IOException("APK hash mismatch");
            operation.check();
            complete = true;
        } finally {
            operation.cancel();
            if (!complete) file.delete();
        }
    }

    private void downloadRanges(String address, long size, String etag, File file, Operation operation) throws Exception {
        // Give faster workers more parts on large downloads, keeping at most eight requests active.
        int parts = Math.max(RANGE_WORKERS, (int) ((size + CHUNK_SIZE - 1) / CHUNK_SIZE));
        ExecutorService executor = Executors.newFixedThreadPool(RANGE_WORKERS, runnable -> new Thread(runnable, "yopgram-apk-range"));
        CompletionService<Void> completed = new ExecutorCompletionService<>(executor);
        ArrayList<Future<Void>> futures = new ArrayList<>();
        boolean interrupted = false;
        try {
            for (int part = 0; part < parts; part++) {
                final long start = size * part / parts;
                final long end = size * (part + 1) / parts - 1;
                futures.add(completed.submit(() -> {
                    transfer(address, start, end, size, etag, true, file, operation);
                    return null;
                }));
            }
            for (int remaining = parts; remaining > 0;) {
                operation.check();
                Future<Void> result = completed.poll(100, TimeUnit.MILLISECONDS);
                if (result != null) {
                    try {
                        result.get();
                    } catch (java.util.concurrent.ExecutionException error) {
                        Throwable cause = error.getCause();
                        if (cause instanceof Exception) throw (Exception) cause;
                        throw new IOException("APK worker failed", cause);
                    }
                    remaining--;
                }
            }
        } catch (InterruptedException error) {
            interrupted = true;
            throw new InterruptedIOException("Update cancelled");
        } finally {
            operation.cancel();
            for (Future<Void> future : futures) future.cancel(true);
            executor.shutdownNow();
            // No worker may still write when the caller hashes, returns, or deletes this file.
            interrupted |= Thread.interrupted();
            while (!executor.isTerminated()) {
                try {
                    executor.awaitTermination(100, TimeUnit.MILLISECONDS);
                } catch (InterruptedException error) {
                    interrupted = true;
                }
            }
            if (interrupted) Thread.currentThread().interrupt();
            operation.finishedRanges();
        }
    }

    private void transfer(String address, long start, long end, long size, String etag, boolean range,
                          File file, Operation operation) throws IOException {
        try (RandomAccessFile output = new RandomAccessFile(file, "rw")) {
            output.seek(start);
            byte[] buffer = new byte[65536];
            long next = start;
            for (int attempt = 0; ; attempt++) {
                HttpURLConnection connection = null;
                try {
                    connection = open(address, range ? "bytes=" + next + "-" + end : null, etag, operation);
                    if (range) {
                        requireRange(connection, next, end, size);
                        if (etag != null && !etag.equals(connection.getHeaderField("ETag"))) throw new IOException("APK changed during download");
                    } else {
                        if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) throw new IOException("Expected complete APK response");
                        requireIdentity(connection);
                        requireLength(connection, size);
                    }
                    try (InputStream input = connection.getInputStream()) {
                        while (next <= end) {
                            operation.check();
                            int count = input.read(buffer, 0, (int) Math.min(buffer.length, end - next + 1));
                            if (count == -1) throw new EOFException("Truncated APK response");
                            if (count == 0) continue;
                            output.write(buffer, 0, count);
                            next += count;
                            operation.received(count);
                        }
                        operation.check();
                        if (input.read() != -1) throw new IOException("Oversized APK response");
                    }
                    return;
                } catch (SocketTimeoutException | SocketException | EOFException error) {
                    operation.check();
                    if (!range || attempt >= 2 || next > end) throw error;
                } finally {
                    if (connection != null) operation.close(connection);
                }
            }
        }
    }

    private HttpURLConnection open(String address, String range, String etag, Operation operation) throws IOException {
        URL url = new URL(address);
        for (int redirect = 0; redirect < 6; redirect++) {
            operation.check();
            if (!"https".equalsIgnoreCase(url.getProtocol()) || url.getUserInfo() != null) throw new IOException("Update requires HTTPS");
            HttpURLConnection connection = connections.open(url);
            operation.add(connection);
            try {
                connection.setConnectTimeout(15000);
                connection.setReadTimeout(15000);
                connection.setUseCaches(false);
                connection.setInstanceFollowRedirects(false);
                connection.setRequestProperty("User-Agent", "yopgram-updater");
                connection.setRequestProperty("Accept-Encoding", "identity");
                if (range != null) connection.setRequestProperty("Range", range);
                if (etag != null) connection.setRequestProperty("If-Range", etag);
                int status = connection.getResponseCode();
                operation.check();
                if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                    String location = connection.getHeaderField("Location");
                    if (location == null) throw new IOException("Missing update redirect");
                    url = new URL(url, location);
                    operation.close(connection);
                } else {
                    return connection;
                }
            } catch (IOException | RuntimeException error) {
                operation.close(connection);
                throw error;
            }
        }
        throw new IOException("Too many update redirects");
    }

    private static void requireRange(HttpURLConnection connection, long start, long end, long size) throws IOException {
        if (connection.getResponseCode() != HttpURLConnection.HTTP_PARTIAL) throw new IOException("Expected APK byte range");
        requireIdentity(connection);
        String header = connection.getHeaderField("Content-Range");
        Matcher matcher = CONTENT_RANGE.matcher(header == null ? "" : header);
        try {
            if (!matcher.matches() || Long.parseLong(matcher.group(1)) != start || Long.parseLong(matcher.group(2)) != end
                    || Long.parseLong(matcher.group(3)) != size) throw new IOException("Incorrect APK byte range");
        } catch (NumberFormatException error) {
            throw new IOException("Invalid APK byte range", error);
        }
        requireLength(connection, end - start + 1);
    }

    private static void requireLength(HttpURLConnection connection, long expected) throws IOException {
        String length = connection.getHeaderField("Content-Length");
        if (length != null) {
            try {
                if (Long.parseLong(length) != expected) throw new IOException("Incorrect APK content length");
            } catch (NumberFormatException error) {
                throw new IOException("Invalid APK content length", error);
            }
        }
    }

    private static void requireIdentity(HttpURLConnection connection) throws IOException {
        String encoding = connection.getHeaderField("Content-Encoding");
        if (encoding != null && !"identity".equalsIgnoreCase(encoding)) throw new IOException("Encoded APK response");
    }

    private static final class Operation {
        private final Thread owner = Thread.currentThread();
        private final Set<HttpURLConnection> active = new HashSet<>();
        private final long size;
        private final IntConsumer progress;
        private volatile boolean cancelled;
        private long received;
        private int lastProgress = -1;

        Operation(long size, IntConsumer progress) {
            this.size = size;
            this.progress = progress;
        }

        void check() throws InterruptedIOException {
            if (cancelled || owner.isInterrupted() || Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Update cancelled");
        }

        synchronized void add(HttpURLConnection connection) throws IOException {
            if (cancelled || owner.isInterrupted()) {
                connection.disconnect();
                throw new InterruptedIOException("Update cancelled");
            }
            active.add(connection);
        }

        void close(HttpURLConnection connection) {
            synchronized (this) {
                active.remove(connection);
            }
            connection.disconnect();
        }

        synchronized void received(int count) throws IOException {
            check();
            received += count;
            if (received > size || received > MAX_APK_SIZE) throw new IOException("APK byte cap exceeded");
            int percent = (int) Math.min(99, 100 * received / size);
            if (percent != lastProgress) {
                lastProgress = percent;
                progress.accept(percent);
            }
        }

        void cancel() {
            ArrayList<HttpURLConnection> close;
            synchronized (this) {
                cancelled = true;
                close = new ArrayList<>(active);
                active.clear();
            }
            for (HttpURLConnection connection : close) connection.disconnect();
        }

        void finishedRanges() throws IOException {
            // Reset only after every worker has stopped; preserve owner interruption.
            cancelled = false;
            check();
        }
    }
}
