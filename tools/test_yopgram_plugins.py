"""Verify integration lifecycle/cleanup behavior and optionally compile Android integration code.

Set ANDROID_JAR for the compile check. A JDK 17+ must be on PATH. Runtime source files are read only.
"""
from pathlib import Path
import os
import re
import shutil
import subprocess
import tempfile
import unittest


ROOT = Path(__file__).resolve().parent.parent
JAVA = ROOT / "TMessagesProj/src/main/java"
PLUGINS = JAVA / "org/telegram/messenger/plugins"
HAS_JDK = bool(shutil.which("javac") and shutil.which("java"))


class PluginFileIntentTest(unittest.TestCase):
    def test_external_plugin_files_open_the_yopgram_install_confirmation(self):
        manifest = (ROOT / "TMessagesProj_App/src/main/AndroidManifest.xml").read_text(encoding="utf-8")
        external_activity = (ROOT / "TMessagesProj_App/src/main/java/org/telegram/ui/YopgramPluginsActivity.java").read_text(encoding="utf-8")
        launch_activity = (ROOT / "TMessagesProj/src/main/java/org/telegram/ui/LaunchActivity.java").read_text(encoding="utf-8")
        manager = (ROOT / "TMessagesProj/src/main/java/org/telegram/ui/YopgramPluginsFragment.java").read_text(encoding="utf-8")
        self.assertIn(r'android:pathPattern=".*\\.plugin"', manifest)
        self.assertIn("Intent.ACTION_VIEW", external_activity)
        self.assertIn("launch.setData(source.getData())", external_activity)
        self.assertIn("YopgramPluginsFragment.OPEN_ACTION.equals(action)", launch_activity)
        self.assertIn("new YopgramPluginsFragment(intent.getData())", launch_activity)
        self.assertIn("private void confirmImport()", manager)
        self.assertIn(".setPositiveButton", manager)
        self.assertIn(".importPlugin(currentAccount, uri", manager)

    def test_extera_uses_its_own_plugin_queue_and_logcat(self):
        extera = ROOT / "third_party/exteraGram/java/com/exteragram/messenger/plugins"
        controller = (extera / "PluginsController.kt").read_text(encoding="utf-8")
        client_utils = (ROOT / "third_party/exteraGram/python/client_utils.py").read_text(encoding="utf-8")
        adapter = (ROOT / "tools/adapt_extera.py").read_text(encoding="utf-8")
        self.assertIn("fun getPluginsQueue(): DispatchQueue", controller)
        self.assertIn("if queue_name == PLUGINS_QUEUE:", client_utils)
        self.assertIn("return PluginsController.getPluginsQueue()", client_utils)
        self.assertIn("Could not adapt Extera's plugin queue accessor", adapter)
        self.assertIn("PluginLog as FileLog", controller)
        for source in extera.rglob("*.kt"):
            self.assertNotIn("import org.telegram.messenger.FileLog", source.read_text(encoding="utf-8"), str(source))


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
        activity_source = ROOT / "TMessagesProj_App/src/main/java/org/telegram/ui/YopgramPluginsActivity.java"
        resource_ids = sorted(set(re.findall(
            r"R\.string\.(\w+)", activity_source.read_text(encoding="utf-8"))))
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
                    public boolean isClientActivated() { return true; }
                    public long getClientUserId() { return 123; }
                }""",
            "org/telegram/messenger/LocaleController.java": """package org.telegram.messenger;
                public class LocaleController {
                    public static String getString(int id) { return "text"; }
                    public static String formatString(int id, Object... args) { return "text"; }
                }""",
            "org/telegram/messenger/R.java": """package org.telegram.messenger;
                public final class R {
                    public static final class string { %s }
                    public static final class drawable { public static final int ic_ab_back=1; }
                }""" % " ".join(
                    "public static final int %s=%d;" % (name, index + 1)
                    for index, name in enumerate(resource_ids)),
            "androidx/annotation/NonNull.java": """package androidx.annotation;
                @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.CLASS)
                public @interface NonNull {}""",
            "androidx/recyclerview/widget/RecyclerView.java": """package androidx.recyclerview.widget;
                public class RecyclerView extends android.view.ViewGroup {
                    public RecyclerView(android.content.Context c) { super(c); }
                    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {}
                    public void setLayoutManager(LayoutManager manager) {}
                    public void setAdapter(Adapter<?> adapter) {}
                    public static class LayoutManager {}
                    public static class LayoutParams extends android.view.ViewGroup.LayoutParams {
                        public LayoutParams(int w, int h) { super(w, h); }
                    }
                    public static class ViewHolder {
                        public final android.view.View itemView;
                        public ViewHolder(android.view.View item) { itemView=item; }
                        public int getAdapterPosition() { return 0; }
                    }
                    public abstract static class Adapter<VH extends ViewHolder> {
                        public abstract VH onCreateViewHolder(android.view.ViewGroup parent, int type);
                        public abstract void onBindViewHolder(VH holder, int position);
                        public abstract int getItemCount();
                        public int getItemViewType(int position) { return 0; }
                        public void notifyDataSetChanged() {}
                    }
                }""",
            "androidx/recyclerview/widget/LinearLayoutManager.java": """package androidx.recyclerview.widget;
                public class LinearLayoutManager extends RecyclerView.LayoutManager {
                    public LinearLayoutManager(android.content.Context context) {}
                }""",
            "org/telegram/ui/ActionBar/Theme.java": """package org.telegram.ui.ActionBar;
                public class Theme {
                    public static final int key_windowBackgroundWhite=1, key_actionBarDefault=2;
                    public static int getColor(int key) { return 0; }
                }""",
            "org/telegram/ui/ActionBar/ActionBar.java": """package org.telegram.ui.ActionBar;
                public class ActionBar extends android.view.View {
                    public ActionBar(android.content.Context context) { super(context); }
                    public static int getCurrentActionBarHeight() { return 56; }
                    public void setBackButtonImage(int id) {}
                    public void setTitle(CharSequence title) {}
                    public void setBackgroundColor(int color) {}
                    public void setActionBarMenuOnItemClick(ActionBarMenuOnItemClick click) {}
                    public abstract static class ActionBarMenuOnItemClick {
                        public abstract void onItemClick(int id);
                    }
                }""",
            "org/telegram/ui/Cells/HeaderCell.java": """package org.telegram.ui.Cells;
                public class HeaderCell extends android.view.View {
                    public HeaderCell(android.content.Context c) { super(c); }
                    public void setText(CharSequence text) {}
                }""",
            "org/telegram/ui/Cells/TextCheckCell.java": """package org.telegram.ui.Cells;
                public class TextCheckCell extends android.view.View {
                    public TextCheckCell(android.content.Context c) { super(c); }
                    public void setTextAndValueAndCheck(String text, String value, boolean checked,
                            boolean multiline, boolean divider) {}
                }""",
            "org/telegram/ui/Cells/TextInfoPrivacyCell.java": """package org.telegram.ui.Cells;
                public class TextInfoPrivacyCell extends android.view.View {
                    public TextInfoPrivacyCell(android.content.Context c) { super(c); }
                    public void setText(CharSequence text) {}
                }""",
            "org/telegram/ui/Cells/TextSettingsCell.java": """package org.telegram.ui.Cells;
                public class TextSettingsCell extends android.view.View {
                    public TextSettingsCell(android.content.Context c) { super(c); }
                    public void setText(CharSequence text, boolean divider) {}
                }""",
            "org/telegram/ui/Components/RecyclerListView.java": """package org.telegram.ui.Components;
                public class RecyclerListView extends androidx.recyclerview.widget.RecyclerView {
                    public RecyclerListView(android.content.Context c) { super(c); }
                    public void setVerticalScrollBarEnabled(boolean value) {}
                    public void setSections() {}
                    public void setSectionsDrawBackground(boolean value) {}
                    public void setOnItemClickListener(ItemClickListener listener) {}
                    public static class Holder extends ViewHolder {
                        public Holder(android.view.View view) { super(view); }
                    }
                    public abstract static class SelectionAdapter extends Adapter<ViewHolder> {
                        public boolean isEnabled(ViewHolder holder) { return true; }
                    }
                    public interface ItemClickListener { void onClick(android.view.View view, int position); }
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
            sources += [source for source in (PLUGINS / "extera").glob("*.java")
                        if source.name != "ExteraTelegramHooks.java"]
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
