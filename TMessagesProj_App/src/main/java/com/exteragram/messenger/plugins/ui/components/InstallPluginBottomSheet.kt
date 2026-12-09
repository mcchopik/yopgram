package com.exteragram.messenger.plugins.ui.components

import android.graphics.drawable.Drawable
import com.exteragram.messenger.plugins.PluginsController
import com.exteragram.messenger.utils.chats.ChatUtils
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.R
import org.telegram.messenger.Utilities
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.Components.BulletinFactory
import java.io.File

/** Shared installer for Python files and structured archives using Yopgram's dialogs. */
class InstallPluginBottomSheet(
    private val fragment: BaseFragment,
    private val validation: PluginsController.PluginValidationResult,
    private val params: PluginInstallParams,
) {
    fun show() {
        val activity = fragment.parentActivity ?: return
        if (fragment.isFinished) return
        validation.error?.let {
            finishInstall(it)
            return
        }
        val plugin = validation.plugin ?: return
        val blocked = params.requiredPlugins.any { it.state != RequiredPluginInfo.STATE_SATISFIED }
        val requirements = params.requiredPlugins.joinToString("\n") {
            listOfNotNull(it.name ?: it.id, it.requiredVersion, it.currentVersion, it.downloadUrl)
                .filter { value -> value.isNotBlank() }.joinToString(" · ")
        }.takeIf { it.isNotEmpty() }
        val builder = AlertDialog.Builder(activity, fragment.resourceProvider)
            .setTitle(if (blocked) params.blockedTitle ?: plugin.getName() else plugin.getName())
            .setMessage(listOfNotNull(plugin.getDescription(), params.blockedSubtitle, requirements,
                params.bundledPackages.takeIf { it.isNotEmpty() }?.joinToString(", ")).joinToString("\n\n"))
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
        if (!blocked) builder.setPositiveButton(LocaleController.getString(R.string.YopgramPluginsInstall)) { _, _ ->
            PluginsController.runOnPluginsQueue {
                try {
                    val engine = PluginsController.getPluginEngine(File(params.filePath))
                    if (engine == null) {
                        finishInstall(LocaleController.getString(R.string.YopgramPluginsUnavailable))
                    } else {
                        engine.loadPluginFromFile(params.filePath, plugin,
                            Utilities.Callback<String> { error -> finishInstall(error) }, null)
                    }
                } catch (error: Exception) {
                    FileLog.e(error)
                    finishInstall(error.message ?: LocaleController.getString(R.string.YopgramPluginsUnavailable))
                } catch (error: LinkageError) {
                    FileLog.e(error)
                    finishInstall(LocaleController.getString(R.string.YopgramPluginsUnavailable))
                }
            }
        }
        fragment.showDialog(builder.create())
    }

    private fun finishInstall(error: String?) {
        AndroidUtilities.runOnUIThread {
            if (fragment.isFinished || fragment.parentActivity == null) return@runOnUIThread
            if (error != null) {
                if (BulletinFactory.canShowBulletin(fragment)) {
                    BulletinFactory.of(fragment).createErrorBulletin(error).show()
                }
            } else {
                fragment.presentFragment(org.telegram.ui.YopgramPluginsFragment())
            }
        }
    }

    class PluginInstallParams(@JvmField val filePath: String) {
        @JvmField val trusted = false
        @JvmField var iconDrawable: Drawable? = null
        @JvmField var requiredPlugins: List<RequiredPluginInfo> = emptyList()
        @JvmField var bundledPackages: List<String> = emptyList()
        @JvmField var blockedTitle: String? = null
        @JvmField var blockedSubtitle: String? = null
        fun getFilePath() = filePath
        fun getTrusted() = trusted
        companion object {
            @JvmStatic @JvmOverloads fun of(message: MessageObject, path: String? = null) =
                PluginInstallParams(path ?: ChatUtils.getInstance().getPathToMessage(message))
            @JvmStatic fun untrusted(path: String) = PluginInstallParams(path)
        }
    }
}

class RequiredPluginInfo(@JvmField val id: String) {
    @JvmField var name: String? = null
    @JvmField var requiredVersion: String? = null
    @JvmField var currentVersion: String? = null
    @JvmField var downloadUrl: String? = null
    @JvmField var state = STATE_MISSING
    companion object {
        const val STATE_SATISFIED = 0
        const val STATE_MISSING = 1
        const val STATE_DISABLED = 2
        const val STATE_OUTDATED = 3
    }
}
