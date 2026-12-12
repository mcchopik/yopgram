"""Apply the Yopgram integration to the pinned, complete exteraGram checkout.

Run before Gradle, locally for source checks or on GitHub for Android builds.
The original plugin engine, SDK and plugin UI are never patched by this script.
"""

import argparse
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import xml.etree.ElementTree as ET
import zipfile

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
    # The bundled defaults use the fork's icon; upstream icon choices and feature names stay available.
    for icon in ("yopgram_icon_background.xml", "yopgram_icon_foreground.xml", "yopgram_icon_cyan_foreground.xml", "yopgram_icon_monochrome.xml"):
        copy("TMessagesProj/src/main/res/drawable/" + icon)
    for source in (ROOT / "TMessagesProj/src/main/res").glob("mipmap-*/*"):
        if source.name in ("ic_launcher.png", "ic_launcher_round.png"):
            destination = Path("TMessagesProj/src/main/res-appicons") / source.parent.name / source.name
            # Android identifies resources by name, regardless of the image format.
            (EXTERA / destination.with_suffix(".webp")).unlink(missing_ok=True)
            copy(str(source.relative_to(ROOT)), str(destination))
    for name in ("ic_launcher.xml", "ic_launcher_round.xml", "ic_launcher_beta.xml"):
        write("TMessagesProj/src/main/res-appicons/mipmap-anydpi-v26/" + name,
              '<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android"><background android:drawable="@drawable/yopgram_icon_background"/><foreground android:drawable="@drawable/yopgram_icon_foreground"/></adaptive-icon>')
    for image in ("yopgram_launcher_white.png", "yopgram_launcher_cyan.png"):
        original = ROOT / "TMessagesProj/src/main/res/drawable-nodpi" / image
        if original.is_file():
            copy(str(original.relative_to(ROOT)))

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
    with zipfile.ZipFile(ROOT / "third_party/yopgram-functions/bundle.zip") as archive:
        for entry in archive.infolist():
            if "/" in entry.filename or not entry.filename.endswith((".plugin", ".elyx")):
                raise ValueError("Unexpected feature archive entry")
            target = EXTERA / "TMessagesProj/src/main/assets/yopgram_features" / entry.filename
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_bytes(archive.read(entry))

    # Add a separate Yopgram entry alongside the original exteraGram preferences.
    path = JAVA + "org/telegram/ui/SettingsActivity.java"
    replace(path, 'items.add(UItem.asHeader(getString(R.string.SettingsHelp)));', 'items.add(SettingCell.Factory.of(280, IconBackgroundColors.CYAN.top, IconBackgroundColors.CYAN.bottom, R.drawable.settings_chat, "Yopgram"));\n        items.add(UItem.asShadow(null));\n        items.add(UItem.asHeader(getString(R.string.SettingsHelp)));')
    replace(path, 'case -1:\n                presentSettingFragment(new MainPreferencesActivity());', 'case 280:\n                presentSettingFragment(new YopgramSettingsActivity());\n                break;\n            case -1:\n                presentSettingFragment(new MainPreferencesActivity());')
    path = JAVA + "com/exteragram/messenger/preferences/MainPreferencesActivity.kt"
    replace(path, 'items.add(UItem.asHeader(getString(R.string.Links)))', 'items.add(UItem.asButton(280, "Yopgram"))\n        items.add(UItem.asHeader(getString(R.string.Links)))')
    # That screen dispatches by enum; use a dedicated ID before its original dispatch.
    replace(path, 'if (item.id <= 0 || item.id > PreferenceItem.entries.size) return\n', 'if (item.id == 280) { presentFragment(org.telegram.ui.YopgramSettingsActivity()); return }\n        if (item.id <= 0 || item.id > PreferenceItem.entries.size) return\n')

    path = JAVA + "org/telegram/ui/Adapters/DialogsAdapter.java"
    replace(path, 'new DialogCell(parentFragment, mContext, true, false, currentAccount, null)', 'new org.telegram.ui.Cells.ExpressiveDialogCell(parentFragment, mContext, currentAccount)', count=2)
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
    replace(path, 'public View backgroundView;', 'public View backgroundView;\n    private YopgramSnowView yopgramSnowView;')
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
    replace(path, 'recordingGuid = guid;\n            recordingAudio.file_reference', 'recordingGuid = guid;\n            org.telegram.messenger.YopgramLiveTranscription.begin(currentAccount, guid, sampleRate);\n            recordingAudio.file_reference')
    replace(path, 'audioRecorderV2Active = true;', 'audioRecorderV2Active = true;\n        org.telegram.messenger.YopgramLiveTranscription.begin(currentAccount, guid, 48000);')
    replace(path, 'audioRecorderV2Stopping = true;\n        setSendAfterDone', 'audioRecorderV2Stopping = true;\n        org.telegram.messenger.YopgramLiveTranscription.finish();\n        setSendAfterDone')
    replace(path, 'private void stopRecordingInternal(final int send, boolean notify, int scheduleDate, boolean once, long payStars) {', 'private void stopRecordingInternal(final int send, boolean notify, int scheduleDate, boolean once, long payStars) {\n        org.telegram.messenger.YopgramLiveTranscription.finish();')
    path = JAVA + "org/telegram/utils/recorder/audio/AudioCapture.java"
    replace(path, 'chunk.limit(bytesRead);', 'chunk.limit(bytesRead);\n            org.telegram.messenger.YopgramLiveTranscription.offer(chunk, bytesRead, SAMPLE_RATE);')
    path = JAVA + "org/telegram/ui/Components/ChatActivityEnterView.java"
    replace(path, 'public void didReceivedNotification(int id, int account, Object... args) {', 'public void didReceivedNotification(int id, int account, Object... args) {\n        if (id == NotificationCenter.recordStarted && (Integer) args[0] == recordingGuid && (Boolean) args[1]) {\n            org.telegram.messenger.YopgramLiveTranscription.bind(this, recordingGuid);\n        }\n        if ((id == NotificationCenter.recordStopped || id == NotificationCenter.recordStartError) && (Integer) args[0] == recordingGuid) {\n            org.telegram.messenger.YopgramLiveTranscription.unbind(this);\n        }')

    path = JAVA + "org/telegram/messenger/DownloadController.java"
    replace(path, 'downloadingFiles.add(0, parentObject);', 'downloadingFiles.add(0, parentObject);\n                YopgramDownloadsService.start();')

    write("YOPGRAM_UPSTREAM.json", json.dumps({"exteraGram": REVISION, "telegramUpdates": "4a0740dc2a41e53bbb563eee9dafdcf3999bb8d7", "features": ["live voice transcription with Telegram transcript merging", "round-video frame-rate fixes"]}, indent=2) + "\n")

    manifest = EXTERA / "TMessagesProj/src/main/AndroidManifest.xml"
    text = manifest.read_text().replace('</application>', '<service android:name="org.telegram.messenger.YopgramUpdateService" android:exported="false" android:stopWithTask="false" android:foregroundServiceType="dataSync" />\n        <service android:name="org.telegram.messenger.YopgramDownloadsService" android:exported="false" android:stopWithTask="false" android:foregroundServiceType="dataSync" />\n    </application>')
    manifest.write_text(text)
    for path in ("TMessagesProj/src/main/AndroidManifest.xml", "TMessagesProj/config/debug/AndroidManifest.xml", "TMessagesProj/config/release/AndroidManifest.xml"):
        replace(path, 'android:label="@string/exteraAppName"', 'android:label="@string/AppName"')
    # The launcher aliases and the default icon must refer to the installed fork identity.
    path = "TMessagesProj/src/main/AndroidManifest-appicons.xml"
    target = EXTERA / path
    target.write_text(target.read_text().replace('android:name="com.exteragram.messenger.', 'android:name="org.telegram.messenger.beta.'))
    path = JAVA + "com/exteragram/messenger/appicons/GeneratedAppIcons.java"
    target = EXTERA / path
    target.write_text(target.read_text().replace('"com.exteragram.messenger.', '"org.telegram.messenger.beta.'))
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
