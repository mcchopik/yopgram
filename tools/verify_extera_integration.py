"""Verify pinned exteraGram integration and the narrow plugin SDK startup guard."""

from pathlib import Path
import os
import re
import subprocess
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parent.parent
EXTERA = Path(os.environ.get("YOPGRAM_EXTERA_DIR", str(ROOT / "extera"))).resolve()


def verify():
    protected = ("plugins-pysdk",
                 "TMessagesProj/src/main/java/org/telegram/ui/Components/blur3",
                 "TMessagesProj/src/main/java/org/telegram/utils/glass", "TMessagesProj/src/main/res-appicons")
    changes = subprocess.check_output(["git", "diff", "--name-only", "HEAD", "--", *protected], cwd=EXTERA, text=True)
    if changes.strip():
        raise ValueError("Protected exteraGram files were modified: " + changes)
    plugin_root = "TMessagesProj/src/full/java/com/exteragram/messenger/plugins"
    plugin_changes = subprocess.check_output(["git", "diff", "--name-only", "HEAD", "--", plugin_root], cwd=EXTERA, text=True).splitlines()
    allowed_plugin_changes = {
        plugin_root + "/PythonPluginsEngine.kt",
        plugin_root + "/PluginsController.kt",
    }
    if not set(plugin_changes) <= allowed_plugin_changes:
        raise ValueError("Unexpected plugin-system modifications: " + ", ".join(plugin_changes))
    for directory in (EXTERA / "TMessagesProj/src/main/res-appicons").glob("mipmap-*"):
        resources = {}
        for path in directory.iterdir():
            if not path.is_file():
                continue
            name = path.name.split(".", 1)[0]
            if name in resources:
                raise ValueError(f"Duplicate launcher resource: {resources[name]} and {path}")
            resources[name] = path
    manifest = ET.parse(EXTERA / "TMessagesProj/src/main/AndroidManifest.xml").getroot()
    android = "{http://schemas.android.com/apk/res/android}"
    for path in ("TMessagesProj/src/main/AndroidManifest.xml", "TMessagesProj/config/debug/AndroidManifest.xml", "TMessagesProj/config/release/AndroidManifest.xml"):
        application = ET.parse(EXTERA / path).getroot().find("application")
        if application is None or application.get(android + "label") != "@string/AppName":
            raise ValueError("Application label must match across build manifests: " + path)
    service = manifest.find("application/service[@" + android + "name='org.telegram.messenger.YopgramUpdateService']")
    if service is None or service.get(android + "stopWithTask") != "false":
        raise ValueError("Update transfer must outlive the activity task")
    main = EXTERA / 'TMessagesProj/src/main'
    if (main / 'assets/yopgram_features').exists():
        raise ValueError('The old installer and plugin packages must not be shipped')
    aliases = ET.parse(main / 'AndroidManifest-appicons.xml').findall('application/activity-alias')
    components = {item.get(android + 'name'): item for item in aliases}
    generated = (main / 'java/com/exteragram/messenger/appicons/GeneratedAppIcons.java').read_text()
    names = re.findall(r'AppIcon\.of\("[^"]+", "([^"]+)"', generated)
    if not names or len(names) != len(set(names)) or set(names) != set(components) or len(names) != len(aliases):
        raise ValueError('Launcher component list does not match the icon picker')
    enabled = [name for name, alias in components.items() if alias.get(android + 'enabled', 'true') == 'true']
    if enabled != ['org.telegram.messenger.beta.DefaultIcon']:
        raise ValueError('Expected the original Yopgram launcher component to be the only enabled alias')
    for color in ('white', 'cyan'):
        for density in ('mdpi', 'hdpi', 'xhdpi', 'xxhdpi', 'xxxhdpi', 'anydpi-v26'):
            if len(list((main / f'res/mipmap-{density}').glob(f'yopgram_{color}.*'))) != 1:
                raise ValueError(f'Missing or duplicate Yopgram icon {color} {density}')
    code = main / 'java/org/telegram'
    settings = (code / 'ui/YopgramSettingsActivity.kt').read_text()
    for feature in ('BasePreferencesActivity', 'MainPreferencesActivity', 'Option.GLASS_TOUCH', 'glassMessageMenu',
                    'Option.IOS_PROFILE', 'Option.IOS_CALLS', 'Option.ANTI_SPAM', 'Option.LONG_ROUNDS', 'Config.setSeason'):
        if feature not in settings:
            raise ValueError('Missing native setting ' + feature)
    for file, binding in [('messenger/ApplicationLoader.java', 'firebaseCrashlytics = YopgramFirebase.optional'),
                          ('messenger/NotificationsController.java', 'yopgramSpam.skip'),
                          ('ui/ActionBar/ActionBarLayout.java', 'IosStyle.ROUTE_STIFFNESS'),
                          ('ui/ChatActivity.java', 'YopgramRounds.prepare'), ('ui/ChatActivity.java', 'IosChatMessageCell'),
                          ('ui/Adapters/DialogsAdapter.java', 'IosDialogCell'), ('ui/VoIPFragment.java', 'IosStyle.calls()'),
                          ('ui/ProfileActivity.java', 'portrait.draw'), ('ui/Components/YopgramSnow.java', 'changeSeason')]:
        if binding not in (code / file).read_text():
            raise ValueError(f'Missing integration in {file}')
    for file, binding in [('messenger/YopgramLiveTranscription.java', 'DictationRecognizer'),
                          ('messenger/VoiceLiveTap.java', 'interface Sink'),
                          ('ui/Dictation/DictationAsr.java', 'nativeSessionPush'),
                          ('ui/VoiceLive/VoiceLiveResampler.java', 'public int process')]:
        if binding not in (code / file).read_text():
            raise ValueError(f'Missing Telegram live transcription binding in {file}')
    cmake = (EXTERA / 'TMessagesProj/jni/CMakeLists.txt').read_text()
    if 'tinyasr_jni.c' not in cmake or 'tinylid_jni.c' not in cmake or 'libtgrust.a' not in cmake:
        raise ValueError('The tinyasr/tinylid native bridges are not linked into the ARM library')
    native_link = re.search(
        r'target_link_libraries\(\$\{NATIVE_LIB\}(.*?)\n\s*\)', cmake, re.DOTALL)
    if native_link is None or 'tgrust' not in native_link.group(1) or 'tlottie' in native_link.group(1):
        raise ValueError('The native library must use unified tgrust without the duplicate standalone tlottie archive')
    if 'android:maxAspectRatio="2.1666667"' not in (main / 'AndroidManifest.xml').read_text():
        raise ValueError('The Beta viewport aspect-ratio guard is missing')
    build_vars = (code / 'messenger/BuildVars.java').read_text()
    if 'BuildConfig.VERSION_CODE < 65819 ? BuildConfig.VERSION_CODE * 10 + 9' not in build_vars:
        raise ValueError('The exteraGram Python SDK requires the final ABI-suffixed build version')
    engine = (EXTERA / plugin_root / 'PythonPluginsEngine.kt').read_text()
    if 'enabled && !sdkInitialized' not in engine or 'Python plugin SDK startup failed:' not in engine:
        raise ValueError('The plugin engine must report SDK startup failure and reject enable requests')
    controller = (EXTERA / plugin_root / 'PluginsController.kt').read_text()
    if 'initialized = engines.all { engine ->' not in controller:
        raise ValueError('A failed plugin SDK must not mark the plugin system ready')
    metrics = main / 'java/com/exteragram/messenger/ios/IosMetrics.kt'
    if not metrics.is_file() or 'CHAT_MESSAGE_AVATAR_HEADER_SIZE = 34.0f' not in metrics.read_text():
        raise ValueError('The iOS chat layout metrics are missing')
    print('Verified native Yopgram features, launcher aliases and protected exteraGram sources')


if __name__ == "__main__":
    verify()
