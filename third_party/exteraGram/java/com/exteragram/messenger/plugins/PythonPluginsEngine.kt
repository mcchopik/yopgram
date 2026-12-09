/*

 This is the source code of exteraGram for Android.

 We do not and cannot prevent the use of our code,
 but be respectful and credit the original author.

 Copyright @exteraGram, 2022-2026

 Licensed under the GNU GPL v. 3 or later, with the additional terms
 in ADDITIONAL_TERMS.md at the root of the repository.

*/

package com.exteragram.messenger.plugins

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.text.TextUtils
import android.view.View
import androidx.core.content.FileProvider
import androidx.core.content.edit
import com.chaquo.python.PyException
import com.chaquo.python.PyObject
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import com.exteragram.messenger.plugins.hooks.PluginsHooks
import com.exteragram.messenger.plugins.models.CustomSetting
import com.exteragram.messenger.plugins.models.DividerSetting
import com.exteragram.messenger.plugins.models.EditTextSetting
import com.exteragram.messenger.plugins.models.HeaderSetting
import com.exteragram.messenger.plugins.models.InputSetting
import com.exteragram.messenger.plugins.models.SelectorSetting
import com.exteragram.messenger.plugins.models.SettingItem
import com.exteragram.messenger.plugins.models.SwitchSetting
import com.exteragram.messenger.plugins.models.TextSetting
import com.exteragram.messenger.plugins.pip.PipController
import com.exteragram.messenger.plugins.ui.PluginSettingsActivity
import com.exteragram.messenger.plugins.ui.components.InstallPluginBottomSheet
import com.exteragram.messenger.plugins.utils.PyObjectUtils
import com.exteragram.messenger.pluginsDevMode
import com.exteragram.messenger.pluginsEngine
import com.exteragram.messenger.pluginsSafeMode
import com.exteragram.messenger.utils.AppUtils
import org.simplifiles.SimpliFiles
import org.simplifiles.archive.ArchiveExtractionOptions
import org.simplifiles.archive.ExtractionTargetPolicy
import org.simplifiles.archive.security.SecurityPolicy
import org.simplifiles.files.OverwritePolicy
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.BuildVars
import com.exteragram.messenger.plugins.utils.PluginLog as FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.messenger.SendMessagesHelper
import org.telegram.messenger.UserConfig
import org.telegram.messenger.Utilities
import org.telegram.tgnet.TLObject
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.UItem
import org.telegram.ui.LaunchActivity
import java.io.BufferedReader
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.NoSuchAlgorithmException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern

class PythonPluginsEngine : PluginsController.PluginsEngine {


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
        private fun canonicalPathOrNull(path: String?): String? {
            if (path.isNullOrEmpty()) {
                return null
            }
            return runCatching { File(path).canonicalPath }.getOrNull()
        }

        private fun topLevelModuleNames(dir: File?): Set<String> {
            val files = dir?.listFiles() ?: return emptySet()
            val names = HashSet<String>()
            for (file in files) {
                val name = file.name
                if (file.isDirectory) {
                    if (name == "__pycache__" || name.endsWith(".dist-info") || name.endsWith(".data")) {
                        continue
                    }
                    names.add(name)
                } else if (name.endsWith(".py") || name.endsWith(".pyc") || name.endsWith(".so")) {
                    names.add(name.substringBefore('.'))
                }
            }
            return names
        }
    }
    val pluginInstances = ConcurrentHashMap<String, PyObject>()

    private val settingsCache = ConcurrentHashMap<String, ConcurrentHashMap<String, Any?>>()

    private val dependencyPaths = ConcurrentHashMap.newKeySet<String>()
    private val lifecycleGeneration = AtomicInteger()

    @Volatile
    private var python: Python? = null

    private var devServerClass: PyObject? = null

    var debuggerListener: PyObject? = null

    @Volatile
    var basePluginClass: PyObject? = null

    private fun getPluginsController(): PluginsController {
        return PluginsController.getInstance()
    }

    @Synchronized
    private fun getPython(): Python? {
        if (python == null) {
            initPython()
            if (python == null) {
                FileLog.e("Python initialization failed, unable to proceed.")
                return null
            }
        }
        return python
    }

    private fun initPython() {
        try {
            if (!Python.isStarted()) {
                Python.start(AndroidPlatform(ApplicationLoader.applicationContext))
            }
            python = Python.getInstance()
        } catch (e: Throwable) {
            FileLog.e("Failed to initialize Python", e)
        }
    }

    override fun isPlugin(file: File?, messageObject: MessageObject?): Boolean {
        return file != null && file.name.lowercase().endsWith(PluginsConstants.PLUGINS_EXT)
    }

    override fun isEngineAvailable(): Boolean {
        return python != null && sdkInitialized && basePluginClass != null
    }

    fun getInitializationError(): String? = sdkInitializationError

    fun isSafeModeActive(): Boolean = pluginsSafeMode

    @Synchronized
    @Throws(Exception::class)
    private fun requireBasePluginClass(): PyObject {
        if (pluginsSafeMode) {
            throw Exception(SAFE_MODE_ENABLE_ERROR)
        }
        if (!sdkInitialized) {
            throw Exception("Python plugin SDK is not initialized")
        }
        basePluginClass?.let { return it }

        val currentPython = python ?: throw Exception("Python interpreter is not initialized")
        return try {
            currentPython.getModule("base_plugin")["BasePlugin"]
                ?.also { basePluginClass = it }
                ?: throw Exception("BasePlugin class is missing from the Python SDK")
        } catch (t: Throwable) {
            throw Exception("Failed to initialize Python plugin runtime", t)
        }
    }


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
    override fun init(callback: Runnable) {
        sdkInitialized = false
        sdkInitializationError = null
        lifecycleGeneration.incrementAndGet()
        setSdkState(SdkState.STARTING)
        if (getPython() == null) {
            setSdkState(SdkState.PYTHON_FAILED)
            sdkInitializationError = "Chaquopy could not start the Python interpreter"
            callback.run()
            return
        }
        try {
            if (!initSdk()) {
                setSdkState(SdkState.START_FAILED)
                callback.run()
                return
            }
        } catch (e: Throwable) {
            FileLog.e("Failed to initialize Python plugins engine", e)
            sdkInitializationError = e.message ?: e.javaClass.simpleName
            setSdkState(SdkState.INSTALL_FAILED)
            callback.run()
            return
        }
        setSdkState(SdkState.READY)

        val currentPython = python ?: run {
            callback.run()
            return
        }

        if (!pluginsSafeMode) {
            try {
                val pySettingsModule = currentPython.getModule("plugin_settings")
                val allPrefs = getPluginsController().preferences.all
                val keysToDeletePy = pySettingsModule.callAttr(
                    "init",
                    getPluginsController().pluginsDir.absolutePath,
                    allPrefs
                )
                val keysToDelete = keysToDeletePy.toJava(Array<String>::class.java)
                if (keysToDelete.isNotEmpty()) {
                    getPluginsController().preferences.edit {
                        for (key in keysToDelete) {
                            remove(key)
                        }
                    }
                    FileLog.d("Migrated ${keysToDelete.size} plugin settings from SharedPreferences to JSON.")
                }
            } catch (e: PyException) {
                FileLog.e("Failed to initialize plugin_settings module", e)
            }
        }

        PipController.cleanup()
        loadPlugins(callback)
        checkDevServer()
    }

    override fun checkDevServer() {
        if (pluginsSafeMode) return

        if (pluginsDevMode) {
            runDevServer()
        } else {
            stopDevServer()
        }
    }

    private fun runDevServer() {
        if (pluginsSafeMode) return

        val currentPython = getPython() ?: return
        if (devServerClass != null) {
            stopDevServer()
        }

        try {
            devServerClass =
                currentPython.getModule(PluginsConstants.DevServer.MODULE)[PluginsConstants.DevServer.CLASS]
            if (devServerClass == null) {
                return
            }
            devServerClass?.callAttrThrows(PluginsConstants.DevServer.START_SERVER)
            FileLog.d("Dev server started successfully.")
        } catch (e: Throwable) {
            FileLog.e("Failed to initialize dev server", e)
            devServerClass = null
        }
    }

    private fun stopDevServer() {
        val currentDevServerClass = devServerClass ?: return
        try {
            currentDevServerClass.callAttrThrows(PluginsConstants.DevServer.STOP_SERVER)
            FileLog.d("Dev server stopped successfully.")
        } catch (e: Throwable) {
            FileLog.e("Failed to stop dev server", e)
        } finally {
            devServerClass = null
        }
    }

    internal fun stopPluginTasks() {
        lifecycleGeneration.incrementAndGet()
        runCatching {
            PyObjectUtils.closeSafely(basePluginClass?.get("_stop_all_lifecycles")?.call())
        }.onFailure { FileLog.e("Failed to stop plugin tasks", it) }
    }

    override fun shutdown(callback: Runnable) {
        try {
            stopPluginTasks()
            runCatching { stopDevServer() }.onFailure { FileLog.e(it) }
            for (pluginId in ArrayList(pluginInstances.keys)) {
                runCatching { unloadPlugin(pluginId) }
                    .onFailure { FileLog.e("Failed to unload plugin $pluginId", it) }
            }
            runCatching { debuggerListener?.close() }.onFailure { FileLog.e(it) }
            debuggerListener = null
            pluginInstances.clear()
            synchronized(this) {
                runCatching { removePluginPathsFromSysPath() }.onFailure { FileLog.e(it) }
                runCatching { stopAndUnloadSdk() }.onFailure { FileLog.e(it) }
                python = null
                sdkInitialized = false
                sdkInitializationError = null
            }
            setSdkState(SdkState.READY)
            FileLog.d("Python plugin engine shut down.")
        } finally {
            callback.run()
        }
    }

    fun loadPlugins(callback: Runnable?) {
        val generation = lifecycleGeneration.get()
        PluginsController.runOnPluginsQueue {
            val currentPython = python
            if (currentPython == null || generation != lifecycleGeneration.get()) {
                if (callback != null) {
                    AndroidUtilities.runOnUIThread(callback)
                }
                return@runOnPluginsQueue
            }

            try {
                val sys = currentPython.getModule("sys")
                val sysPath = sys["path"]
                val pluginsPath = getPluginsController().pluginsDir.absolutePath
                if (!pluginsSafeMode && sysPath != null &&
                    !sysPath.callAttr("__contains__", pluginsPath).toBoolean()
                ) {
                    sysPath.callAttr("append", pluginsPath)
                }
            } catch (e: PyException) {
                FileLog.e("Failed to setup Python environment for plugins", e)
                if (callback != null) {
                    AndroidUtilities.runOnUIThread(callback)
                }
                return@runOnPluginsQueue
            }

            val pluginFiles = getPluginsController().pluginsDir.listFiles { _, name ->
                name.lowercase().endsWith(".py")
            }
            if (pluginFiles == null) {
                getPluginsController().notifyPluginsChanged()
                if (callback != null) {
                    AndroidUtilities.runOnUIThread(callback)
                }
                return@runOnPluginsQueue
            }

            for (file in pluginFiles) {
                val pluginId = file.name.substring(0, file.name.length - 3)
                var validationResult: PluginsController.PluginValidationResult? = null
                try {
                    validationResult = validatePluginFromFile(file.absolutePath)
                    if (validationResult.error != null) {
                        throw Exception(validationResult.error)
                    }
                    loadPlugin(pluginId, file.absolutePath, validationResult.plugin)
                } catch (e: Throwable) {
                    FileLog.e("Failed to load plugin ${file.name}. Reason: ${e.message}", e)

                    val metadata = validationResult?.plugin
                    val plugin = if (metadata != null) {
                        Plugin(pluginId, metadata.getName()).apply {
                            setAuthor(metadata.getAuthor())
                            setDescription(metadata.getDescription())
                            setIcon(metadata.getIcon())
                            setVersion(metadata.getVersion())
                            setAppVersion(metadata.getAppVersion())
                            setSdkVersion(metadata.getSdkVersion())
                            setRequirements(metadata.getRequirements())
                            setEngine(metadata.getEngine())
                        }
                    } else {
                        Plugin(pluginId, pluginId).apply {
                            setAuthor(LocaleController.getString(R.string.PluginNoAuthor))
                            setVersion("1.0")
                            setEngine(PluginsConstants.PYTHON)
                        }
                    }

                    plugin.setError(e)
                    plugin.setEnabled(false)
                    getPluginsController().plugins[pluginId] = plugin
                }
            }

            getPluginsController().notifyPluginsChanged()
            val enabledCount =
                getPluginsController().plugins.values.count { it.isEnabled() }
            FileLog.d("Python plugin system initialized. Total: ${getPluginsController().plugins.size}, Enabled: $enabledCount")
            if (callback != null) {
                AndroidUtilities.runOnUIThread(callback)
            }
        }
    }

    @Throws(Exception::class)
    fun loadPlugin(pluginId: String, filePath: String) {
        loadPlugin(pluginId, filePath, null, null)
    }

    @Throws(Exception::class)
    fun loadPlugin(pluginId: String, filePath: String, metadata: Plugin?) {
        loadPlugin(pluginId, filePath, metadata, null)
    }

    @Throws(Exception::class)
    fun loadPlugin(
        pluginId: String,
        filePath: String,
        metadata: Plugin?,
        delegate: PipController.InstallerDelegate?
    ) {
        val wasEnabled = getPluginsController().preferences.getBoolean(
            PluginsController.PREF_PLUGIN_ENABLED_KEY_PREFIX + pluginId,
            false
        )
        val file = File(filePath)
        if (!file.exists() || !file.isFile) {
            throw Exception("Plugin file not found: $filePath")
        }

        var resolvedMetadata = metadata
        if (resolvedMetadata == null) {
            val validation = validatePluginFromFile(filePath)
            if (validation.error != null) {
                throw Exception(validation.error)
            }
            resolvedMetadata = validation.plugin
        }

        val pluginMetadata = requireNotNull(resolvedMetadata)
        if (pluginId != pluginMetadata.getId()) {
            throw Exception("Plugin ID mismatch. Expected: $pluginId, but found: ${pluginMetadata.getId()} in metadata.")
        }

        if (pluginInstances.containsKey(pluginId)) {
            unloadPlugin(pluginId)
        }

        pluginMetadata.setEnabled(false)
        pluginMetadata.setError(null)
        getPluginsController().plugins[pluginId] = pluginMetadata

        if (pluginsSafeMode) {
            return
        }

        if (!wasEnabled) {
            if (delegate != null) {
                installPluginDependencies(pluginId, pluginMetadata, delegate)
            }
            return
        }

        try {
            createPluginInstance(pluginId, filePath, pluginMetadata, delegate)
        } catch (t: Throwable) {
            getPluginsController().preferences.edit {
                putBoolean(PluginsController.PREF_PLUGIN_ENABLED_KEY_PREFIX + pluginId, false)
            }
            unloadPlugin(pluginId)
            throw t
        }
        setPluginEnabled(pluginId, true, null)
    }

    @Throws(Exception::class)
    private fun installPluginDependencies(
        pluginId: String,
        pluginMetadata: Plugin,
        delegate: PipController.InstallerDelegate?
    ) {
        val requirements = pluginMetadata.getRequirements()
        if (requirements.isNullOrEmpty()) {
            return
        }
        val paths = PipController.installDependencies(requirements, pluginId, delegate)

        val providedModules = paths.associateWith { topLevelModuleNames(File(it)) }
        val sdkModules = topLevelModuleNames(SDK_DIR)
        for ((path, modules) in providedModules) {
            val sdkCollisions = modules.intersect(sdkModules)
            if (sdkCollisions.isNotEmpty()) {
                throw Exception(
                    "Dependency ${File(path).name} of $pluginId provides ${sdkCollisions.joinToString()}, " +
                            "which would replace the plugins SDK module of the same name."
                )
            }
        }
        for ((path, modules) in providedModules) {
            disableShadowedPlugins(pluginId, File(path).name, modules)
        }

        val sysPath = getPython()?.getModule("sys")?.get("path")
        if (sysPath != null) {
            for (i in paths.size - 1 downTo 0) {
                val path = paths[i]
                removeFromSysPath(sysPath, path)
                sysPath.callAttr("insert", 0, path)
                dependencyPaths.add(path)
            }
        }
    }

    private fun disableShadowedPlugins(
        pluginId: String,
        dependencyName: String,
        providedModules: Set<String>
    ) {
        for (moduleName in providedModules) {
            if (moduleName == pluginId ||
                !File(getPluginsController().pluginsDir, "$moduleName.py").exists()
            ) {
                continue
            }

            FileLog.w("Disabling plugin '$moduleName': dependency $dependencyName of $pluginId now owns that module name")
            unloadPlugin(moduleName)
            getPluginsController().preferences.edit {
                putBoolean(PluginsController.PREF_PLUGIN_ENABLED_KEY_PREFIX + moduleName, false)
            }
            getPluginsController().plugins[moduleName]?.setError(
                Exception(
                    "Plugin id '$moduleName' is now provided by $dependencyName, a dependency of '$pluginId'. " +
                            "Rename or delete one of them."
                )
            )
        }
    }

    private fun removePluginDependencies(pluginId: String) {
        PipController.uninstallDependencies(pluginId)
        pruneDependencyPaths()
    }

    private fun pruneDependencyPaths() {
        if (dependencyPaths.isEmpty()) {
            return
        }
        val activePaths = PipController.activeLibraryPaths()
        val stalePaths = dependencyPaths.filter { !activePaths.contains(it) }
        if (stalePaths.isEmpty()) {
            return
        }

        try {
            val sys = python?.getModule("sys")
            val sysPath = sys?.get("path")
            val sysModules = sys?.get("modules")
            val pathImporterCache = sys?.get("path_importer_cache")
            for (path in stalePaths) {
                if (sysPath != null) {
                    removeFromSysPath(sysPath, path)
                }
                pathImporterCache?.callAttr("pop", path, null)
                if (sysModules != null) {
                    removeModulesUnderPath(sysModules, path)
                }
                dependencyPaths.remove(path)
            }
            python?.getModule("importlib")?.callAttr("invalidate_caches")
        } catch (e: PyException) {
            FileLog.e("Failed to drop unused dependency paths from the Python environment", e)
        }
    }

    private fun removeModulesUnderPath(sysModules: PyObject, path: String) {
        val currentPython = python ?: return
        val prefix = path + File.separator
        val canonicalPrefix = canonicalPathOrNull(path)?.plus(File.separator) ?: prefix
        val staleNames = ArrayList<String>()
        for (nameObject in currentPython.builtins.callAttr("list", sysModules).asList()) {
            val name = nameObject?.toString() ?: continue
            val module = sysModules.callAttr("get", name) ?: continue
            val moduleFile = module["__file__"]?.toString()
                ?: runCatching { module["__path__"]?.asList()?.firstOrNull()?.toString() }.getOrNull()
                ?: continue
            if (moduleFile.startsWith(prefix) ||
                canonicalPathOrNull(moduleFile)?.startsWith(canonicalPrefix) == true
            ) {
                staleNames.add(name)
            }
        }
        for (name in staleNames) {
            sysModules.callAttr("pop", name, null)
        }
        if (staleNames.isNotEmpty()) {
            FileLog.d("Unloaded ${staleNames.size} module(s) belonging to removed dependency ${File(path).name}")
        }
    }

    private fun removePluginPathsFromSysPath() {
        val sysPath = python?.getModule("sys")?.get("path") ?: return
        val paths = ArrayList(dependencyPaths)
        paths.add(getPluginsController().pluginsDir.absolutePath)
        for (path in paths) {
            removeFromSysPath(sysPath, path)
        }
        dependencyPaths.clear()
    }

    private fun removeFromSysPath(sysPath: PyObject, path: String) {
        while (sysPath.callAttr("__contains__", path).toBoolean()) {
            sysPath.callAttr("remove", path)
        }
    }

    @Throws(Exception::class)
    private fun createPluginInstance(
        pluginId: String,
        filePath: String,
        pluginMetadata: Plugin,
        delegate: PipController.InstallerDelegate?
    ) {
        val currentBasePluginClass = requireBasePluginClass()

        installPluginDependencies(pluginId, pluginMetadata, delegate)

        refreshImportCaches(pluginId, File(filePath).parentFile)

        PyObjectUtils.closeSafely(currentBasePluginClass["_begin_lifecycle"]?.call(pluginId))
        getPluginsController().watchdog.onPluginExecutionStarted(pluginId)
        val module = try {
            getPython()?.getModule(pluginId)
                ?: throw Exception("Failed to import plugin module: $pluginId")
        } catch (e: PyException) {
            throw Exception("Failed to import plugin module: ${e.message}", e)
        } finally {
            getPluginsController().watchdog.onPluginExecutionFinished(pluginId)
        }

        val moduleFile = module["__file__"]?.toString()
        if (canonicalPathOrNull(moduleFile) != canonicalPathOrNull(filePath)) {
            throw Exception(
                "Plugin id '$pluginId' is already taken by the Python module ${moduleFile ?: "built into the runtime"}. " +
                        "Change '__id__' to a name that no other module uses."
            )
        }

        val pluginClass = currentBasePluginClass.callAttr("_findPluginClass", module)
            ?: throw Exception("Could not find a class inheriting from BasePlugin in $pluginId.py. Make sure your main plugin class extends BasePlugin.")

        val pluginInstance = pluginClass.call()
        pluginInstance.put("id", pluginMetadata.getId())
        pluginInstance.put("name", pluginMetadata.getName())
        pluginInstance.put("description", pluginMetadata.getDescription())
        pluginInstance.put("author", pluginMetadata.getAuthor())
        pluginInstance.put("version", pluginMetadata.getVersion())
        pluginInstance.put("icon", pluginMetadata.getIcon())
        pluginInstance.put("app_version", pluginMetadata.getAppVersion())
        pluginInstance.put("sdk_version", pluginMetadata.getSdkVersion())
        pluginInstance.put("requirements", pluginMetadata.getRequirements())
        pluginInstance.put("enabled", false)
        pluginInstance.put("initialized", false)
        pluginInstance["error_message"] = null

        pluginInstances[pluginId] = pluginInstance
    }

    fun unloadPlugin(pluginId: String) {
        settingsCache.remove(pluginId)
        val pluginInstance = pluginInstances.remove(pluginId)
        getPluginsController().plugins[pluginId]?.setEnabled(false)
        try {
            PyObjectUtils.closeSafely(basePluginClass?.get("_stop_lifecycle")?.call(pluginId))
        } catch (t: Throwable) {
            FileLog.e("Failed to stop plugin tasks for $pluginId", t)
        }
        try {
            val wasInitialized = pluginInstance != null && PyObjectUtils.getBoolean(pluginInstance, "initialized", false)
            pluginInstance?.put("initialized", false)
            pluginInstance?.put("enabled", false)
            if (pluginInstance != null && wasInitialized) {
                getPluginsController().watchdog.onPluginExecutionStarted(pluginId)
                try {
                    if (pluginInstance["_invoke_plugin_unload"] != null) {
                        PyObjectUtils.closeSafely(pluginInstance.callAttr("_invoke_plugin_unload"))
                    } else {
                        PyObjectUtils.closeSafely(pluginInstance.callAttr(PluginsConstants.ON_PLUGIN_UNLOAD))
                    }
                } catch (e: Throwable) {
                    FileLog.e("Error during on_plugin_unload for $pluginId", e)
                } finally {
                    getPluginsController().watchdog.onPluginExecutionFinished(pluginId)
                }
            }
            releasePluginObjects(pluginId)
            File(getPluginsController().pluginsDir, "__pycache__").let { dir ->
                        if (!dir.exists() || !dir.isDirectory) return@let null else dir.listFiles()?.find { it.name.startsWith("$pluginId.cpython-") }
                    }?.let { deleteFileIfExists(it) }
            refreshImportCaches(pluginId, getPluginsController().pluginsDir)
        } catch (e: PyException) {
            FileLog.e("Failed to unload plugin $pluginId", e)
        } finally {
            runCatching {
                PyObjectUtils.closeSafely(basePluginClass?.get("_cleanup")?.call(pluginId))
            }.onFailure { FileLog.e("Failed to clean up SDK resources for $pluginId", it) }
            runCatching { getPluginsController().cleanupPlugin(pluginId) }
                .onFailure { FileLog.e("Failed to clean up plugin $pluginId", it) }
            runCatching { pluginInstance?.close() }
                .onFailure { FileLog.e("Failed to close plugin instance $pluginId", it) }
        }
    }

    private fun releasePluginObjects(pluginId: String) {
        val currentPython = python ?: return
        try {
            val release = currentPython.getModule("extera_utils.classes")["release_plugin"] ?: return
            release.call(pluginId)
        } catch (e: PyException) {
            FileLog.e("Failed to release objects of plugin $pluginId", e)
        }
    }

    private fun refreshImportCaches(pluginId: String, moduleDir: File?) {
        val currentPython = python ?: return
        try {
            val sys = currentPython.getModule("sys")
            val sysModules = sys["modules"]
            if (sysModules != null) {
                evictPluginModule(sysModules, pluginId, moduleDir)
            }

            val pathImporterCache = sys["path_importer_cache"]
            if (moduleDir != null && pathImporterCache != null) {
                pathImporterCache.callAttr("pop", moduleDir.absolutePath, null)
            }

            currentPython.getModule("importlib").callAttr("invalidate_caches")
        } catch (e: PyException) {
            FileLog.e("Failed to refresh import caches for $pluginId", e)
        }
    }

    private fun evictPluginModule(sysModules: PyObject, pluginId: String, moduleDir: File?) {
        val module = sysModules.callAttr("get", pluginId) ?: return
        val moduleFile = module["__file__"]?.toString()
        val pluginPath = if (moduleDir != null) {
            canonicalPathOrNull(File(moduleDir, "$pluginId.py").absolutePath)
        } else {
            null
        }
        if (pluginPath == null || canonicalPathOrNull(moduleFile) != pluginPath) {
            FileLog.w("Keeping module '$pluginId' loaded: it belongs to ${moduleFile ?: "the Python runtime"}, not to a plugin")
            return
        }
        sysModules.callAttr("pop", pluginId, null)
    }

    override fun setPluginEnabled(
        pluginId: String,
        enabled: Boolean,
        callback: Utilities.Callback<String>?
    ) {
        try {
            val plugin = getPluginsController().plugins[pluginId]
                ?: throw Exception("Plugin not found: $pluginId")
            if (enabled && pluginsSafeMode) {
                if (callback != null) {
                    AndroidUtilities.runOnUIThread {
                        callback.run(SAFE_MODE_ENABLE_ERROR)
                    }
                }
                return
            }

            var pluginInstance = pluginInstances[pluginId]
            if (enabled && pluginInstance == null) {
                createPluginInstance(pluginId, getPluginPath(pluginId), plugin, null)
                pluginInstance = pluginInstances[pluginId]
                    ?: throw Exception("Failed to create plugin instance: $pluginId")
            }

            val isInitialized = pluginInstance != null &&
                    PyObjectUtils.getBoolean(pluginInstance, "initialized", false)
            if (isInitialized == enabled && !plugin.hasError()) {
                callback?.run(null)
                return
            }

            if (enabled) {
                val activeInstance = requireNotNull(pluginInstance)
                getPluginsController().cleanupPlugin(pluginId)
                getPluginsController().watchdog.onPluginExecutionStarted(pluginId)
                try {
                    activeInstance.callAttr(PluginsConstants.ON_PLUGIN_LOAD)
                } finally {
                    getPluginsController().watchdog.onPluginExecutionFinished(pluginId)
                }
                activeInstance.put("initialized", true)
                activeInstance["error_message"] = null
                plugin.setError(null)
                activeInstance.put("enabled", true)
                plugin.setEnabled(true)
                getPluginsController().preferences.edit {
                    putBoolean(PluginsController.PREF_PLUGIN_ENABLED_KEY_PREFIX + pluginId, true)
                }
                getPluginsController().loadPluginSettings(pluginId)
            } else {
                getPluginsController().preferences.edit {
                    putBoolean(PluginsController.PREF_PLUGIN_ENABLED_KEY_PREFIX + pluginId, false)
                }
                unloadPlugin(pluginId)
            }

            getPluginsController().notifyPluginsChanged()
            if (callback != null) {
                AndroidUtilities.runOnUIThread { callback.run(null) }
            }
        } catch (t: Throwable) {
            FileLog.e("Unexpected error setting enabled state for $pluginId", t)
            if (enabled) {
                getPluginsController().plugins[pluginId]?.setError(t)
            }
            getPluginsController().preferences.edit {
                putBoolean(PluginsController.PREF_PLUGIN_ENABLED_KEY_PREFIX + pluginId, false)
            }
            unloadPlugin(pluginId)
            if (callback != null) {
                AndroidUtilities.runOnUIThread { callback.run(AppUtils.stackTraceToString(t)) }
            }
        }
    }

    override fun deletePlugin(pluginId: String, callback: Utilities.Callback<String>?) {
        unloadPlugin(pluginId)

        try {
            removePluginDependencies(pluginId)
        } catch (e: Exception) {
            FileLog.e("Failed to uninstall dependencies for $pluginId", e)
        }

        val pluginFile = File(getPluginsController().pluginsDir, "$pluginId.py")
        deleteFileIfExists(pluginFile)

        if (PluginsController.isPluginPinned(pluginId)) {
            PluginsController.setPluginPinned(pluginId, false)
        }
        getPluginsController().clearPluginSettingsPreferences(pluginId, true)
        getPluginsController().plugins.remove(pluginId)
        getPluginsController().notifyPluginsChanged()

        if (callback != null) {
            AndroidUtilities.runOnUIThread { callback.run(null) }
        }
    }

    override fun getPluginPath(id: String): String {
        return getPluginsController().pluginsDir.absolutePath + File.separator + id + ".py"
    }

    override fun canOpenInExternalApp(): Boolean = true

    override fun openInExternalApp(id: String) {
        val fragment = LaunchActivity.getSafeLastFragment() ?: return
        val sourceFilePath = getPluginPath(id)
        val file = File(sourceFilePath)
        if (file.exists()) {
            com.exteragram.messenger.plugins.ui.YopgramPluginUi.viewFile(fragment, file)
        }
    }

    override fun sharePlugin(id: String) {
        val fragment = LaunchActivity.getSafeLastFragment() ?: return
        val context = fragment.parentActivity ?: return
        val sourceFilePath = getPluginPath(id)
        val tempDir = File(ApplicationLoader.getFilesDirFixed(), "temp")
        SimpliFiles.directory(tempDir).create()

        val tempFile = File(tempDir, id + PluginsConstants.PLUGINS_EXT)
        val uri: Uri = try {
            SimpliFiles.file(sourceFilePath).copyTo(tempFile, OverwritePolicy.REPLACE)
            FileProvider.getUriForFile(
                context,
                ApplicationLoader.getApplicationId() + ".provider",
                tempFile
            )
        } catch (e: IOException) {
            FileLog.e(e)
            return
        } catch (e: IllegalArgumentException) {
            FileLog.e(e)
            return
        } catch (e: Exception) {
            FileLog.e(e)
            return
        }

        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
            putExtra(Intent.EXTRA_STREAM, uri)
            type = "application/x-plugin"
        }
        fragment.startActivityForResult(
            Intent.createChooser(
                shareIntent,
                LocaleController.getString(R.string.ShareFile)
            ), 500
        )
        tempFile.deleteOnExit()
    }

    fun loadPluginFromFile(
        filePath: String,
        pluginMetadata: Plugin?,
        callback: Utilities.Callback<String>?
    ) {
        loadPluginFromFile(filePath, pluginMetadata, callback, null)
    }

    override fun loadPluginFromFile(
        filePath: String,
        pluginMetadata: Plugin?,
        callback: Utilities.Callback<String>?,
        delegate: PipController.InstallerDelegate?
    ) {
        PluginsController.runOnPluginsQueue {
            var pluginId: String? = null
            var pluginFile: File? = null
            var backupFile: File? = null
            var isUpdate = false
            var wasEnabledBeforeUpdate = false

            try {
                val metadata = if (pluginMetadata == null) {
                    val validation = validatePluginFromFile(filePath)
                    if (validation.error != null) {
                        throw Exception(validation.error)
                    }
                    requireNotNull(validation.plugin)
                } else {
                    pluginMetadata
                }

                pluginId = metadata.getId()
                wasEnabledBeforeUpdate = getPluginsController().preferences.getBoolean(
                    PluginsController.PREF_PLUGIN_ENABLED_KEY_PREFIX + pluginId,
                    false
                )
                pluginFile = File(getPluginsController().pluginsDir, "$pluginId.py")
                val currentPluginFile = pluginFile
                isUpdate = currentPluginFile.exists()

                if (isUpdate) {
                    unloadPlugin(pluginId)
                    backupFile = File(getPluginsController().pluginsDir, "$pluginId.py.bak")
                    val currentBackupFile = backupFile
                    deleteFileIfExists(currentBackupFile)
                    SimpliFiles.file(currentPluginFile).moveTo(currentBackupFile, OverwritePolicy.ERROR)
                    removePluginDependencies(pluginId)
                }

                if (!File(filePath).exists()) {
                    throw Exception("Plugin file is no longer available. It may have been moved or deleted.")
                }

                SimpliFiles.file(filePath).copyTo(currentPluginFile, OverwritePolicy.REPLACE)

                loadPlugin(pluginId, currentPluginFile.absolutePath, metadata, delegate)

                val currentBackupFile = backupFile
                deleteFileIfExists(currentBackupFile)

                getPluginsController().notifyPluginsChanged()
                if (callback != null) {
                    AndroidUtilities.runOnUIThread { callback.run(null) }
                }
            } catch (t: Throwable) {
                FileLog.e("Unexpected error loading plugin from file: $filePath", t)
                if (pluginId != null) {
                    val currentPluginFile = pluginFile
                    val currentBackupFile = backupFile
                    deleteFileIfExists(currentPluginFile)

                    var fileRestored = false
                    if (isUpdate && currentBackupFile != null && currentBackupFile.exists() && currentPluginFile != null) {
                        try {
                            SimpliFiles.file(currentBackupFile).moveTo(currentPluginFile, OverwritePolicy.REPLACE)
                            fileRestored = true
                            getPluginsController().preferences.edit {
                                putBoolean(
                                    PluginsController.PREF_PLUGIN_ENABLED_KEY_PREFIX + pluginId,
                                    wasEnabledBeforeUpdate
                                )
                            }
                            try {
                                loadPlugin(pluginId, currentPluginFile.absolutePath)
                            } catch (reloadEx: Exception) {
                                FileLog.e(
                                    "Failed to reload original plugin after update failure for $pluginId",
                                    reloadEx
                                )
                                getPluginsController().plugins[pluginId]?.setError(reloadEx)
                            }
                        } catch (e: Exception) {
                            FileLog.e("Failed to restore backup for plugin $pluginId", e)
                        }
                    }

                    if (!fileRestored) {
                        getPluginsController().cleanupPlugin(pluginId)
                        try {
                            removePluginDependencies(pluginId)
                        } catch (e: Exception) {
                            FileLog.e(e)
                        }
                        val removed = pluginInstances.remove(pluginId)
                        removed?.close()
                        getPluginsController().clearPluginSettingsPreferences(pluginId, true)
                        getPluginsController().plugins.remove(pluginId)
                        deleteFileIfExists(currentPluginFile)
                    }
                }
                getPluginsController().notifyPluginsChanged()
                if (callback != null) {
                    AndroidUtilities.runOnUIThread { callback.run(AppUtils.stackTraceToString(t)) }
                }
            }
        }
    }

    private fun findModuleNameOwner(pluginId: String): String? {
        if (topLevelModuleNames(SDK_DIR).contains(pluginId)) {
            return "the plugins SDK"
        }

        for (path in PipController.activeLibraryPaths()) {
            val dependencyDir = File(path)
            if (topLevelModuleNames(dependencyDir).contains(pluginId)) {
                return "the installed dependency ${dependencyDir.name}"
            }
        }

        val currentPython = getPython() ?: return null
        return try {
            val spec = currentPython.getModule("importlib.util").callAttr("find_spec", pluginId)
                ?: return null
            val origin = spec["origin"]?.toString()
            if (origin != null) {
                val pluginPath = canonicalPathOrNull(
                    File(getPluginsController().pluginsDir, "$pluginId.py").absolutePath
                )
                return if (canonicalPathOrNull(origin) == pluginPath) null else origin
            }

            val locations = spec["submodule_search_locations"] ?: return "another Python module"
            val dataDir = canonicalPathOrNull(
                File(getPluginsController().pluginsDir, pluginId).absolutePath
            )
            currentPython.builtins.callAttr("list", locations).asList()
                .map { it.toString() }
                .firstOrNull { canonicalPathOrNull(it) != dataDir }
        } catch (e: PyException) {
            FileLog.w("Treating plugin id '$pluginId' as taken: ${e.message}")
            "another Python module"
        } catch (e: Throwable) {
            FileLog.e("Failed to check whether plugin id '$pluginId' is free", e)
            null
        }
    }

    fun validatePluginFromFile(filePath: String): PluginsController.PluginValidationResult {
        val pluginFile = File(filePath)
        if (!pluginFile.exists()) {
            return PluginsController.PluginValidationResult(null, "Plugin file not found.")
        }

        try {
            val metadataMap = parsePluginMetadata(filePath)
            val id = metadataMap["id"]
            val name = metadataMap["name"]

            if (TextUtils.isEmpty(id) || TextUtils.isEmpty(name)) {
                return PluginsController.PluginValidationResult(
                    null,
                    "Plugin metadata must contain non-empty '__id__' and '__name__'."
                )
            }

            if (!requireNotNull(id).matches(Regex("^[a-zA-Z][a-zA-Z0-9_-]{1,31}$"))) {
                return PluginsController.PluginValidationResult(
                    null,
                    "Plugin '__id__' must be 2-32 characters long, start with a letter, and contain only latin letters, numbers, dashes and underscores."
                )
            }

            val moduleOwner = findModuleNameOwner(id)
            if (moduleOwner != null) {
                return PluginsController.PluginValidationResult(
                    null,
                    "Plugin '__id__' is already used as a Python module name by $moduleOwner. Choose a different '__id__'."
                )
            }

            val appVersion = metadataMap["app_version"]
            if (appVersion != null) {
                val matcher = VERSION_PATTERN.matcher(appVersion)
                if (!matcher.matches()) {
                    return PluginsController.PluginValidationResult(
                        null,
                        "Invalid appVersion: $appVersion"
                    )
                }
                val operator = matcher.group(1) ?: return PluginsController.PluginValidationResult(
                    null,
                    "Invalid appVersion: $appVersion"
                )
                val targetVersion = matcher.group(2)?.trim()
                    ?: return PluginsController.PluginValidationResult(
                        null,
                        "Invalid appVersion: $appVersion"
                    )
                if (!AppUtils.compareVersions(
                        operator,
                        BuildVars.BUILD_VERSION_STRING,
                        targetVersion
                    )
                ) {
                    return PluginsController.PluginValidationResult(
                        null,
                        "Plugin requires app version $appVersion, but current is ${BuildVars.BUILD_VERSION_STRING}"
                    )
                }
            }

            val sdkVersion = metadataMap["sdk_version"]
            if (sdkVersion != null) {
                val matcher = VERSION_PATTERN.matcher(sdkVersion)
                if (!matcher.matches()) {
                    return PluginsController.PluginValidationResult(
                        null,
                        "Invalid sdkVersion: $sdkVersion"
                    )
                }
                val operator = matcher.group(1) ?: return PluginsController.PluginValidationResult(
                    null,
                    "Invalid sdkVersion: $sdkVersion"
                )
                val targetVersion = matcher.group(2)?.trim()
                    ?: return PluginsController.PluginValidationResult(
                        null,
                        "Invalid sdkVersion: $sdkVersion"
                    )
                if (!AppUtils.compareVersions(operator, SDK_VERSION, targetVersion)) {
                    return PluginsController.PluginValidationResult(
                        null,
                        "Plugin requires sdk version $sdkVersion, but current is $SDK_VERSION"
                    )
                }
            }

            val metadata = Plugin(id, requireNotNull(name))
            metadata.setEngine(PluginsConstants.PYTHON)
            metadata.setAuthor(
                metadataMap["author"] ?: LocaleController.getString(R.string.PluginNoAuthor)
            )
            metadata.setDescription(
                metadataMap["description"]
                    ?: LocaleController.getString(R.string.PluginNoDescription)
            )
            metadata.setIcon(metadataMap["icon"])
            metadata.setVersion(metadataMap["version"] ?: "1.0")
            metadata.setAppVersion(appVersion)
            metadata.setSdkVersion(sdkVersion)

            val requirements = metadataMap["requirements"]
            if (!requirements.isNullOrEmpty()) {
                metadata.setRequirements(
                    requirements.split(Regex(",(?!\\s*[<>=!~(])"))
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                )
            }
            metadata.setEnabled(
                getPluginsController().preferences.getBoolean(
                    PluginsController.PREF_PLUGIN_ENABLED_KEY_PREFIX + id,
                    false
                )
            )
            return PluginsController.PluginValidationResult(metadata, null)
        } catch (e: PyException) {
            FileLog.e("Failed to parse metadata from $filePath. Error: ${e.message}", e)
            return PluginsController.PluginValidationResult(null, e.message)
        } catch (e: Throwable) {
            FileLog.e("Unexpected error validating plugin $filePath", e)
            return PluginsController.PluginValidationResult(null, e.message)
        }
    }

    fun parsePySettingDefinitions(pyDefinitionsList: List<PyObject>): List<SettingItem> {
        val javaSettings = ArrayList<SettingItem>(pyDefinitionsList.size)
        for (defMap in pyDefinitionsList) {
            val itemType = PyObjectUtils.getString(defMap, PluginsConstants.Settings.TYPE, null)
            if (itemType == null) {
                FileLog.w("A setting item in a plugin is missing its 'type'. Skipping.")
                continue
            }

            val itemKey = PyObjectUtils.getString(defMap, PluginsConstants.Settings.KEY, null)
            val itemText = PyObjectUtils.getString(defMap, PluginsConstants.Settings.TEXT, null)
            val itemSubtext =
                PyObjectUtils.getString(defMap, PluginsConstants.Settings.SUBTEXT, null)
            val itemIcon = PyObjectUtils.getString(defMap, PluginsConstants.Settings.ICON, null)
            val itemOnChange = defMap[PluginsConstants.Settings.ON_CHANGE]
            val itemOnLongClick = defMap[PluginsConstants.Settings.ON_LONG_CLICK]
            val itemLinkAlias =
                PyObjectUtils.getString(defMap, PluginsConstants.Settings.LINK_ALIAS, null)
            val itemDefault = defMap[PluginsConstants.Settings.DEFAULT]
            val itemOnClick = defMap[PluginsConstants.Settings.ON_CLICK]
            val createSubFragment = defMap[PluginsConstants.Settings.CREATE_SUB_FRAGMENT]

            val currentJavaItem = when (itemType) {
                PluginsConstants.Settings.TYPE_HEADER -> {
                    if (itemText != null) HeaderSetting(itemText) else null
                }

                PluginsConstants.Settings.TYPE_SWITCH -> {
                    if (itemKey != null && itemText != null && itemDefault != null) {
                        SwitchSetting(
                            itemKey,
                            itemText,
                            itemDefault.toBoolean(),
                            itemSubtext,
                            itemIcon,
                            itemOnChange,
                            itemOnLongClick,
                            itemLinkAlias
                        )
                    } else {
                        null
                    }
                }

                PluginsConstants.Settings.TYPE_SELECTOR -> {
                    val itemsList =
                        PyObjectUtils.getStringArray(defMap, PluginsConstants.Settings.ITEMS, null)
                    if (itemKey != null && itemText != null && !itemsList.isNullOrEmpty() && itemDefault != null) {
                        SelectorSetting(
                            itemKey,
                            itemText,
                            itemDefault.toInt(),
                            itemsList,
                            itemIcon,
                            itemOnChange,
                            itemOnLongClick,
                            itemLinkAlias
                        )
                    } else {
                        null
                    }
                }

                PluginsConstants.Settings.TYPE_INPUT -> {
                    if (itemKey != null && itemText != null) {
                        InputSetting(
                            itemKey,
                            itemText,
                            itemDefault?.toString() ?: "",
                            itemSubtext,
                            itemIcon,
                            itemOnChange,
                            itemOnLongClick,
                            itemLinkAlias
                        )
                    } else {
                        null
                    }
                }

                PluginsConstants.Settings.TYPE_EDIT_TEXT -> {
                    val hint = PyObjectUtils.getString(defMap, PluginsConstants.Settings.HINT, null)
                    val multiline =
                        PyObjectUtils.getBoolean(defMap, PluginsConstants.Settings.MULTILINE, false)
                    val maxLength =
                        PyObjectUtils.getInt(defMap, PluginsConstants.Settings.MAX_LENGTH, 256)
                    val mask = PyObjectUtils.getString(defMap, PluginsConstants.Settings.MASK, null)
                    if (itemKey != null && hint != null) {
                        EditTextSetting(
                            itemKey,
                            hint,
                            itemDefault?.toString() ?: "",
                            multiline,
                            maxLength,
                            mask,
                            itemOnChange
                        )
                    } else {
                        null
                    }
                }

                PluginsConstants.Settings.TYPE_TEXT -> {
                    val accent =
                        PyObjectUtils.getBoolean(defMap, PluginsConstants.Settings.ACCENT, false)
                    val red = PyObjectUtils.getBoolean(defMap, PluginsConstants.Settings.RED, false)
                    if (itemText != null) {
                        TextSetting(
                            itemText,
                            itemSubtext,
                            itemIcon,
                            accent,
                            red,
                            itemOnClick,
                            createSubFragment,
                            itemOnLongClick,
                            itemLinkAlias
                        )
                    } else {
                        null
                    }
                }

                PluginsConstants.Settings.TYPE_DIVIDER -> DividerSetting(itemText)
                PluginsConstants.Settings.TYPE_CUSTOM -> {
                    val view = defMap[PluginsConstants.Settings.VIEW]
                    val item = defMap[PluginsConstants.Settings.ITEM]
                    val factory = defMap[PluginsConstants.Settings.FACTORY]
                    val args = defMap[PluginsConstants.Settings.FACTORY_ARGS]
                    when {
                        factory != null -> {
                            val javaFactory = PyObjectUtils.toJavaCompat(
                                factory,
                                CustomSetting.Factory::class.java
                            )
                            if (javaFactory == null) {
                                null
                            } else if (args == null) {
                                CustomSetting(
                                    javaFactory,
                                    itemOnClick,
                                    createSubFragment,
                                    itemOnLongClick,
                                    itemLinkAlias
                                )
                            } else {
                                CustomSetting(
                                    javaFactory,
                                    args,
                                    itemOnClick,
                                    createSubFragment,
                                    itemOnLongClick,
                                    itemLinkAlias
                                )
                            }
                        }

                        item != null -> {
                            val javaItem = PyObjectUtils.toJavaCompat(item, UItem::class.java)
                            if (javaItem != null) {
                                CustomSetting(
                                    javaItem,
                                    itemOnClick,
                                    createSubFragment,
                                    itemOnLongClick,
                                    itemLinkAlias
                                )
                            } else {
                                null
                            }
                        }

                        view != null -> {
                            val javaView = PyObjectUtils.toJavaCompat(view, View::class.java)
                            if (javaView != null) {
                                CustomSetting(
                                    javaView,
                                    itemOnClick,
                                    createSubFragment,
                                    itemOnLongClick,
                                    itemLinkAlias
                                )
                            } else {
                                null
                            }
                        }

                        else -> null
                    }
                }

                else -> null
            }

            if (currentJavaItem != null) {
                javaSettings.add(currentJavaItem)
            }
        }
        return javaSettings
    }

    override fun loadPluginSettings(id: String): List<SettingItem>? {
        try {
            val currentPluginState = getPluginsController().plugins[id]
            val pluginInstance = pluginInstances[id]
            if (!getPluginsController().isPluginActive(currentPluginState) || pluginInstance == null) {
                getPluginsController().invalidatePluginSettings(id)
                return null
            }

            val pyDefinitions =
                pluginInstance.callAttr(PluginsConstants.CREATE_SETTINGS) ?: return null
            val pyDefinitionsList = pyDefinitions.asList()
            if (pyDefinitionsList.isEmpty()) {
                return null
            }
            return parsePySettingDefinitions(pyDefinitionsList)
        } catch (e: Exception) {
            FileLog.e("Failed to load plugin settings", e)
            return null
        }
    }

    override fun executeOnAppEvent(eventType: String) {
        if (!sdkInitialized || pluginsSafeMode) {
            return
        }
        val appEventClass = getPython()?.getModule("base_plugin")?.get("AppEvent") ?: return
        val appEvent = appEventClass.call(eventType)
        try {
            val currentDebuggerListener = debuggerListener
            if (currentDebuggerListener != null) {
                try {
                    currentDebuggerListener.callAttr(PluginsConstants.ON_APP_EVENT, appEvent)
                } catch (e: PyException) {
                    FileLog.e("Failed to execute app event for debugger listener", e)
                }
            }

            for ((pluginId, instance) in pluginInstances.entries) {
                if (getPluginsController().isPluginActive(pluginId)) {
                    getPluginsController().watchdog.onPluginExecutionStarted(pluginId)
                    try {
                        instance.callAttr(PluginsConstants.ON_APP_EVENT, appEvent)
                    } catch (e: PyException) {
                        FileLog.e("Failed to execute app $eventType for $pluginId", e)
                    } finally {
                        getPluginsController().watchdog.onPluginExecutionFinished(pluginId)
                    }
                }
            }
        } finally {
            PyObjectUtils.closeSafely(appEvent)
        }
    }

    private fun interface PyMethodCaller<T> {
        @Throws(PyException::class)
        fun call(instance: PyObject, value: T?): PyObject?
    }

    private fun <T> executeHook(
        pluginInstance: PyObject?,
        initialValue: T?,
        valueClass: Class<T>,
        pyResultKey: String,
        caller: PyMethodCaller<T>,
        errorLogger: Utilities.Callback<Throwable>
    ): PluginsController.HookResult<T> {
        var modifiedValue = initialValue
        if (pluginInstance != null) {
            try {
                val pyResult = caller.call(pluginInstance, modifiedValue)
                if (pyResult != null) {
                    try {
                        val strategy = PyObjectUtils.getString(
                            pyResult,
                            PluginsConstants.STRATEGY,
                            PluginsConstants.Strategy.DEFAULT
                        )
                        if (strategy != null && strategy.endsWith(PluginsConstants.Strategy.CANCEL)) {
                            return PluginsController.HookResult(null, cancel = true, isFinal = false)
                        } else if (strategy != null && (strategy.endsWith(PluginsConstants.Strategy.MODIFY) || strategy.endsWith(
                                PluginsConstants.Strategy.MODIFY_FINAL
                            ))
                        ) {
                            val modifiedObj = pyResult[pyResultKey]
                            if (modifiedObj != null) {
                                try {
                                    modifiedValue = modifiedObj.toJava(valueClass)
                                } catch (e: ClassCastException) {
                                    errorLogger.run(e)
                                }
                            }
                            if (strategy.endsWith(PluginsConstants.Strategy.MODIFY_FINAL)) {
                                return PluginsController.HookResult(
                                    modifiedValue,
                                    cancel = false,
                                    isFinal = true
                                )
                            }
                        }
                    } finally {
                        PyObjectUtils.closeSafely(pyResult)
                    }
                }
            } catch (e: Throwable) {
                errorLogger.run(e)
            }
        }
        return PluginsController.HookResult(modifiedValue, cancel = false, isFinal = false)
    }

    private fun <T> executeHook(
        pluginId: String,
        initialValue: T?,
        valueClass: Class<T>,
        pyResultKey: String,
        caller: PyMethodCaller<T>,
        errorLogger: Utilities.Callback<Throwable>
    ): PluginsController.HookResult<T> {
        return executeHook(
            pluginInstances[pluginId],
            initialValue,
            valueClass,
            pyResultKey,
            caller,
            errorLogger
        )
    }

    override fun executePreRequestHook(
        requestName: String,
        account: Int,
        request: TLObject?,
        pluginId: String
    ): PluginsController.HookResult<TLObject> {
        return executeHook(
            pluginId,
            request,
            TLObject::class.java,
            PluginsConstants.REQUEST,
            { instance, value ->
                instance.callAttr(
                    "pre_request_hook",
                    requestName,
                    account,
                    value
                )
            },
            { e ->
                FileLog.e(
                    "Failed to execute pre_request_hook in $pluginId for $requestName",
                    e
                )
            }
        )
    }

    fun executePostRequestHook(
        requestName: String,
        account: Int,
        response: TLObject?,
        error: TLRPC.TL_error?,
        pluginInstance: PyObject?
    ): PluginsController.HookResult<PluginsHooks.PostRequestResult> {
        var modifiedResponse = response
        var modifiedError = error

        if (pluginInstance != null) {
            try {
                val pyResult = pluginInstance.callAttr(
                    "post_request_hook",
                    requestName,
                    account,
                    modifiedResponse,
                    modifiedError
                )
                if (pyResult != null) {
                    try {
                        val strategy = PyObjectUtils.getString(pyResult, PluginsConstants.STRATEGY, "")
                        if (strategy != null && (strategy.endsWith(PluginsConstants.Strategy.MODIFY) || strategy.endsWith(
                                PluginsConstants.Strategy.MODIFY_FINAL
                            ))
                        ) {
                            val modifiedResponseObj = pyResult[PluginsConstants.RESPONSE]
                            if (modifiedResponseObj != null) {
                                try {
                                    modifiedResponse = modifiedResponseObj.toJava(TLObject::class.java)
                                } catch (e: ClassCastException) {
                                    FileLog.e("Bad response type from post_request_hook for $requestName", e)
                                }
                            }
                            val modifiedErrorObj = pyResult[PluginsConstants.ERROR]
                            if (modifiedErrorObj != null) {
                                try {
                                    modifiedError = modifiedErrorObj.toJava(TLRPC.TL_error::class.java)
                                } catch (e: ClassCastException) {
                                    FileLog.e("Bad error type from post_request_hook for $requestName", e)
                                }
                            }
                            if (strategy.endsWith(PluginsConstants.Strategy.MODIFY_FINAL)) {
                                return PluginsController.HookResult(
                                    PluginsHooks.PostRequestResult(
                                        modifiedResponse,
                                        modifiedError
                                    ), cancel = false, isFinal = true
                                )
                            }
                        }
                    } finally {
                        PyObjectUtils.closeSafely(pyResult)
                    }
                }
            } catch (e: Throwable) {
                FileLog.e("Failed to execute post_request_hook for $requestName", e)
            }
        }

        return PluginsController.HookResult(
            PluginsHooks.PostRequestResult(
                modifiedResponse,
                modifiedError
            ), false, isFinal = false
        )
    }

    override fun executePostRequestHook(
        requestName: String,
        account: Int,
        response: TLObject?,
        error: TLRPC.TL_error?,
        pluginId: String
    ): PluginsController.HookResult<PluginsHooks.PostRequestResult> {
        return executePostRequestHook(requestName, account, response, error, pluginInstances[pluginId])
    }

    override fun executeUpdateHook(
        updateName: String,
        account: Int,
        update: TLRPC.Update?,
        pluginId: String
    ): PluginsController.HookResult<TLRPC.Update> {
        return executeHook(
            pluginId,
            update,
            TLRPC.Update::class.java,
            PluginsConstants.UPDATE,
            { instance, value ->
                instance.callAttr(
                    "on_update_hook",
                    updateName,
                    account,
                    value
                )
            },
            { e ->
                FileLog.e(
                    "Failed to execute on_update_hook for $updateName",
                    e
                )
            }
        )
    }

    override fun executeUpdatesHook(
        containerName: String,
        account: Int,
        updates: TLRPC.Updates?,
        pluginId: String
    ): PluginsController.HookResult<TLRPC.Updates> {
        return executeHook(
            pluginId,
            updates,
            TLRPC.Updates::class.java,
            PluginsConstants.UPDATES,
            { instance, value ->
                instance.callAttr(
                    "on_updates_hook",
                    containerName,
                    account,
                    value
                )
            },
            { e ->
                FileLog.e(
                    "Failed to execute on_updates_hook for $containerName",
                    e
                )
            }
        )
    }

    override fun executeSendMessageHook(
        account: Int,
        params: SendMessagesHelper.SendMessageParams?,
        pluginId: String
    ): PluginsController.HookResult<SendMessagesHelper.SendMessageParams> {
        return executeHook(
            pluginId,
            params,
            SendMessagesHelper.SendMessageParams::class.java,
            PluginsConstants.PARAMS,
            { instance, value ->
                instance.callAttr(
                    "on_send_message_hook",
                    account,
                    value
                )
            },
            { e ->
                FileLog.e(
                    "Failed to execute on_send_message_hook for $pluginId",
                    e
                )
            }
        )
    }

    fun fetchParameterValue(filePath: String?, parameterName: String): String? {
        if (filePath == null) {
            return null
        }
        return try {
            val file = File(filePath)
            if (!file.exists() || !file.isFile) {
                return null
            }
            parsePluginMetadata(filePath)[parameterName]
        } catch (_: Exception) {
            null
        }
    }

    override fun parsePluginMetadata(filePath: String?): Map<String, String> {
        val metadata = HashMap<String, String>()
        if (filePath == null) {
            return metadata
        }

        val file = File(filePath)
        if (!file.exists() || !file.isFile) {
            return metadata
        }

        val currentPython = getPython()
        if (currentPython == null) {
            FileLog.e("Python engine not initialized, cannot parse metadata for $filePath")
            return metadata
        }

        try {
            val metadataParser = currentPython.getModule("extera_utils.metadata_parser")
            val pyMetadataDict = metadataParser.callAttr("get_metadata", filePath)
            if (pyMetadataDict != null) {
                for ((key, value) in pyMetadataDict.asMap()) {
                    metadata[key.toString()] = value.toString()
                }
            }
        } catch (e: PyException) {
            FileLog.e("Failed to parse metadata from $filePath. Error: ${e.message}", e)
            throw e
        }
        return metadata
    }

    override fun getPluginSetting(pluginId: String, key: String, defaultValue: Any?): Any? {
        val pluginCache = settingsCache[pluginId]
        if (pluginCache != null && pluginCache.containsKey(key)) {
            return pluginCache[key]
        }

        val currentPython = getPython() ?: return defaultValue
        try {
            val pySettingsModule = currentPython.getModule("plugin_settings")
            val result = pySettingsModule.callAttr("get_setting", pluginId, key, defaultValue)
                ?: return defaultValue
            val javaResult: Any = when (defaultValue) {
                is Boolean -> result.toBoolean()
                is Int -> result.toInt()
                is String -> result.toString()
                is Float -> result.toFloat()
                is Long -> result.toLong()
                null -> result.toJava(Any::class.java)
                else -> result.toJava(defaultValue.javaClass)
            }
            settingsCache.computeIfAbsent(pluginId) { ConcurrentHashMap() }[key] = javaResult
            return javaResult
        } catch (e: PyException) {
            FileLog.e("Failed to get plugin setting $pluginId/$key", e)
            return defaultValue
        }
    }

    override fun setPluginSetting(pluginId: String, key: String, value: Any?) {
        settingsCache.computeIfAbsent(pluginId) { ConcurrentHashMap() }[key] = value
        val currentPython = getPython() ?: return
        try {
            val pySettingsModule = currentPython.getModule("plugin_settings")
            pySettingsModule.callAttr("set_setting", pluginId, key, value)
        } catch (e: PyException) {
            FileLog.e("Failed to set plugin setting $pluginId/$key", e)
        }
    }

    override fun clearPluginSettings(pluginId: String) {
        settingsCache.remove(pluginId)
        val currentPython = getPython() ?: return
        try {
            val pySettingsModule = currentPython.getModule("plugin_settings")
            pySettingsModule.callAttr("clear_settings", pluginId)
        } catch (e: PyException) {
            FileLog.e("Failed to clear plugin settings for $pluginId", e)
        }
    }

    override fun getAllPluginSettings(pluginId: String): Map<String, *>? {
        val currentPython = getPython() ?: return null
        try {
            val pySettingsModule = currentPython.getModule("plugin_settings")
            val result = pySettingsModule.callAttr("get_all_settings", pluginId)
            if (result != null) {
                val javaMap = HashMap<String, Any?>()
                for ((key, value) in result.asMap()) {
                    if (key != null) {
                        javaMap[key.toString()] = value?.toJava(Any::class.java)
                    }
                }
                settingsCache[pluginId] = ConcurrentHashMap(javaMap)
                return javaMap
            }
        } catch (e: PyException) {
            FileLog.e("Failed to get all plugin settings for $pluginId", e)
        }
        return null
    }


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
    private enum class SdkState {
        READY,
        STARTING,
        PYTHON_FAILED,
        INSTALL_FAILED,
        START_FAILED
    }
}
