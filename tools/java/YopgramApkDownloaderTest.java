package org.telegram.messenger;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

public final class YopgramApkDownloaderTest {
    private static final byte[] DATA = new byte[4 * 1024 * 1024 + 7];
    private static String sha;

    private enum Mode {
        RANGES, RESUME, IGNORE, NO_LENGTH, SHORT, LONG, WRONG_RANGE, WRONG_TOTAL, WRONG_LENGTH,
        HUGE_RANGE, GZIP, ETAG, HTTP_REDIRECT, RELATIVE_REDIRECT, LOOP, CORRUPT, BLOCK, FAIL_WORKER
    }

    private static final class Server implements YopgramApkDownloader.ConnectionFactory {
        final Mode mode;
        final byte[] data;
        final List<Connection> requests = Collections.synchronizedList(new ArrayList<>());
        final CountDownLatch workers = new CountDownLatch(8);

        Server(Mode mode) { this(mode, DATA); }
        Server(Mode mode, byte[] data) { this.mode = mode; this.data = data; }

        @Override
        public HttpURLConnection open(URL url) {
            Connection result = new Connection(url, this);
            requests.add(result);
            return result;
        }
    }

    private static final class Connection extends HttpURLConnection {
        final Server server;
        volatile boolean disconnected;

        Connection(URL url, Server server) {
            super(url);
            this.server = server;
        }

        long start() { return Long.parseLong(getRequestProperty("Range").substring(6).split("-")[0]); }
        long end() { return Long.parseLong(getRequestProperty("Range").substring(6).split("-")[1]); }
        boolean ranged() { return getRequestProperty("Range") != null && server.mode != Mode.IGNORE; }
        boolean probe() { return "bytes=0-0".equals(getRequestProperty("Range")); }

        @Override
        public int getResponseCode() throws IOException {
            check("identity".equals(getRequestProperty("Accept-Encoding")), "identity request");
            check(!getInstanceFollowRedirects(), "manual redirects");
            check(getConnectTimeout() == 15000 && getReadTimeout() == 15000, "bounded timeout");
            if (server.mode == Mode.HTTP_REDIRECT || server.mode == Mode.LOOP
                    || server.mode == Mode.RELATIVE_REDIRECT && url.getPath().equals("/apk")) return 302;
            if (server.mode == Mode.FAIL_WORKER && !probe() && start() == 0) throw new IOException("Simulated failure");
            return ranged() ? 206 : 200;
        }

        @Override
        public String getHeaderField(String key) {
            switch (key) {
                case "Location":
                    return server.mode == Mode.HTTP_REDIRECT ? "http://insecure.test/apk" : "/asset";
                case "Content-Range":
                    if (!ranged()) return null;
                    if (server.mode == Mode.HUGE_RANGE) return "bytes 999999999999999999999999-1/999999999999999999999999";
                    return "bytes " + (start() + (server.mode == Mode.WRONG_RANGE && !probe() ? 1 : 0)) + "-" + end()
                            + "/" + (server.data.length + (server.mode == Mode.WRONG_TOTAL && !probe() ? 1 : 0));
                case "Content-Length":
                    if (server.mode == Mode.NO_LENGTH || server.mode == Mode.SHORT || server.mode == Mode.LONG) return null;
                    return Long.toString((ranged() ? end() - start() + 1 : server.data.length) + (server.mode == Mode.WRONG_LENGTH && !probe() ? 1 : 0));
                case "Content-Encoding": return server.mode == Mode.GZIP && !probe() ? "gzip" : null;
                case "ETag": return server.mode == Mode.ETAG && !probe() ? "\"changed\"" : "\"original\"";
                default: return null;
            }
        }

        @Override
        public InputStream getInputStream() throws IOException {
            if (!probe() && ranged()) {
                check("\"original\"".equals(getRequestProperty("If-Range")), "validator reaches workers");
                server.workers.countDown();
                if (server.mode == Mode.BLOCK || server.mode == Mode.FAIL_WORKER) {
                    return new InputStream() {
                        @Override
                        public int read() throws IOException {
                            synchronized (Connection.this) {
                                while (!disconnected) {
                                    try { Connection.this.wait(50); }
                                    catch (InterruptedException error) { throw new InterruptedIOException(); }
                                }
                            }
                            throw new IOException("Disconnected");
                        }
                    };
                }
                if (server.mode == Mode.RANGES) {
                    try {
                        check(server.workers.await(5, TimeUnit.SECONDS), "eight requests overlap");
                    } catch (InterruptedException error) {
                        throw new InterruptedIOException();
                    }
                }
            }
            int start = ranged() ? (int) start() : 0;
            int length = ranged() ? (int) (end() - start + 1) : server.data.length;
            if (server.mode == Mode.RESUME && !probe() && start == 0) length = 12345;
            byte[] body = new byte[length + (!probe() ? server.mode == Mode.LONG ? 1 : server.mode == Mode.SHORT ? -1 : 0 : 0)];
            System.arraycopy(server.data, start, body, 0, Math.min(length, body.length));
            if (server.mode == Mode.CORRUPT && !probe()) body[body.length / 2] ^= 1;
            return new ByteArrayInputStream(body);
        }

        @Override public synchronized void disconnect() { disconnected = true; notifyAll(); }
        @Override public boolean usingProxy() { return false; }
        @Override public void connect() {}
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static File target() throws IOException {
        return Files.createTempFile("yopgram-apk-test-", ".apk").toFile();
    }

    private static void success(Mode mode) throws Exception {
        Server server = new Server(mode);
        File file = target();
        List<Integer> progress = new ArrayList<>();
        try {
            new YopgramApkDownloader(server).download("https://origin.test/apk", DATA.length, sha, file, progress::add);
            check(java.util.Arrays.equals(DATA, Files.readAllBytes(file.toPath())), "exact output: " + mode);
            check(!progress.isEmpty() && progress.get(progress.size() - 1) == 99, "validation owns 100%");
            for (int i = 1; i < progress.size(); i++) check(progress.get(i) > progress.get(i - 1), "monotonic progress");
            for (Connection request : server.requests) check(request.disconnected, "closed connection");
            if (mode == Mode.IGNORE) check(server.requests.size() == 2, "single stream fallback");
            if (mode == Mode.RANGES) check(server.requests.size() == 9, "probe + eight segments");
            if (mode == Mode.RESUME) {
                check(server.requests.size() == 10, "only interrupted part retried");
                check(server.requests.stream().anyMatch(c -> c.start() == 12345 && c.end() == DATA.length / 8 - 1), "resume at first missing byte");
            }
            if (mode == Mode.RELATIVE_REDIRECT) check(server.requests.size() == 10, "reuse redirect across ranges");
        } finally {
            file.delete();
        }
    }

    private static void smallTransfer() throws Exception {
        byte[] data = java.util.Arrays.copyOf(DATA, 131113);
        StringBuilder hash = new StringBuilder();
        for (byte value : MessageDigest.getInstance("SHA-256").digest(data)) hash.append(String.format("%02x", value));
        Server server = new Server(Mode.IGNORE, data);
        File file = target();
        try {
            new YopgramApkDownloader(server).download("https://origin.test/apk", data.length, hash.toString(), file, percent -> {});
            check(server.requests.size() == 1 && server.requests.get(0).getRequestProperty("Range") == null, "small APK single connection");
            check(java.util.Arrays.equals(data, Files.readAllBytes(file.toPath())), "exact small output");
        } finally {
            file.delete();
        }
    }

    private static void failure(Mode mode) throws Exception {
        Server server = new Server(mode);
        File file = target();
        try {
            new YopgramApkDownloader(server).download("https://origin.test/apk", DATA.length, sha, file, percent -> {});
            throw new AssertionError("Accepted " + mode);
        } catch (IOException expected) {
            check(!file.exists(), "partial output removed: " + mode);
            for (Connection request : server.requests) check(request.disconnected, "closed failed connection: " + mode);
        } finally {
            file.delete();
        }
    }

    private static void cancellation() throws Exception {
        Server server = new Server(Mode.BLOCK);
        File file = target();
        AtomicReference<Throwable> result = new AtomicReference<>();
        Thread owner = new Thread(() -> {
            try {
                new YopgramApkDownloader(server).download("https://origin.test/apk", DATA.length, sha, file, percent -> {});
                result.set(new AssertionError("Cancellation returned a file"));
            } catch (Throwable error) {
                result.set(Thread.currentThread().isInterrupted() ? error : new AssertionError("interrupt not preserved"));
            }
        });
        owner.start();
        check(server.workers.await(5, TimeUnit.SECONDS), "workers started");
        owner.interrupt();
        owner.join(5000);
        check(!owner.isAlive(), "cancellation joins workers promptly");
        check(result.get() instanceof InterruptedIOException, "cancellation exception");
        check(!file.exists(), "cancelled output removed");
        for (Connection request : server.requests) check(request.disconnected, "cancel closes connection");
    }

    public static void main(String[] args) throws Exception {
        for (int i = 0; i < DATA.length; i++) DATA[i] = (byte) (i * 31 + i / 17);
        StringBuilder hash = new StringBuilder();
        for (byte value : MessageDigest.getInstance("SHA-256").digest(DATA)) hash.append(String.format("%02x", value));
        sha = hash.toString();
        for (Mode mode : new Mode[]{Mode.RANGES, Mode.RESUME, Mode.IGNORE, Mode.NO_LENGTH, Mode.RELATIVE_REDIRECT}) success(mode);
        for (Mode mode : new Mode[]{Mode.SHORT, Mode.LONG, Mode.WRONG_RANGE, Mode.WRONG_TOTAL, Mode.WRONG_LENGTH,
                Mode.HUGE_RANGE, Mode.GZIP, Mode.ETAG, Mode.HTTP_REDIRECT, Mode.LOOP, Mode.CORRUPT, Mode.FAIL_WORKER}) failure(mode);
        cancellation();
        smallTransfer();
        for (String address : new String[]{"http://origin.test/apk", "https://user:pass@origin.test/apk"}) {
            Server server = new Server(Mode.RANGES);
            File file = target();
            try {
                new YopgramApkDownloader(server).download(address, DATA.length, sha, file, percent -> {});
                throw new AssertionError("Accepted unsafe URL");
            } catch (IOException expected) {
                check(server.requests.isEmpty() && !file.exists(), "reject before connect");
            }
        }
        for (long size : new long[]{0, -1, YopgramApkDownloader.MAX_APK_SIZE + 1}) {
            Server server = new Server(Mode.RANGES);
            File file = target();
            try {
                new YopgramApkDownloader(server).download("https://origin.test/apk", size, sha, file, percent -> {});
                throw new AssertionError("Accepted invalid size");
            } catch (IOException expected) {
                check(server.requests.isEmpty() && !file.exists(), "size cap before connection");
            }
        }
        System.out.println("Parallel transfer, HTTPS redirects, byte caps, exact size/hash and cancellation checks passed");
    }
}
