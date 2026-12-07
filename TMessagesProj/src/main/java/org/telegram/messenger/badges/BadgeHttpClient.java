package org.telegram.messenger.badges;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.CookieHandler;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.util.List;
import java.util.Locale;

import javax.net.ssl.HttpsURLConnection;

/** Dedicated public HTTPS transport. Uses platform certificate and hostname verification. */
final class BadgeHttpClient {
    static final int CONNECT_TIMEOUT_MS = 5000;
    static final int READ_TIMEOUT_MS = 5000;
    static final int CALL_TIMEOUT_MS = 15000;

    interface ConnectionFactory {
        HttpsURLConnection open(URL url) throws IOException;
    }

    interface Call {
        void check() throws IOException;
        void attach(HttpsURLConnection connection) throws IOException;
        void beforeWrite() throws IOException;
    }

    static final class Failure extends IOException {
        final BadgeError error;
        Failure(BadgeError error) {
            super(error.name());
            this.error = error;
        }
    }

    private final String origin;
    private final ConnectionFactory connections;

    BadgeHttpClient(String httpsOrigin) {
        this(httpsOrigin, url -> (HttpsURLConnection) url.openConnection());
    }

    BadgeHttpClient(String httpsOrigin, ConnectionFactory connections) {
        try {
            URI uri = new URI(httpsOrigin);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
                    || uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null
                    || (uri.getPort() != -1 && uri.getPort() != 443)
                    || !(uri.getRawPath().isEmpty() || uri.getRawPath().equals("/"))) {
                throw new IllegalArgumentException("Use an HTTPS origin without credentials, path or query");
            }
            origin = "https://" + uri.getRawAuthority();
        } catch (URISyntaxException | NullPointerException exception) {
            throw new IllegalArgumentException("Invalid badge service origin");
        }
        this.connections = connections;
    }

    List<Badge> lookup(long userId, Call call) throws IOException {
        if (!Badge.isValidUserId(userId)) throw new Failure(BadgeError.INVALID_INPUT);
        byte[] bytes = exchange("/v1/badges/" + userId, null, call);
        try {
            return BadgeCodec.badges(bytes, System.currentTimeMillis() / 1000L);
        } catch (IOException exception) {
            throw new Failure(BadgeError.INVALID_RESPONSE);
        }
    }

    BadgeRequestReceipt request(long currentUserId, String badgeId, Call call) throws IOException {
        byte[] body = BadgeCodec.request(currentUserId, badgeId);
        byte[] bytes = exchange("/v1/requests", body, call);
        try {
            return BadgeCodec.receipt(bytes);
        } catch (IOException exception) {
            throw new Failure(BadgeError.INVALID_RESPONSE);
        }
    }

    private byte[] exchange(String path, byte[] body, Call call) throws IOException {
        call.check();
        // A global CookieHandler can append cookies even to an explicitly empty Cookie header.
        // This feature has no cookie protocol: fail closed rather than touching shared handlers.
        if (CookieHandler.getDefault() != null) throw new Failure(BadgeError.UNAVAILABLE);
        HttpsURLConnection connection = connections.open(new URL(origin + path));
        try {
            call.attach(connection);
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(READ_TIMEOUT_MS);
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            connection.setAllowUserInteraction(false);
            connection.setRequestMethod(body == null ? "GET" : "POST");
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("Accept-Encoding", "identity");
            connection.setRequestProperty("Cache-Control", "no-store");
            // This dedicated transport never reads browser/Telegram cookie stores.
            connection.setRequestProperty("Cookie", "");
            connection.setRequestProperty("Cookie2", "");
            if (body != null) {
                if (body.length > 512) throw new Failure(BadgeError.INVALID_INPUT);
                connection.setDoOutput(true);
                connection.setFixedLengthStreamingMode(body.length);
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                call.beforeWrite();
                try (OutputStream output = connection.getOutputStream()) {
                    // Recheck after TLS connection setup, immediately before sending the body.
                    call.beforeWrite();
                    output.write(body);
                }
            }
            call.check();
            int status = connection.getResponseCode();
            if (status == 429) throw new Failure(BadgeError.RATE_LIMITED);
            if (status >= 500) throw new Failure(BadgeError.UNAVAILABLE);
            // Reject every redirect, including same-origin redirects, and never replay a POST.
            if (status != (body == null ? 200 : 202)) throw new Failure(BadgeError.INVALID_RESPONSE);
            String type = connection.getContentType();
            if (type == null || !type.split(";", 2)[0].trim().equalsIgnoreCase("application/json")) {
                throw new Failure(BadgeError.INVALID_RESPONSE);
            }
            String encoding = connection.getContentEncoding();
            if (encoding != null && !encoding.trim().toLowerCase(Locale.ROOT).equals("identity")) {
                throw new Failure(BadgeError.INVALID_RESPONSE);
            }
            long declared = -1;
            String contentLength = connection.getHeaderField("Content-Length");
            if (contentLength != null) {
                if (!contentLength.matches("[0-9]{1,10}")) throw new Failure(BadgeError.INVALID_RESPONSE);
                declared = Long.parseLong(contentLength);
                if (declared > BadgeCodec.MAX_RESPONSE_BYTES) throw new Failure(BadgeError.INVALID_RESPONSE);
            }
            try (InputStream input = connection.getInputStream(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[2048];
                int count;
                while (true) {
                    call.check();
                    count = input.read(buffer);
                    if (count == -1) break;
                    if (output.size() + count > BadgeCodec.MAX_RESPONSE_BYTES) {
                        throw new Failure(BadgeError.INVALID_RESPONSE);
                    }
                    output.write(buffer, 0, count);
                }
                call.check();
                if (declared != -1 && declared != output.size()) throw new Failure(BadgeError.INVALID_RESPONSE);
                return output.toByteArray();
            }
        } finally {
            connection.disconnect();
        }
    }
}
