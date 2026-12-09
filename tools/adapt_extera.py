#!/usr/bin/env python3
"""Generate the narrow host adaptations of the pinned exteraGram native plugin engine.

Most of the engine and controller are copied verbatim. This replaces only SDK delivery,
the optional catalog/crash-handler integration and navigation into Yopgram's UI.
The source revision and original file hashes are recorded by vendor_extera.py.
"""

import argparse
from pathlib import Path
import re
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
DEST = ROOT / "third_party/exteraGram"


def lines(path, start, end):
    return "".join(path.read_text().splitlines(keepends=True)[start - 1:end])


def remove_imports(source, *names):
    for name in names:
        source = re.sub(r"^import " + re.escape(name) + r"\n", "", source, flags=re.M)
    return source


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("checkout", type=Path)
    args = parser.parse_args()
    native = args.checkout / "TMessagesProj/src/full/java/com/exteragram/messenger/plugins"
    engine_path = native / "PythonPluginsEngine.kt"
    engine = lines(engine_path, 1, 92) + '''
    // Yopgram host adaptation: the SDK is bundled as Chaquopy source assets in every APK.
    companion object {
        private val VERSION_PATTERN = Pattern.compile("^(>=|<=|==|>|<)(.+)$")
        var SDK_VERSION: String? = null
         var SDK_BETA = false
         private var SDK_DIR: File? = null
         @Volatile private var sdkInitialized = false
         @Volatile private var sdkInitializationError: String? = null
         @Volatile private var sdkState = SdkState.READY
        private fun setSdkState(state: SdkState) { sdkState = state }
        private const val SAFE_MODE_ENABLE_ERROR = "Plugins cannot be enabled while safe mode is active"
        private fun deleteFileIfExists(file: File?) { if (file != null && file.exists()) file.delete() }
''' + lines(engine_path, 160, 183) + lines(engine_path, 185, 257) + '''
    private fun initSdk(): Boolean {
        val currentPython = python ?: return false
         val sdk = currentPython.getModule("_sdk_version")
         SDK_VERSION = sdk["__version__"]?.toString()
          sdk["X"]?.put("BUILD_VERSION", BuildVars.BUILD_VERSION)
          // __start__ installs the safe mode importer, Xposed hooks and runtime bridges.
          if (!sdk.callAttr("__start__").toBoolean()) {
              val reason = sdk["__startup_error__"]?.toString()
              throw IllegalStateException(reason?.takeIf { it.isNotBlank() }
                  ?: "Extera Python SDK startup hook returned false")
          }
         basePluginClass = if (pluginsSafeMode) null else currentPython.getModule("base_plugin")["BasePlugin"]
         sdkInitialized = true
         sdkInitializationError = null
          return true
      }

      fun getInitializationError(): String? = sdkInitializationError

      fun isSafeModeActive(): Boolean = pluginsSafeMode

    private fun stopAndUnloadSdk() {
        val currentPython = python ?: return
        runCatching { currentPython.getModule("_sdk_version").callAttr("__stop__") }.onFailure { FileLog.e(it) }
        runCatching { currentPython.getModule("extera_utils.lifecycle").callAttr("stop_all") }.onFailure { FileLog.e(it) }
        runCatching { currentPython.getModule("file_utils")["FilesController"]?.callAttr("_stop") }.onFailure { FileLog.e(it) }
        runCatching { currentPython.getModule("intents")["IntentsManager"]?.callAttr("_stop") }.onFailure { FileLog.e(it) }
        basePluginClass?.close()
        basePluginClass = null
    }
    fun cleanupSdkResources(pluginId: String?) {
        if (pluginId.isNullOrEmpty()) return
        runCatching { basePluginClass?.callAttr("_cleanup", pluginId) }.onFailure { FileLog.e(it) }
    }
''' + lines(engine_path, 469, 2120) + '''
    override fun showInstallDialog(fragment: BaseFragment, params: InstallPluginBottomSheet.PluginInstallParams) {
        com.exteragram.messenger.plugins.ui.YopgramPluginUi.install(fragment, params.filePath)
    }

    override fun openPluginSettings(id: String, fragment: BaseFragment) {
        getPluginsController().plugins[id]?.let { openPluginSettings(it, fragment) }
    }
    override fun openPluginSettings(plugin: Plugin, fragment: BaseFragment) {
        AndroidUtilities.runOnUIThread { fragment.presentFragment(PluginSettingsActivity(plugin)) }
    }
    override fun openPluginSetting(plugin: Plugin, linkAlias: String, fragment: BaseFragment) {
        openPluginSettings(plugin, fragment)
    }
    override fun openPluginSetting(pluginId: String, linkAlias: String, fragment: BaseFragment) {
        openPluginSettings(pluginId, fragment)
    }
''' + lines(engine_path, 2225, 2231) + "}\n"
    engine = engine.replace('''        if (!pluginsSafeMode) {
            AndroidUtilities.runOnUIThread(Updater::checkUpdates, 5000)
        }
''', "")
    engine = remove_imports(engine,
        "com.exteragram.messenger.plugins.ui.components.PythonSdkUpdateAlert",
        "com.exteragram.messenger.plugins.updates.SignedArtifact",
        "com.exteragram.messenger.plugins.updates.TelegramUpdateSource",
        "com.exteragram.messenger.plugins.utils.SdkSignature",
        "com.exteragram.messenger.pluginsPySdkAutoUpdate",
        "com.exteragram.messenger.pluginsPySdkBetaVersions",
        "com.exteragram.messenger.sdkUpdateScheduleTimestamp",
        "com.exteragram.messenger.preferences.utils.SettingsRegistry",
        "com.exteragram.messenger.utils.text.LocaleUtils",
        "com.exteragram.messenger.plugins.ui.components.PluginFileViewer")
    engine = engine.replace('PluginFileViewer.open(fragment, file, id + PluginsConstants.PLUGINS_EXT)',
                            'com.exteragram.messenger.plugins.ui.YopgramPluginUi.viewFile(fragment, file)')
    # Chaquopy imports modules using their declared identifier; retain upstream's ID rules.
    (DEST / "java/com/exteragram/messenger/plugins/PythonPluginsEngine.kt").write_text(engine)

    controller_path = native / "PluginsController.kt"
    controller = lines(controller_path, 1, 472) + lines(controller_path, 481, 1483)
    controller = controller.replace("    companion object {", "    companion object {\n        @JvmField val handlesSdkCleanup = true", 1)
    controller = controller.replace("            removeHooksByPluginId(pluginId)", '''            try {
                (getEngines()[PluginsConstants.PYTHON] as? PythonPluginsEngine)?.cleanupSdkResources(pluginId)
            } finally {
                removeHooksByPluginId(pluginId)
            }''', 1)
    controller = remove_imports(controller,
        "com.exteragram.messenger.plugins.analyzer.AnalyzerUpdater",
        "com.exteragram.messenger.plugins.catalog.PluginRepositoryLinks",
        "com.exteragram.messenger.plugins.ui.components.SafeModeBottomSheet",
        "com.exteragram.messenger.plugins.utils.NativeCrashHandler")
    controller = controller.replace("        NativeCrashHandler.checkAndHandleNativeCrash()\n", "")
    controller = controller.replace('''        if (eventType == PluginsConstants.APP_RESUME) {
            AnalyzerUpdater.check()
        }
''', "")
    controller = controller.replace("SafeModeBottomSheet(fragment).show()", "com.exteragram.messenger.plugins.ui.YopgramPluginUi.safeMode(fragment)")
    controller = controller.replace("fragment.presentFragment(PluginsActivity())", "com.exteragram.messenger.plugins.ui.YopgramPluginUi.manager(fragment)")
    controller = controller.replace("import com.exteragram.messenger.plugins.ui.PluginsActivity\n", "")
    # A queue owned by the engine, with the same execution and callback semantics as upstream.
    controller = controller.replace("Utilities.pluginsQueue", "pluginQueue")
    controller = controller.replace('''        const val PREF_PLUGIN_ENABLED_KEY_PREFIX''', '''        @Volatile private var pluginQueue: DispatchQueue? = null
        const val PREF_PLUGIN_ENABLED_KEY_PREFIX''')
    controller = controller.replace("pluginQueue.handler", "pluginQueue!!.handler").replace("pluginQueue.isAlive", "pluginQueue!!.isAlive").replace("pluginQueue.postRunnable", "pluginQueue!!.postRunnable")
    controller = controller.replace('''        return pluginQueue != null &&
                pluginQueue!!.handler != null &&
                Thread.currentThread() == pluginQueue!!.handler.looper.thread''', '''        val queue = pluginQueue ?: return false
        return Thread.currentThread() == queue.handler.looper.thread''')
    controller, queue_method_count = re.subn(
        r"        @JvmStatic\n        fun runOnPluginsQueue\(runnable: Runnable\) \{.*?\n        \}",
        '''        @JvmStatic
        fun getPluginsQueue(): DispatchQueue {
            if (pluginQueue == null || !pluginQueue!!.isAlive) {
                synchronized(PluginsController::class.java) {
                    if (pluginQueue == null || !pluginQueue!!.isAlive) {
                        pluginQueue = DispatchQueue("pluginsQueue")
                    }
                }
            }
            return pluginQueue!!
        }

        @JvmStatic
        fun runOnPluginsQueue(runnable: Runnable) {
            getPluginsQueue().postRunnable(runnable)
        }''',
        controller,
        count=1,
        flags=re.S,
    )
    if queue_method_count != 1:
        raise RuntimeError("Could not adapt Extera's plugin queue accessor")
    (DEST / "java/com/exteragram/messenger/plugins/PluginsController.kt").write_text(controller)

    client_utils_path = args.checkout / "plugins-pysdk/src/client_utils.py"
    client_utils = client_utils_path.read_text()
    queue_lookup = '''def get_queue_by_name(queue_name: str) -> Optional[DispatchQueue]:
    try:
        field = Utilities.getClass().getField(queue_name)
        field.setAccessible(True)
        queue_instance = field.get(None)
        return queue_instance if isinstance(queue_instance, DispatchQueue) else None
    except Exception as e:
        log(f"Error getting queue '{queue_name}': {e}\\n{traceback.format_exc()}")
        return None
'''
    adapted_queue_lookup = '''def get_queue_by_name(queue_name: str) -> Optional[DispatchQueue]:
    try:
        if queue_name == PLUGINS_QUEUE:
            return PluginsController.getPluginsQueue()
        field = Utilities.getClass().getField(queue_name)
        field.setAccessible(True)
        queue_instance = field.get(None)
        return queue_instance if isinstance(queue_instance, DispatchQueue) else None
    except Exception as e:
        log(f"Error getting queue '{queue_name}': {e}\\n{traceback.format_exc()}")
        return None
'''
    if queue_lookup not in client_utils:
        raise RuntimeError("Could not adapt Extera client_utils plugin queue lookup")
    client_utils = client_utils.replace(queue_lookup, adapted_queue_lookup, 1)
    (DEST / "python/client_utils.py").write_text(client_utils)

    app_path = args.checkout / "TMessagesProj/src/main/java/com/exteragram/messenger/utils/AppUtils.java"
    app = lines(app_path, 1, 294) + '''        builder.append(BuildVars.BUILD_VERSION_STRING);
        builder.append("\\nbased on exteraGram — https://github.com/exteraSquad/exteraGram");
        return builder.toString();
    }
''' + lines(app_path, 317, 360)
    app = app.replace('version1.split("\\\\.")', 'version1.replaceAll("[-+].*$", "").split("\\\\.")')
    app = app.replace('version2.split("\\\\.")', 'version2.replaceAll("[-+].*$", "").split("\\\\.")')
    app = app.replace("import org.telegram.messenger.FileLog;\n", "")
    app = app.replace("FileLog.e(e);", 'Log.e("ExteraAppUtils", "Could not verify the app signature", e);')
    app = app.replace('ContextCompat.getColor(ApplicationLoader.applicationContext, R.color.ic_background)',
                      'Theme.getColor(Theme.key_actionBarDefault)')
    (DEST / "java/com/exteragram/messenger/utils/AppUtils.java").write_text(app)
    # Import only missing resource definitions, retaining Telegram's existing translations.
    res = ROOT / "TMessagesProj/src/main/res"
    reference_names = set()
    for source in (DEST / "java").rglob("*"):
        if source.suffix in {".kt", ".java"}:
            reference_names.update(re.findall(r"R\.string\.(\w+)", source.read_text()))
    upstream_res = args.checkout / "TMessagesProj/src/main/res"
    for values in res.glob("values*"):
        if not (values / "strings.xml").exists():
            continue
        definitions = set()
        for resource in values.glob("*.xml"):
            if resource.name != "extera_plugins.xml":
                definitions.update(item.get("name") for item in ET.parse(resource).getroot())
        by_name = {item.get("name"): item
                   for resource in (upstream_res / "values").glob("*.xml")
                   for item in ET.parse(resource).getroot()}
        by_name.update({item.get("name"): item
                        for resource in (upstream_res / values.name).glob("*.xml")
                        for item in ET.parse(resource).getroot()})
        output = ET.Element("resources")
        for name in sorted(reference_names - definitions):
            if name in by_name:
                item = ET.fromstring(ET.tostring(by_name[name]))
                for child in item.iter():
                    if child.text:
                        child.text = child.text.replace("exteraGram", "Yopgram")
                output.append(item)
        ET.indent(output)
        (values / "extera_plugins.xml").write_text('<?xml version="1.0" encoding="utf-8"?>\n<!-- Based on exteraGram; see third_party/exteraGram. -->\n' + ET.tostring(output, encoding="unicode") + "\n")
    plugin_log = DEST / "java/com/exteragram/messenger/plugins/utils/PluginLog.kt"
    plugin_log.write_text('''package com.exteragram.messenger.plugins.utils

import android.util.Log

/** Plugin diagnostics go to Android Logcat without creating persistent app log files. */
object PluginLog {
    private const val TAG = "ExteraPlugins"

    @JvmStatic fun d(message: String) { Log.d(TAG, message) }
    @JvmStatic fun w(message: String) { Log.w(TAG, message) }
    @JvmStatic fun e(message: String) { Log.e(TAG, message) }
    @JvmStatic fun e(message: String, error: Throwable) { Log.e(TAG, message, error) }
    @JvmStatic fun e(error: Throwable) { Log.e(TAG, error.message ?: error.javaClass.simpleName, error) }
}
''')
    for source in (DEST / "java/com/exteragram/messenger/plugins").rglob("*.kt"):
        plugin_source = source.read_text()
        plugin_source = plugin_source.replace(
            "import org.telegram.messenger.FileLog\n",
            "import com.exteragram.messenger.plugins.utils.PluginLog as FileLog\n",
        )
        source.write_text(plugin_source)
    print("Generated Yopgram host adapters and imported exteraGram plugin translations")


if __name__ == "__main__":
    main()
