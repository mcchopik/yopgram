from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest


ROOT = Path(__file__).resolve().parent.parent
JAVA = ROOT / "TMessagesProj/src/main/java"


class RenderingUpdaterTest(unittest.TestCase):
    @unittest.skipUnless(shutil.which("javac") and shutil.which("java"), "A JDK is required for Java behavior tests")
    def test_java_behavior(self):
        with tempfile.TemporaryDirectory(prefix="yopgram-java-") as directory:
            stubs = {
                "android/graphics/Canvas.java": "package android.graphics; public class Canvas {}",
                "android/graphics/RecordingCanvas.java": "package android.graphics; public class RecordingCanvas extends Canvas {}",
                "android/graphics/ColorMatrix.java": "package android.graphics; public class ColorMatrix { public float[] getArray() { return new float[20]; } }",
                "android/view/View.java": "package android.view; public class View { public long getUniqueDrawingId() { return 1; } }",
                "android/os/Build.java": "package android.os; public class Build { public static String MANUFACTURER=\"Test\", MODEL=\"Device\"; public static String[] SUPPORTED_ABIS={\"arm64-v8a\"}; public static class VERSION { public static int SDK_INT=29; } public static class VERSION_CODES { public static final int Q=29; } }",
                "androidx/annotation/RequiresApi.java": "package androidx.annotation; public @interface RequiresApi { int api(); }",
                "org/telegram/messenger/MediaDataController.java": "package org.telegram.messenger; public class MediaDataController { public static long calcHash(long hash, long value) { return hash * 31 + value; } }",
                "android/content/SharedPreferences.java": """package android.content; public interface SharedPreferences {
                    String getString(String key, String fallback); boolean getBoolean(String key, boolean fallback);
                    int getInt(String key, int fallback); Editor edit();
                    interface Editor {
                        Editor putString(String key, String value); Editor putBoolean(String key, boolean value);
                        Editor putInt(String key, int value); void apply();
                    }
                }""",
                "android/content/Context.java": """package android.content; public class Context {
                    public static final int MODE_PRIVATE=0;
                    private final android.content.pm.PackageManager manager=new android.content.pm.PackageManager();
                    private final java.util.Map<String,SharedPreferences> preferences=new java.util.HashMap<>();
                    public String getPackageName() { return "org.telegram.messenger.beta"; }
                    public android.content.pm.PackageManager getPackageManager() { return manager; }
                    public java.io.File getCacheDir() { return new java.io.File(System.getProperty("java.io.tmpdir")); }
                    public SharedPreferences getSharedPreferences(String name,int mode) {
                        return preferences.computeIfAbsent(name,key -> new SharedPreferences() {
                             private final java.util.Map<String,Object> values=new java.util.HashMap<>();
                             public String getString(String key,String fallback) { return (String)values.getOrDefault(key,fallback); }
                             public boolean getBoolean(String key,boolean fallback) { return (Boolean)values.getOrDefault(key,fallback); }
                             public int getInt(String key,int fallback) { return (Integer)values.getOrDefault(key,fallback); }
                             public Editor edit() { return new Editor() {
                                 private final java.util.Map<String,Object> pending=new java.util.HashMap<>();
                                 public Editor putString(String key,String value) { pending.put(key,value); return this; }
                                 public Editor putBoolean(String key,boolean value) { pending.put(key,value); return this; }
                                 public Editor putInt(String key,int value) { pending.put(key,value); return this; }
                                 public void apply() { values.putAll(pending); }
                             }; }
                        });
                    }
                }""",
                "android/content/pm/PackageManager.java": """package android.content.pm; public class PackageManager {
                    public static final int GET_SIGNING_CERTIFICATES=1, GET_SIGNATURES=2;
                    public PackageInfo installed, archive;
                    public PackageInfo getPackageInfo(String name, int flags) throws NameNotFoundException { return installed; }
                    public PackageInfo getPackageArchiveInfo(String name, int flags) { return archive; }
                    public static class NameNotFoundException extends Exception {}
                }""",
                "android/content/pm/PackageInfo.java": """package android.content.pm; public class PackageInfo {
                    public String packageName, versionName; public int versionCode;
                    public ApplicationInfo applicationInfo; public Signature[] signatures; public SigningInfo signingInfo;
                    public long getLongVersionCode() { return versionCode; }
                }""",
                "android/content/pm/ApplicationInfo.java": "package android.content.pm; public class ApplicationInfo { public static final int FLAG_TEST_ONLY=256; public int flags; }",
                "android/content/pm/SigningInfo.java": "package android.content.pm; public class SigningInfo { private final Signature[] signers; public SigningInfo(Signature[] signers) { this.signers=signers; } public Signature[] getApkContentsSigners() { return signers; } }",
                "android/content/pm/Signature.java": """package android.content.pm; public class Signature {
                    private final String value; public Signature(String value) { this.value=value; }
                    @Override public int hashCode() { return value.hashCode(); }
                    @Override public boolean equals(Object other) { return other instanceof Signature && value.equals(((Signature)other).value); }
                }""",
                "org/json/JSONObject.java": """package org.json; public class JSONObject {
                    private final java.util.Map<String,Object> values=new java.util.HashMap<>();
                    public JSONObject() {} public JSONObject(String json) { throw new UnsupportedOperationException(); }
                    public JSONObject put(String key, Object value) { values.put(key,value); return this; }
                    public String getString(String key) { return (String)values.get(key); }
                    public int getInt(String key) { return ((Number)values.get(key)).intValue(); }
                    public long getLong(String key) { return ((Number)values.get(key)).longValue(); }
                }""",
                "org/telegram/messenger/ApplicationLoader.java": "package org.telegram.messenger; public class ApplicationLoader { public static android.content.Context applicationContext=new android.content.Context(); }",
                "org/telegram/messenger/FileLog.java": "package org.telegram.messenger; public class FileLog { public static void e(Throwable error) {} }",
                "com/google/firebase/FirebaseApp.java": """package com.google.firebase; public class FirebaseApp {
                    public static boolean configured, broken;
                    public static FirebaseApp initializeApp(android.content.Context context) {
                        if (context == null) throw new AssertionError("No context");
                        if (broken) throw new IllegalStateException("Firebase unavailable");
                        return configured ? new FirebaseApp() : null;
                    }
                }""",
                "org/telegram/messenger/BuildVars.java": "package org.telegram.messenger; public class BuildVars { public static final String BUILD_VERSION_STRING=\"test\"; }",
                "org/telegram/messenger/AndroidUtilities.java": "package org.telegram.messenger; public class AndroidUtilities { public static void runOnUIThread(Runnable runnable) { runnable.run(); } }",
                "org/telegram/messenger/NotificationCenter.java": "package org.telegram.messenger; public class NotificationCenter { public static final int appUpdateAvailable=1; public static NotificationCenter getGlobalInstance() { return new NotificationCenter(); } public void postNotificationName(int id) {} }",
                "org/telegram/messenger/R.java": """package org.telegram.messenger; public class R { public static class string {
                    public static final int YopgramUpdateInvalid=1, YopgramUpdateIncompatible=2,
                        YopgramUpdatesNotPublished=3, YopgramUpdateSignatureMismatch=4;
                }}""",
                "android/graphics/RenderNode.java": """package android.graphics;
                    public class RenderNode {
                        public int beginCount, endCount;
                        private int width, height;
                        public RenderNode(String name) {}
                        public int getWidth() { return width; }
                        public int getHeight() { return height; }
                        public boolean hasDisplayList() { return endCount > 0; }
                        public void setPosition(int l, int t, int r, int b) { width=r-l; height=b-t; }
                        public RecordingCanvas beginRecording() { beginCount++; return new RecordingCanvas(); }
                        public void endRecording() { endCount++; }
                    }""",
            }
            stub_paths = []
            for name, content in stubs.items():
                path = Path(directory) / "stubs" / name
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_text(content)
                stub_paths.append(path)
            sources = [
                JAVA / "org/telegram/ui/ActionBar/BatteryThemeState.java",
                JAVA / "org/telegram/ui/Components/BlurPreset.java",
                JAVA / "org/telegram/messenger/YopgramApkDownloader.java",
                JAVA / "org/telegram/messenger/YopgramConfig.java",
                ROOT / "tools/java/YopgramRenderingTest.java",
                JAVA / "org/telegram/ui/Components/SnowDrift.java",
                ROOT / "tools/java/YopgramSnowTest.java",
                ROOT / "tools/java/YopgramApkDownloaderTest.java",
                ROOT / "integration/src/main/java/org/telegram/messenger/YopgramFirebase.java",
                ROOT / "tools/java/YopgramFirebaseTest.java",
                JAVA / "org/telegram/ui/Components/blur3/RenderNodeWithHash.java",
                JAVA / "org/telegram/ui/Components/blur3/Blur3HashImpl.java",
                JAVA / "org/telegram/ui/Components/blur3/capture/IBlur3Hash.java",
                ROOT / "tools/java/YopgramRenderNodeTest.java",
                ROOT / "tools/java/YopgramSyntaxCheck.java",
                JAVA / "org/telegram/messenger/YopgramUpdater.java",
                ROOT / "tools/java/YopgramPackageValidationTest.java",
                *stub_paths,
            ]
            compile_result = subprocess.run(["javac", "-d", directory, *map(str, sources)],
                                            text=True, capture_output=True, timeout=60)
            self.assertEqual(compile_result.returncode, 0, compile_result.stdout + compile_result.stderr)
            for name in ("YopgramRenderingTest", "YopgramSnowTest", "org.telegram.messenger.YopgramApkDownloaderTest", "YopgramRenderNodeTest",
                         "org.telegram.messenger.YopgramPackageValidationTest", "org.telegram.messenger.YopgramFirebaseTest"):
                with self.subTest(test=name):
                    result = subprocess.run(["java", "-ea", "-cp", directory, name],
                                            text=True, capture_output=True, timeout=30)
                    self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            android_sources = [JAVA / name for name in (
                "org/telegram/ui/ActionBar/Theme.java",
                "org/telegram/ui/ActionBar/BatteryThemeController.java",
                "org/telegram/ui/BlurSettingsBottomSheet.java",
                "org/telegram/ui/ThemeActivity.java",
                "org/telegram/ui/Components/BlurPreferences.java",
                "org/telegram/ui/Components/SizeNotifierFrameLayout.java",
                "org/telegram/ui/Components/BlurBehindDrawable.java",
                "org/telegram/ui/Components/yopgram/YopgramUpdateSheet.java",
                "org/telegram/ui/UpdateLayoutWrapper.java",
                "org/telegram/utils/glass/GlassEngine.java",
                "org/telegram/utils/glass/GlassCaptureSourceCanvas.java",
                "org/telegram/messenger/YopgramUpdater.java",
                "org/telegram/ui/Components/YopgramSnow.java",
                "org/telegram/ui/Components/YopgramSnowView.java",
                "org/telegram/ui/Components/YopgramPluginMenus.java",
                "org/telegram/ui/Components/Switch.java",
                "org/telegram/ui/Components/FragmentContextView.java",
                "org/telegram/ui/ChatActivity.java",
                "org/telegram/ui/DialogsActivity.java",
                "org/telegram/ui/ProfileActivity.java",
                "org/telegram/ui/LaunchActivity.java",
                "org/telegram/ui/YopgramSettingsActivity.java",
            )]
            result = subprocess.run(["java", "-cp", directory, "YopgramSyntaxCheck", *map(str, android_sources)],
                                    text=True, capture_output=True, timeout=30)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)

    def test_amoled_surfaces_inherit_bundled_dark_palette(self):
        assets = ROOT / "TMessagesProj/src/main/assets"

        def colors(path):
            return dict(line.split("=", 1) for line in path.read_text().splitlines() if "=" in line)

        night = colors(assets / "night.attheme")
        amoled = night | colors(assets / "yopgram_amoled.attheme")
        for key in ("actionBarDefault", "windowBackgroundWhite", "windowBackgroundGray", "dialogBackground",
                    "chat_wallpaper", "chat_messagePanelBackground", "glass_targetMainTabs"):
            self.assertEqual(int(amoled[key]), -16777216, key)
        # Text and link contrast is inherited from Telegram's dark palette.
        for key in ("windowBackgroundWhiteBlackText", "dialogTextBlack", "chat_messageTextIn", "chat_messageLinkIn"):
            self.assertEqual(amoled[key], night[key])


if __name__ == "__main__":
    unittest.main()
