"""Apply the Yopgram integration to the pinned, complete exteraGram checkout.

Run before Gradle, locally for source checks or on GitHub for Android builds.
The original plugin engine, SDK and plugin UI are never patched by this script.
"""

import argparse
import json
import os
from pathlib import Path
import shutil
import subprocess
from prepare_ui import prepare_ui
from prepare_recording import prepare_recording

ROOT = Path(__file__).resolve().parent.parent
EXTERA = ROOT / "extera"
JAVA = "TMessagesProj/src/main/java/"
REVISION = "b4d852f48f2734a0bee1a74a0939be621612262a"


def replace(path, before, after, count=1):
    target = EXTERA / path
    source = target.read_text()
    actual = source.count(before)
    if actual != count:
        raise ValueError(f"{path}: expected {count} integration anchors, found {actual}: {before[:80]}")
    target.write_text(source.replace(before, after))


def write(path, source):
    target = EXTERA / path
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_text(source)


def copy(path, destination=None):
    target = EXTERA / (destination or path)
    target.parent.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(ROOT / path, target)


def method(path, declaration, replacement):
    target = EXTERA / path
    source = target.read_text()
    start = source.index(declaration)
    body = source.index("{", start)
    depth, end = 1, body + 1
    while depth:
        depth += (source[end] == "{") - (source[end] == "}")
        end += 1
    target.write_text(source[:start] + replacement + source[end:])


def prepare_firebase():
    path = JAVA + 'org/telegram/messenger/ApplicationLoader.java'
    method(path, 'private void initFirebase()', '''private void initFirebase() {
        AndroidUtilities.runOnUIThread(() -> {
            firebaseAnalytics = YopgramFirebase.optional(() -> {
                FirebaseAnalytics analytics = FirebaseAnalytics.getInstance(this);
                analytics.setAnalyticsCollectionEnabled(ExteraConfig.getUseGoogleAnalytics());
                return analytics;
            });
            firebaseCrashlytics = YopgramFirebase.optional(() -> {
                FirebaseCrashlytics reports = FirebaseCrashlytics.getInstance();
                reports.setCustomKey("app_flavor", BuildVars.IS_LITE_VERSION ? "lite" : "full");
                reports.setCrashlyticsCollectionEnabled(ExteraConfig.getUseGoogleCrashlytics());
                return reports;
            });
        });
    }''')
    path = JAVA + 'org/telegram/messenger/PushListenerController.java'
    replace(path, 'import com.google.firebase.FirebaseApp;\n', '')
    replace(path, '''FirebaseApp.initializeApp(ApplicationLoader.applicationContext);
                    FirebaseMessaging.getInstance().getToken()''', '''final var request = YopgramFirebase.optional(() -> FirebaseMessaging.getInstance().getToken());
                    if (request == null) {
                        SharedConfig.pushStringGetTimeEnd = SystemClock.elapsedRealtime();
                        SharedConfig.pushStringStatus = "__FIREBASE_FAILED__";
                        PushListenerController.sendRegistrationToServer(getPushType(), null);
                        return;
                    }
                    request''')
    path = JAVA + 'org/telegram/messenger/FirebasePhoneNumberVerificationHelper.java'
    replace(path, 'getFpnvInstance().getVerificationSupportInfo()\n            .addOnSuccessListener', '''final var request = YopgramFirebase.optional(() -> getFpnvInstance().getVerificationSupportInfo());
        if (request == null) {
            callback.run(Collections.emptyList());
            return;
        }
        request.addOnSuccessListener''')
    path = JAVA + 'org/telegram/ui/LaunchActivity.java'
    replace(path, 'FirebaseUserActions.getInstance(this).end(assistAction);',
            'org.telegram.messenger.YopgramFirebase.optional(() -> FirebaseUserActions.getInstance(this).end(assistAction));', count=2)
    replace(path, 'req.settings.allow_app_hash = req.settings.allow_firebase = PushListenerController.GooglePushListenerServiceProvider.INSTANCE.hasServices();', '''req.settings.allow_app_hash = PushListenerController.GooglePushListenerServiceProvider.INSTANCE.hasServices();
                                req.settings.allow_firebase = req.settings.allow_app_hash && !TextUtils.isEmpty(BuildVars.SAFETYNET_KEY);''')
    path = JAVA + 'com/exteragram/messenger/preferences/OtherPreferencesActivity.kt'
    replace(path, '''        items.add(UItem.asHeader("Google"))
        items.add(uCheck(OtherItem.CRASHLYTICS, "Crashlytics", useGoogleCrashlytics, icon = R.drawable.msg_report, linkAlias = "crashlytics"))
        items.add(uCheck(OtherItem.ANALYTICS, "Analytics", useGoogleAnalytics, icon = R.drawable.msg_data, linkAlias = "analytics"))
        items.add(UItem.asShadow(getString(R.string.AnalyticsInfo)))''', '''        val reports = ApplicationLoader.getFirebaseCrashlytics() != null
        val analytics = ApplicationLoader.getFirebaseAnalytics() != null
        if (reports || analytics) {
            items.add(UItem.asHeader("Google"))
            if (reports) items.add(uCheck(OtherItem.CRASHLYTICS, "Crashlytics", useGoogleCrashlytics, icon = R.drawable.msg_report, linkAlias = "crashlytics"))
            if (analytics) items.add(uCheck(OtherItem.ANALYTICS, "Analytics", useGoogleAnalytics, icon = R.drawable.msg_data, linkAlias = "analytics"))
            items.add(UItem.asShadow(getString(R.string.AnalyticsInfo)))
        }''')


def prepare_plugin_startup():
    # The installed APK adds an ABI suffix to the base BuildConfig version code.
    # exteraGram's bundled SDK uses the final app build code to select its runtime.
    replace(JAVA + 'org/telegram/messenger/BuildVars.java',
            'BUILD_VERSION = BuildConfig.VERSION_CODE;',
            'BUILD_VERSION = BuildConfig.VERSION_CODE < 65819 ? BuildConfig.VERSION_CODE * 10 + 9 : BuildConfig.VERSION_CODE;')

    path = 'TMessagesProj/src/full/java/com/exteragram/messenger/plugins/PythonPluginsEngine.kt'
    replace(path, 'sdkInitialized = sdkInfo.callAttr("__start__")?.toBoolean() == true\n            val sdkVersion', '''sdkInitialized = sdkInfo.callAttr("__start__")?.toBoolean() == true
            if (!sdkInitialized) {
                val startupError = sdkInfo["__startup_error__"]?.toString()
                if (!startupError.isNullOrBlank()) {
                    FileLog.e("Python plugin SDK startup failed: $startupError")
                }
            }
            val sdkVersion''')
    replace(path, '            var pluginInstance = pluginInstances[pluginId]', '''            if (enabled && !sdkInitialized) {
                val error = Updater.getStateString()?.toString() ?: "Python plugin SDK is not initialized"
                AndroidUtilities.runOnUIThread { callback?.run(error) }
                return
            }
            var pluginInstance = pluginInstances[pluginId]''')

    path = 'TMessagesProj/src/full/java/com/exteragram/messenger/plugins/PluginsController.kt'
    replace(path, '''                if (lifecycleGeneration.get() == generation && !stopping) {
                    initialized = true
                }''', '''                if (lifecycleGeneration.get() == generation && !stopping) {
                    initialized = engines.all { engine ->
                        try {
                            engine.isEngineAvailable()
                        } catch (error: Throwable) {
                            FileLog.e("Failed to check plugin engine availability", error)
                            false
                        }
                    }
                }''')


def prepare_icons():
    res = 'TMessagesProj/src/main/res/'
    for icon in ('yopgram_icon_background.xml', 'yopgram_icon_foreground.xml', 'yopgram_icon_cyan_foreground.xml', 'yopgram_icon_monochrome.xml'):
        copy(res + 'drawable/' + icon)
    for color, original in (('white', 'ic_launcher'), ('cyan', 'icon_4_launcher')):
        copy(res + f'drawable-nodpi/yopgram_launcher_{color}.png')
        copy(res + f'mipmap-anydpi-v26/{original}.xml', res + f'mipmap-anydpi-v26/yopgram_{color}.xml')
        for density in ('mdpi', 'hdpi', 'xhdpi', 'xxhdpi', 'xxxhdpi'):
            source = res + f'mipmap-{density}/{original}.png'
            copy(source, res + f'mipmap-{density}/yopgram_{color}.png')
            if color == 'white':
                # Telegram's non-adaptive icon is used by Contacts, accounts, VoIP and notifications.
                (EXTERA / res / f'drawable-{density}/ic_launcher_dr.webp').unlink()
                copy(source, res + f'drawable-{density}/ic_launcher_dr.png')

    # Keep the Beta 53 DefaultIcon component, so an existing selection survives an upgrade.
    for variant, original in (('debug', 'ic_launcher_beta'), ('release', 'ic_launcher')):
        path = f'TMessagesProj/config/{variant}/AndroidManifest.xml'
        replace(path, f'"@mipmap/{original}"', '"@mipmap/yopgram_white"', count=2)
        write(f'TMessagesProj/src/{variant}/res/values/yopgram_launcher.xml',
              f'<resources><item type="mipmap" name="extera_original_launcher">@mipmap/{original}</item></resources>\n')
    path = 'TMessagesProj/src/main/AndroidManifest.xml'
    target = EXTERA / path
    target.write_text(target.read_text().replace('"@mipmap/ic_launcher"', '"@mipmap/yopgram_white"')
                      .replace('"@mipmap/ic_launcher_round"', '"@mipmap/yopgram_white"'))

    path = 'TMessagesProj/src/main/AndroidManifest-appicons.xml'
    target = EXTERA / path
    text = target.read_text().replace('android:name="com.exteragram.messenger.', 'android:name="org.telegram.messenger.beta.')
    start = text.index('        <activity-alias')
    end = text.index('</activity-alias>', start) + len('</activity-alias>')
    default = text[start:end]
    aliases = [default]
    for component, icon in (('AquaIcon', 'yopgram_cyan'), ('ExteraIcon', 'extera_original_launcher')):
        aliases.append(default.replace('.DefaultIcon"', f'.{component}"').replace('android:enabled="true"',
                       f'android:enabled="false"\n            android:icon="@mipmap/{icon}"\n            android:roundIcon="@mipmap/{icon}"'))
    target.write_text(text[:start] + '\n\n'.join(aliases) + text[end:])
    path = JAVA + 'com/exteragram/messenger/appicons/GeneratedAppIcons.java'
    target = EXTERA / path
    target.write_text(target.read_text().replace('"com.exteragram.messenger.', '"org.telegram.messenger.beta.'))
    replace(path, 'AppIcon.of("default", "org.telegram.messenger.beta.DefaultIcon",', '''AppIcon.of("yopgram", "org.telegram.messenger.beta.DefaultIcon", "always", 0, "Yopgram", 0, null, 0, null, null, R.drawable.yopgram_icon_background, false, R.drawable.yopgram_launcher_white, R.drawable.yopgram_icon_monochrome),
            AppIcon.of("yopgram_cyan", "org.telegram.messenger.beta.AquaIcon", "always", 0, "Yopgram Aqua", 0, null, 0, null, null, R.drawable.yopgram_icon_background, false, R.drawable.yopgram_launcher_cyan, R.drawable.yopgram_icon_monochrome),
            AppIcon.of("default", "org.telegram.messenger.beta.ExteraIcon",''')
    path = JAVA + 'com/exteragram/messenger/appicons/AppIconController.java'
    replace(path, 'findById(AppIcon.DEFAULT_ID)', 'findById("yopgram")')
    replace(path, '&& icon.isDefault();', '&& icon == getDefaultIcon();')


def prepare():
    actual = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=EXTERA, text=True).strip()
    if actual != REVISION:
        raise ValueError("The exteraGram checkout must match the pinned revision")
    marker = EXTERA / ".yopgram-prepared"
    if marker.exists():
        raise ValueError("Integration already applied; restore the disposable extera checkout before repeating")

    # Keep the migration repeatable while preserving the original source checkout as a submodule.
    # All additions are under this checkout and are reconstructed from tracked integration files.

    # Keep application and update identity, signing, build provenance and the complete upstream source.
    replace("gradle.properties", "APP_PACKAGE=com.exteragram.messenger", "APP_PACKAGE=org.telegram.messenger.beta")
    replace("TMessagesProj/build.gradle", 'compileSdkVersion 37', 'compileSdkVersion 37\n    compileSdkMinor 2')
    replace("baselineprofile/build.gradle", 'compileSdkVersion 37', 'compileSdkVersion 37\n    compileSdkMinor 2')
    copy("gradle/wrapper/gradle-wrapper.jar")
    replace("build.gradle", 'id("com.chaquo.python") version "17.0.2" apply false', '// Chaquopy is supplied by the buildscript classpath.')
    replace("build.gradle", "classpath 'com.android.tools.build:gradle:9.1.1'", "classpath 'com.android.tools.build:gradle:9.1.1'\n        classpath 'com.chaquo.python:gradle:17.2.0'")
    replace("TMessagesProj/build.gradle", "version = '4.0.0+'", "version = '3.22.1'")
    replace("TMessagesProj/build.gradle", 'storeFile file("config/exteraGram.jks")', 'storeFile file("../../TMessagesProj/config/release.keystore")')
    for field, property_name in (("STORE_PASSWORD", "RELEASE_STORE_PASSWORD"), ("ALIAS", "RELEASE_KEY_ALIAS"), ("PASSWORD", "RELEASE_KEY_PASSWORD")):
        replace("TMessagesProj/build.gradle", f'localProperties.getProperty("SIGNING_KEY_{field}")', f'providers.gradleProperty("{property_name}").get()')
    replace("TMessagesProj/build.gradle", 'output.outputFileName.set("exteraGram-${appTypeFlavorName}-${buildTypePrefix}${abi}-${formattedDate}.apk")', 'output.outputFileName.set("yopgram.apk")')
    replace("TMessagesProj/build.gradle", "id 'com.google.gms.google-services'", "// API keys are supplied by the Yopgram CI environment.")
    replace("TMessagesProj/build.gradle", "apply plugin: 'com.google.gms.google-services'", "// Google Services configuration is optional for this independent application.")
    replace("TMessagesProj/build.gradle", 'apply from: "$projectDir/gradle/extera-python.gradle"', 'apply from: "$projectDir/gradle/extera-python.gradle"\napply from: "$rootDir/../tools/extera-integration.gradle"')
    replace("TMessagesProj/build.gradle", 'ndk.abiFilters "armeabi-v7a", "arm64-v8a"', 'ndk.abiFilters "arm64-v8a"', count=2)
    replace("TMessagesProj/build.gradle", 'id \'com.google.firebase.crashlytics\'', '// Crash reporting uses the fork configuration when available.')
    replace("TMessagesProj/build.gradle", "apply plugin: 'com.google.firebase.crashlytics'", '// No upstream crash-reporting credentials are shipped.')
    write("API_KEYS", "APP_ID=" + os.environ.get("TG_API_ID", "12345") + '\nAPP_HASH="' + os.environ.get("TG_API_HASH", "0" * 32) + '"\nMAPS_V2_API=""\n')
    prepare_firebase()
    prepare_plugin_startup()
    prepare_icons()

    # Copy only independent Yopgram components, using exteraGram for overlapping settings.
    for name in ("YopgramConfig.java", "YopgramUpdater.java", "YopgramApkDownloader.java", "YopgramUpdateService.java", "YopgramDownloadsService.java"):
        copy(JAVA + "org/telegram/messenger/" + name)
    copy(JAVA + "org/telegram/ui/Dictation/DictationTranscript.java")
    for name in ("ExpressiveDialogCell.java",):
        copy(JAVA + "org/telegram/ui/Cells/" + name)
    for name in ("ExpressiveScrollAnimator.java", "SnowDrift.java", "YopgramSnow.java", "YopgramSnowView.java"):
        copy(JAVA + "org/telegram/ui/Components/" + name)
    copy(JAVA + "org/telegram/ui/Components/yopgram/YopgramUpdateSheet.java")
    for source in (ROOT / "integration/src/main").rglob("*"):
        if source.is_file():
            copy(str(source.relative_to(ROOT)), "TMessagesProj/src/main/" + str(source.relative_to(ROOT / "integration/src/main")))
    for source in (ROOT / "integration/src/full").rglob("*"):
        if source.is_file():
            copy(str(source.relative_to(ROOT)), "TMessagesProj/src/full/" + str(source.relative_to(ROOT / "integration/src/full")))
    path = JAVA + "com/exteragram/messenger/ExteraConfig.kt"
    replace(path, 'if (configLoaded) return', 'if (configLoaded) return\n        org.telegram.messenger.YopgramMigration.migrate()')
    prepare_ui(EXTERA, JAVA, replace)
    prepare_recording(JAVA, replace)
    plugin_dir = 'buildSrc/src/main/kotlin/org/telegram/plugin/'
    for plugin in ('TelegramBuildPlugin.kt', 'TelegramBuildAppPlugin.kt'):
        replace(plugin_dir + plugin, 'include("values-*/extera.xml")', 'include("values-*/extera.xml")\n                            include("values-*/yopgram_integration.xml")')
    replace(plugin_dir + 'TelegramBuildAppPlugin.kt', 'include("extera.xml")', 'include("extera.xml")\n                            include("yopgram_integration.xml")')

    # Add a separate Yopgram entry alongside the original exteraGram preferences.
    path = JAVA + "org/telegram/ui/SettingsActivity.java"
    replace(path, 'items.add(UItem.asHeader(getString(R.string.SettingsHelp)));', 'items.add(SettingCell.Factory.of(280, IconBackgroundColors.CYAN.top, IconBackgroundColors.CYAN.bottom, R.drawable.settings_chat, "Yopgram"));\n        items.add(UItem.asShadow(null));\n        items.add(UItem.asHeader(getString(R.string.SettingsHelp)));')
    replace(path, 'case -1:\n                presentSettingFragment(new MainPreferencesActivity());', 'case 280:\n                presentSettingFragment(new YopgramSettingsActivity());\n                break;\n            case -1:\n                presentSettingFragment(new MainPreferencesActivity());')
    path = JAVA + "com/exteragram/messenger/preferences/MainPreferencesActivity.kt"
    replace(path, 'items.add(UItem.asHeader(getString(R.string.Links)))', 'items.add(UItem.asButton(280, "Yopgram"))\n        items.add(UItem.asHeader(getString(R.string.Links)))')
    # That screen dispatches by enum; use a dedicated ID before its original dispatch.
    replace(path, 'if (item.id <= 0 || item.id > PreferenceItem.entries.size) return\n', 'if (item.id == 280) { presentFragment(org.telegram.ui.YopgramSettingsActivity()); return }\n        if (item.id <= 0 || item.id > PreferenceItem.entries.size) return\n')

    path = JAVA + "org/telegram/ui/Adapters/DialogsAdapter.java"
    replace(path, 'new DialogCell(parentFragment, mContext, true, false, currentAccount, null)', '''org.telegram.messenger.YopgramConfig.ios()
                    ? new org.telegram.ui.Cells.IosDialogCell(parentFragment, mContext, true, false, currentAccount, null)
                    : new org.telegram.ui.Cells.ExpressiveDialogCell(parentFragment, mContext, currentAccount)''', count=2)
    replace(path, 'DialogCell cell = (DialogCell) holder.itemView;\n                    cell.isHiddenInCommunity', 'DialogCell cell = (DialogCell) holder.itemView;\n                    if (cell instanceof org.telegram.ui.Cells.ExpressiveDialogCell) {\n                        Object previous = i > 0 ? getItem(i - 1) : null;\n                        ((org.telegram.ui.Cells.ExpressiveDialogCell) cell).setListShape(dialog.id,\n                                !(previous instanceof TLRPC.Dialog) || previous instanceof TLRPC.TL_dialogFolder,\n                                nextDialog == null, dialog.pinned, dialog instanceof TLRPC.TL_dialogFolder);\n                    }\n                    cell.isHiddenInCommunity')
    path = JAVA + "org/telegram/ui/Cells/DialogCell.java"
    replace(path, 'public class DialogCell extends BaseCell implements StoriesListPlaceProvider.AvatarOverlaysView, Theme.Colorable {', 'public class DialogCell extends BaseCell implements StoriesListPlaceProvider.AvatarOverlaysView, Theme.Colorable {\n    protected boolean usesExpressiveSurface() { return false; }')
    replace(path, 'if (isSelected) {\n            rect.set(0, 0,', 'if (isSelected && !usesExpressiveSurface()) {\n            rect.set(0, 0,')
    before = 'final TextPaint timeTextPaint = getTimeTextPaint();'
    replace(path, before, before + '\n                if (usesExpressiveSurface() && !getIsPinned()) {\n                    int alpha = timeTextPaint.getAlpha();\n                    timeTextPaint.setAlpha(24);\n                    float cy = timeLayout.getHeight() / 2f;\n                    canvas.drawRoundRect(-dp(6), cy - dp(11), timeLayout.getWidth() + dp(6), cy + dp(11), dp(11), dp(11), timeTextPaint);\n                    timeTextPaint.setAlpha(alpha);\n                }')
    path = JAVA + "org/telegram/ui/Components/RecyclerListView.java"
    replace(path, 'private boolean capturing;', 'private boolean capturing;\n    private final ExpressiveScrollAnimator yopgramMotion = new ExpressiveScrollAnimator(this);')
    replace(path, 'super.onChildAttachedToWindow(child);', 'super.onChildAttachedToWindow(child);\n        yopgramMotion.onAttach(child);')
    replace(path, 'protected void onDetachedFromWindow() {\n        super.onDetachedFromWindow();', 'protected void onDetachedFromWindow() {\n        yopgramMotion.clear();\n        super.onDetachedFromWindow();')
    method(path, 'public boolean drawChild(Canvas canvas, View child, long drawingTime)', '''public boolean drawChild(Canvas canvas, View child, long drawingTime) {
        int motionSave = yopgramMotion.beforeDraw(canvas, child);
        try {
            if (sectionsItemDecoration != null && child != draggingChild) {
                int save = canvas.save();
                clipChild(canvas, child);
                boolean result = super.drawChild(canvas, child, drawingTime);
                canvas.restoreToCount(save);
                return result;
            }
            return super.drawChild(canvas, child, drawingTime);
        } finally {
            if (motionSave != 0) canvas.restoreToCount(motionSave);
        }
    }

    @Override
    public void onChildDetachedFromWindow(View child) {
        yopgramMotion.onDetach(child);
        super.onChildDetachedFromWindow(child);
    }''')

    # Snow is a separate wallpaper display list. Original Telegram blur code is not modified.
    path = JAVA + "org/telegram/ui/Components/SizeNotifierFrameLayout.java"
    replace(path, 'public View backgroundView;', '''public View backgroundView;
    protected YopgramSnowView yopgramSnowView;

    @Override public boolean dispatchTouchEvent(android.view.MotionEvent event) {
        if (yopgramSnowView != null) yopgramSnowView.observeTouch(event);
        return super.dispatchTouchEvent(event);
    }''')
    replace(path, 'addView(backgroundView = new BackgroundView(getContext()), 0, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));', 'addView(backgroundView = new BackgroundView(getContext()), 0, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));\n            yopgramSnowView = new YopgramSnowView(getContext());\n            addView(yopgramSnowView, 1, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));\n            yopgramSnowView.setActive(!paused);\n            yopgramSnowView.setBottomInset(bottomClip);')
    replace(path, 'paused = true;\n    }', 'paused = true;\n        if (yopgramSnowView != null) yopgramSnowView.setActive(false);\n    }')
    replace(path, 'paused = false;\n    }', 'paused = false;\n        if (yopgramSnowView != null) yopgramSnowView.setActive(true);\n    }')
    replace(path, 'bottomClip = value;', 'bottomClip = value;\n            if (yopgramSnowView != null) yopgramSnowView.setBottomInset(value);')
    replace(path, 'if (backgroundView != null && Theme.canStartHolidayAnimation() && LiteMode.isEnabled(LiteMode.FLAG_CHAT_BACKGROUND))', 'if (backgroundView != null && !YopgramSnow.isEnabled() && Theme.canStartHolidayAnimation() && LiteMode.isEnabled(LiteMode.FLAG_CHAT_BACKGROUND))')

    path = JAVA + "org/telegram/ui/LaunchActivity.java"
    method(path, 'public void checkAppUpdate(boolean force, Browser.Progress progress)', '''public void checkAppUpdate(boolean force, Browser.Progress progress) {
        if (force) {
            BaseFragment fragment = getLastFragment();
            if (fragment != null) fragment.presentFragment(new YopgramSettingsActivity(true));
        }
        if (progress != null) progress.end();
    }''')
    replace(path, 'if (intent != null && IntentsController.INSTANCE.handleIntent(intent)) return true;', 'if (intent != null && intent.getBooleanExtra("yopgram_update", false)) {\n            BaseFragment fragment = getLastFragment();\n            if (fragment != null) fragment.presentFragment(new YopgramSettingsActivity(true));\n            return true;\n        }\n        if (intent != null && IntentsController.INSTANCE.handleIntent(intent)) return true;')

    # Small, compatible fixes from Telegram 13.4.6. The extera camera customizations remain in place.
    path = JAVA + "org/telegram/utils/recorder/round/RoundVideoCameraController.java"
    replace(path, 'return first.frameRate == second.frameRate;', 'return first.frameRate == second.frameRate\n                && first.frameRate != RoundVideoSession.FrameRate.FPS_60;')
    replace(path, 'int minimumFps = targetFps > 30 ? targetFps / 2 : 1;', 'int minimumFps = targetFps / 2;')
    replace(path, 'Range<Integer> variable = null;', 'Range<Integer> variable = null;\n        Range<Integer> lowVariable = null;')
    replace(path, 'if (narrowest == null\n', 'if (targetFps <= 30 && range.getUpper() == targetFps && range.getLower() < minimumFps\n                    && (lowVariable == null || range.getLower() > lowVariable.getLower())) lowVariable = range;\n            if (narrowest == null\n')
    replace(path, 'return variable != null ? variable : narrowest;', 'return variable != null ? variable : lowVariable != null ? lowVariable : narrowest;')

    # Live recognition uses the recorder's existing PCM stream; never opens a competing microphone.
    path = JAVA + "org/telegram/messenger/MediaController.java"
    replace(path, 'int len = audioRecorder.read(buffer, buffer.capacity());', 'int len = audioRecorder.read(buffer, buffer.capacity());\n                org.telegram.messenger.YopgramLiveTranscription.offer(buffer, len, sampleRate);')
    anchor = 'recordQueue.postRunnable(recordRunnable);\n            AndroidUtilities.runOnUIThread(() -> {\n                recordStartRunnable = null;'
    replace(path, anchor, 'YopgramLiveTranscription.begin(currentAccount, guid, sampleRate);\n            ' + anchor)
    replace(path, 'private void resetAudioRecorderV2State() {', 'private void resetAudioRecorderV2State() {\n        YopgramLiveTranscription.finish();')
    replace(path, 'audioRecorderV2Active = true;', 'audioRecorderV2Active = true;\n        org.telegram.messenger.YopgramLiveTranscription.begin(currentAccount, guid, 48000);')
    replace(path, 'audioRecorderV2Stopping = true;\n        setSendAfterDone', 'audioRecorderV2Stopping = true;\n        org.telegram.messenger.YopgramLiveTranscription.finish();\n        setSendAfterDone')
    replace(path, 'private void stopRecordingInternal(final int send, boolean notify, int scheduleDate, boolean once, long payStars) {', 'private void stopRecordingInternal(final int send, boolean notify, int scheduleDate, boolean once, long payStars) {\n        org.telegram.messenger.YopgramLiveTranscription.finish();')
    path = JAVA + "org/telegram/utils/recorder/audio/AudioCapture.java"
    replace(path, 'chunk.limit(bytesRead);', 'chunk.limit(bytesRead);\n            org.telegram.messenger.YopgramLiveTranscription.offer(chunk, bytesRead, SAMPLE_RATE);')
    path = JAVA + "org/telegram/ui/Components/ChatActivityEnterView.java"
    replace(path, 'public void onDestroy() {', 'public void onDestroy() {\n        org.telegram.messenger.YopgramLiveTranscription.unbind(this);')
    replace(path, 'public void didReceivedNotification(int id, int account, Object... args) {', 'public void didReceivedNotification(int id, int account, Object... args) {\n        if (id == NotificationCenter.recordStarted && (Integer) args[0] == recordingGuid && (Boolean) args[1]) {\n            org.telegram.messenger.YopgramLiveTranscription.bind(this, recordingGuid);\n        }\n        if ((id == NotificationCenter.recordStopped || id == NotificationCenter.recordStartError) && (Integer) args[0] == recordingGuid) {\n            org.telegram.messenger.YopgramLiveTranscription.unbind(this);\n        }')

    path = JAVA + "org/telegram/messenger/DownloadController.java"
    replace(path, 'downloadingFiles.add(0, parentObject);', 'downloadingFiles.add(0, parentObject);\n                YopgramDownloadsService.start();')

    write("YOPGRAM_UPSTREAM.json", json.dumps({"exteraGram": REVISION, "telegramUpdates": "4a0740dc2a41e53bbb563eee9dafdcf3999bb8d7", "features": ["live voice transcription with Telegram transcript merging", "round-video frame-rate fixes"]}, indent=2) + "\n")

    manifest = EXTERA / "TMessagesProj/src/main/AndroidManifest.xml"
    text = manifest.read_text().replace('</application>', '<service android:name="org.telegram.messenger.YopgramUpdateService" android:exported="false" android:stopWithTask="false" android:foregroundServiceType="dataSync" />\n        <service android:name="org.telegram.messenger.YopgramDownloadsService" android:exported="false" android:stopWithTask="false" android:foregroundServiceType="dataSync" />\n    </application>')
    manifest.write_text(text)
    for path in ("TMessagesProj/src/main/AndroidManifest.xml", "TMessagesProj/config/debug/AndroidManifest.xml", "TMessagesProj/config/release/AndroidManifest.xml"):
        replace(path, 'android:label="@string/exteraAppName"', 'android:label="@string/AppName"')
    # Fork branding is confined to the app label; source and individual function names are preserved.
    for values in (EXTERA / "TMessagesProj/src/main/res").glob("values*"):
        for xml in values.glob("*.xml"):
            text = xml.read_text()
            import re
            text = re.sub(r'(<string name="AppName"[^>]*>)[^<]*(</string>)', r'\1Yopgram\2', text)
            xml.write_text(text)
    marker.write_text(REVISION + "\n")
    print("Prepared complete exteraGram source with Yopgram integration; plugin sources unchanged")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.parse_args()
    prepare()
