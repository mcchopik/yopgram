package com.exteragram.messenger.plugins.ui.components

import com.exteragram.messenger.utils.chats.ChatUtils
import org.telegram.messenger.MessageObject

/** File parameters consumed by the original controller; confirmation is rendered by Yopgram. */
class InstallPluginBottomSheet {
    class PluginInstallParams(val filePath: String) {
        val trusted = false
        companion object {
            @JvmStatic @JvmOverloads fun of(message: MessageObject, path: String? = null) =
                PluginInstallParams(path ?: ChatUtils.getInstance().getPathToMessage(message))
            @JvmStatic fun untrusted(path: String) = PluginInstallParams(path)
        }
    }
}
