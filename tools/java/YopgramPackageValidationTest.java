package org.telegram.messenger;

import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.os.Build;
import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import org.json.JSONObject;

/** Exercises the real updater package/signature gate with PackageManager fixtures. */
public final class YopgramPackageValidationTest {
    private static Method validate;
    private static YopgramUpdater.Update update;
    private static final PackageManager manager = ApplicationLoader.applicationContext.getPackageManager();

    private static PackageInfo pkg(int version, String... keys) {
        PackageInfo info = new PackageInfo();
        info.packageName = ApplicationLoader.applicationContext.getPackageName();
        info.versionCode = version;
        info.versionName = Integer.toString(version);
        info.applicationInfo = new ApplicationInfo();
        info.signatures = new Signature[keys.length];
        for (int i = 0; i < keys.length; i++) info.signatures[i] = new Signature(keys[i]);
        info.signingInfo = new SigningInfo(info.signatures);
        return info;
    }

    private static JSONObject manifest() {
        return new JSONObject().put("schemaVersion", 1).put("packageName", "org.telegram.messenger.beta")
                .put("versionCode", 42).put("versionName", "42").put("sha256", "a".repeat(64))
                .put("size", 1024).put("apkUrl", "https://github.com/mcchopik/yopgram/releases/download/build-42/yopgram.apk")
                .put("abi", "arm64-v8a").put("minSdk", 23);
    }

    private static YopgramUpdater.Update metadata(JSONObject json) throws Exception {
        Constructor<YopgramUpdater.Update> constructor = YopgramUpdater.Update.class.getDeclaredConstructor(JSONObject.class);
        constructor.setAccessible(true);
        try { return constructor.newInstance(json); }
        catch (InvocationTargetException error) { throw (Exception) error.getCause(); }
    }

    private static void accepts() throws Exception {
        try { validate.invoke(null, new File("unused.apk"), update); }
        catch (InvocationTargetException error) { throw (Exception) error.getCause(); }
    }

    private static void rejects(int messageId) throws Exception {
        try {
            accepts();
            throw new AssertionError("Accepted invalid APK");
        } catch (YopgramUpdater.UpdateException expected) {
            if (expected.messageId != messageId) throw new AssertionError("Wrong validation error");
        }
    }

    private static void updateChannels() {
        if (YopgramConfig.getUpdateChannel() != YopgramConfig.UpdateChannel.BETA
                || YopgramConfig.UpdateChannel.fromId("alpha") != YopgramConfig.UpdateChannel.BETA) {
            throw new AssertionError("Beta must be the default channel and replace Alpha");
        }
        for (YopgramConfig.UpdateChannel channel : YopgramConfig.UpdateChannel.values()) {
            YopgramConfig.setUpdateChannel(channel);
            String expected = "https://github.com/mcchopik/yopgram/releases/download/" + channel.id
                    + "-latest/update-" + channel.id + ".json";
            if (!expected.equals(YopgramUpdater.metadataUrl(YopgramConfig.getUpdateChannel()))) {
                throw new AssertionError("Wrong update feed for " + channel.id);
            }
        }
    }

    public static void main(String[] args) throws Exception {
        updateChannels();
        validate = YopgramUpdater.class.getDeclaredMethod("validatePackage", File.class, YopgramUpdater.Update.class);
        validate.setAccessible(true);
        for (int sdk : new int[]{27, 28}) {
            Build.VERSION.SDK_INT = sdk;
            update = metadata(manifest());
            manager.installed = pkg(41, "A");
            manager.archive = pkg(42, "A");
            accepts();
            manager.archive = pkg(42, "B");
            rejects(R.string.YopgramUpdateSignatureMismatch);
            manager.archive = pkg(42);
            rejects(R.string.YopgramUpdateSignatureMismatch);
            manager.installed = pkg(41, "A", "B");
            manager.archive = pkg(42, "B", "A");
            accepts();
            manager.archive = pkg(42, "A");
            rejects(R.string.YopgramUpdateSignatureMismatch);
            manager.installed = pkg(41, "A");
            manager.archive = pkg(42, "A");
            manager.archive.packageName = "another.package";
            rejects(R.string.YopgramUpdateInvalid);
            manager.archive = pkg(41, "A");
            rejects(R.string.YopgramUpdateInvalid);
            manager.archive = pkg(43, "A");
            rejects(R.string.YopgramUpdateInvalid);
            manager.archive = pkg(42, "A");
            manager.archive.applicationInfo.flags = ApplicationInfo.FLAG_TEST_ONLY;
            rejects(R.string.YopgramUpdateInvalid);
            manager.archive.applicationInfo = null;
            rejects(R.string.YopgramUpdateInvalid);
            manager.archive = null;
            rejects(R.string.YopgramUpdateInvalid);
            manager.installed = pkg(42, "A");
            manager.archive = pkg(42, "A");
            rejects(R.string.YopgramUpdateInvalid);
        }
        for (JSONObject json : new JSONObject[]{manifest().put("size", YopgramApkDownloader.MAX_APK_SIZE + 1),
                manifest().put("size", 0), manifest().put("sha256", "invalid"), manifest().put("packageName", "another.package"),
                manifest().put("apkUrl", "http://github.com/mcchopik/yopgram/releases/download/build-42/yopgram.apk")}) {
            try {
                metadata(json);
                throw new AssertionError("Accepted invalid metadata");
            } catch (YopgramUpdater.UpdateException expected) {
                if (expected.messageId != R.string.YopgramUpdateInvalid) throw new AssertionError();
            }
        }
        System.out.println("Package, version, signer, test-only APK and update manifest validation checks passed");
    }
}
