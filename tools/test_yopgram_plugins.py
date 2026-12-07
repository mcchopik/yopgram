"""Verify integration lifecycle/cleanup behavior and optionally compile Android integration code.

Set ANDROID_JAR for the compile check. A JDK 17+ must be on PATH. Runtime source files are read only.
"""
from pathlib import Path
import os
import shutil
import subprocess
import tempfile
import unittest


ROOT = Path(__file__).resolve().parent.parent
JAVA = ROOT / "TMessagesProj/src/main/java"
PLUGINS = JAVA / "org/telegram/messenger/plugins"
HAS_JDK = bool(shutil.which("javac") and shutil.which("java"))


@unittest.skipUnless(HAS_JDK, "A JDK 17+ is required")
class PluginIntegrationTest(unittest.TestCase):
    def test_account_handoff_and_private_uninstall(self):
        with tempfile.TemporaryDirectory(prefix="yopgram-plugin-integration-") as directory:
            sources = [PLUGINS / "PluginAccountSession.java", PLUGINS / "PluginPrivateFiles.java",
                       ROOT / "tools/java/YopgramPluginIntegrationTest.java"]
            subprocess.run(["javac", "-encoding", "UTF-8", "-source", "17", "-target", "17",
                            "-d", directory, *map(str, sources)], check=True, timeout=60)
            subprocess.run(["java", "-ea", "-cp", directory,
                            "org.telegram.messenger.plugins.YopgramPluginIntegrationTest", directory],
                           check=True, timeout=30)

    @unittest.skipUnless(os.environ.get("ANDROID_JAR"), "Set ANDROID_JAR to compile Android integration")
    def test_android_integration_compile(self):
        # Only the surrounding Telegram app is stubbed. Compile production controller, activity,
        # account/filesystem helpers, both library runtime APIs and the Android platform adapter.
        stubs = {
            "org/telegram/messenger/ApplicationLoader.java": """package org.telegram.messenger;
                public class ApplicationLoader extends android.app.Application {
                    public static android.content.Context applicationContext;
                    public static void postInitApplication() {}
                }""",
            "org/telegram/messenger/NativeLoader.java": """package org.telegram.messenger;
                public class NativeLoader { public static boolean loaded() { return true; } }""",
            "org/telegram/messenger/UserConfig.java": """package org.telegram.messenger;
                public class UserConfig {
                    public static final int MAX_ACCOUNT_COUNT=4; public static int selectedAccount;
                    public static UserConfig getInstance(int account) { return new UserConfig(); }
                    public static boolean isValidAccount(int account) { return account>=0 && account<4; }
                    public boolean isConfigLoaded() { return true; }
                    public long getClientUserId() { return 123; }
                }""",
            "org/telegram/messenger/DialogObject.java": """package org.telegram.messenger;
                public class DialogObject { public static boolean isEncryptedDialog(long id) { return false; } }""",
            "org/telegram/messenger/MessageObject.java": """package org.telegram.messenger;
                public class MessageObject { public org.telegram.tgnet.TLRPC.Message messageOwner; }""",
            "org/telegram/tgnet/TLRPC.java": """package org.telegram.tgnet;
                public class TLRPC { public static class Message {
                    public int id,date,edit_date; public boolean out; public String message;
                }}""",
            "org/telegram/messenger/NotificationCenter.java": """package org.telegram.messenger;
                public class NotificationCenter {
                    public static final int activeAccountChanged=1, appDidLogout=2, didReceiveNewMessages=3,
                        messageReceivedByServer=4, replaceMessagesObjects=5;
                    public interface NotificationCenterDelegate { void didReceivedNotification(int id, int account, Object... args); }
                    public static NotificationCenter getGlobalInstance() { return new NotificationCenter(); }
                    public static NotificationCenter getInstance(int account) { return new NotificationCenter(); }
                    public void addObserver(NotificationCenterDelegate delegate, int event) {}
                }""",
        }
        with tempfile.TemporaryDirectory(prefix="yopgram-plugin-android-") as directory:
            temporary = Path(directory)
            sources = list(PLUGINS.glob("*.java")) + list((PLUGINS / "yougram").glob("*.java"))
            sources += list((PLUGINS / "extera").glob("*.java"))
            sources += [ROOT / "TMessagesProj_App/src/main/java/org/telegram/ui/YopgramPluginsActivity.java",
                        ROOT / "TMessagesProj/jni/yopgram_plugins/tests/support/androidx/annotation/Keep.java"]
            for name, content in stubs.items():
                path = temporary / name
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_text(content, encoding="utf-8")
                sources.append(path)
            subprocess.run(["javac", "-encoding", "UTF-8", "-source", "17", "-target", "17",
                            "-Xlint:unchecked", "-proc:none", "-implicit:none", "-d", directory,
                            "-cp", os.environ["ANDROID_JAR"], *map(str, sources)],
                           check=True, timeout=60)


if __name__ == "__main__":
    unittest.main()
