package org.telegram.messenger;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashSet;
import java.util.function.IntConsumer;

/** Updates only yopgram, using APKs published by this repository's build workflow. */
public final class YopgramUpdater {
    public static final String RELEASES_URL = "https://github.com/mcchopik/yopgram/releases/latest";
    private static final String ASSET_PREFIX = "https://github.com/mcchopik/yopgram/releases/download/";
    private static final long MAX_APK_SIZE = 256L * 1024 * 1024;

    private YopgramUpdater() {}

    public static final class Update {
        public final long versionCode;
        public final String versionName;
        public final String apkUrl;
        public final String sha256;
        public final long size;

        private Update(JSONObject json) throws Exception {
            Context context = ApplicationLoader.applicationContext;
            versionCode = json.getLong("versionCode");
            versionName = json.getString("versionName");
            apkUrl = json.getString("apkUrl");
            sha256 = json.getString("sha256");
            size = json.getLong("size");
            if (json.getInt("schemaVersion") != 1
                    || !context.getPackageName().equals(json.getString("packageName"))
                    || !apkUrl.startsWith(ASSET_PREFIX) || !apkUrl.endsWith("/yopgram.apk")
                    || !sha256.matches("[a-f0-9]{64}") || size <= 0 || size > MAX_APK_SIZE
                    || versionCode <= 0 || versionName.length() > 100) {
                throw new UpdateException(R.string.YopgramUpdateInvalid);
            }
            if (Build.VERSION.SDK_INT < json.getInt("minSdk")
                    || !Arrays.asList(Build.SUPPORTED_ABIS).contains(json.getString("abi"))) {
                throw new UpdateException(R.string.YopgramUpdateIncompatible);
            }
        }
    }

    public static final class UpdateException extends IOException {
        public final int messageId;

        public UpdateException(int messageId) {
            this.messageId = messageId;
        }
    }

    public static String installedVersion() {
        try {
            PackageInfo info = installedPackage();
            return info.versionName + " (" + versionCode(info) + ")";
        } catch (Exception e) {
            return BuildVars.BUILD_VERSION_STRING;
        }
    }

    /** Must run off the UI thread. A null result means the installed version is current. */
    public static Update check() throws Exception {
        HttpURLConnection connection = open(RELEASES_URL + "/download/update.json");
        try {
            if (connection.getResponseCode() == HttpURLConnection.HTTP_NOT_FOUND) {
                throw new UpdateException(R.string.YopgramUpdatesNotPublished);
            }
            requireSuccess(connection);
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (InputStream input = connection.getInputStream()) {
                byte[] buffer = new byte[4096];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    checkCancelled();
                    if (bytes.size() + count > 65536) {
                        throw new UpdateException(R.string.YopgramUpdateInvalid);
                    }
                    bytes.write(buffer, 0, count);
                }
            }
            Update update = new Update(new JSONObject(new String(bytes.toByteArray(), StandardCharsets.UTF_8)));
            return update.versionCode > versionCode(installedPackage()) ? update : null;
        } finally {
            connection.disconnect();
        }
    }

    /** Downloads to app-private cache, then checks its hash, package, version and signer. */
    public static File download(Update update, IntConsumer progress) throws Exception {
        Context context = ApplicationLoader.applicationContext;
        File directory = new File(context.getCacheDir(), "yopgram-updates");
        if (!directory.isDirectory() && !directory.mkdirs()) {
            throw new IOException("Cannot create update cache");
        }
        File[] oldFiles = directory.listFiles();
        if (oldFiles != null) {
            for (File old : oldFiles) {
                if (old.isFile() && System.currentTimeMillis() - old.lastModified() > 86400000L) {
                    old.delete();
                }
            }
        }
        File file = File.createTempFile("yopgram-", ".apk", directory);
        boolean complete = false;
        HttpURLConnection connection = null;
        try {
            connection = open(update.apkUrl);
            requireSuccess(connection);
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            long received = 0;
            int lastProgress = -1;
            try (InputStream input = connection.getInputStream(); FileOutputStream output = new FileOutputStream(file)) {
                byte[] buffer = new byte[65536];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    checkCancelled();
                    received += count;
                    if (received > update.size || received > MAX_APK_SIZE) {
                        throw new UpdateException(R.string.YopgramUpdateInvalid);
                    }
                    output.write(buffer, 0, count);
                    digest.update(buffer, 0, count);
                    int percent = (int) (100 * received / update.size);
                    if (percent != lastProgress) {
                        lastProgress = percent;
                        progress.accept(percent);
                    }
                }
            }
            StringBuilder hash = new StringBuilder(64);
            for (byte value : digest.digest()) {
                hash.append(Character.forDigit((value >>> 4) & 15, 16));
                hash.append(Character.forDigit(value & 15, 16));
            }
            if (received != update.size || !hash.toString().equals(update.sha256)) {
                throw new UpdateException(R.string.YopgramUpdateInvalid);
            }
            validatePackage(file, update);
            checkCancelled();
            complete = true;
            return file;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
            if (!complete) {
                file.delete();
            }
        }
    }

    @SuppressWarnings("deprecation")
    private static PackageInfo installedPackage() throws PackageManager.NameNotFoundException {
        Context context = ApplicationLoader.applicationContext;
        return context.getPackageManager().getPackageInfo(context.getPackageName(), signatureFlags());
    }

    private static int signatureFlags() {
        return Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
    }

    @SuppressWarnings("deprecation")
    private static Signature[] signers(PackageInfo info) {
        if (Build.VERSION.SDK_INT >= 28) {
            return info.signingInfo == null ? null : info.signingInfo.getApkContentsSigners();
        }
        return info.signatures;
    }

    @SuppressWarnings("deprecation")
    private static void validatePackage(File file, Update update) throws Exception {
        Context context = ApplicationLoader.applicationContext;
        PackageInfo apk = context.getPackageManager().getPackageArchiveInfo(file.getAbsolutePath(), signatureFlags());
        PackageInfo installed = installedPackage();
        if (apk == null || !installed.packageName.equals(apk.packageName)
                || versionCode(apk) != update.versionCode || versionCode(apk) <= versionCode(installed)
                || apk.applicationInfo == null || (apk.applicationInfo.flags & ApplicationInfo.FLAG_TEST_ONLY) != 0) {
            throw new UpdateException(R.string.YopgramUpdateInvalid);
        }
        Signature[] oldSigners = signers(installed);
        Signature[] newSigners = signers(apk);
        if (oldSigners == null || newSigners == null || oldSigners.length == 0 || newSigners.length == 0
                || !new HashSet<>(Arrays.asList(oldSigners)).equals(new HashSet<>(Arrays.asList(newSigners)))) {
            throw new UpdateException(R.string.YopgramUpdateSignatureMismatch);
        }
    }

    @SuppressWarnings("deprecation")
    private static long versionCode(PackageInfo info) {
        return Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
    }

    private static void checkCancelled() throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) {
            throw new InterruptedIOException("Update cancelled");
        }
    }

    private static void requireSuccess(HttpURLConnection connection) throws IOException {
        if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) {
            throw new IOException("Update server returned HTTP " + connection.getResponseCode());
        }
    }

    private static HttpURLConnection open(String address) throws IOException {
        URL url = new URL(address);
        for (int redirect = 0; redirect < 6; redirect++) {
            checkCancelled();
            if (!"https".equalsIgnoreCase(url.getProtocol())) {
                throw new IOException("Update requires HTTPS");
            }
            HttpURLConnection connection = (HttpURLConnection) url.openConnection();
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(15000);
            connection.setUseCaches(false);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("User-Agent", "yopgram-updater");
            try {
                int status = connection.getResponseCode();
                if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                    String location = connection.getHeaderField("Location");
                    if (location == null) {
                        throw new IOException("Missing update redirect");
                    }
                    url = new URL(url, location);
                    connection.disconnect();
                } else {
                    return connection;
                }
            } catch (IOException error) {
                connection.disconnect();
                throw error;
            }
        }
        throw new IOException("Too many update redirects");
    }
}
