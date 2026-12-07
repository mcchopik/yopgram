package com.exteragram.messenger.utils.chats

import org.telegram.messenger.FileLoader
import org.telegram.messenger.MessageObject
import java.io.File

class ChatUtils private constructor() {
    fun getPathToMessage(message: MessageObject?): String {
        if (message == null) return ""
        val attachment = message.messageOwner?.attachPath
        if (!attachment.isNullOrEmpty() && File(attachment).isFile) return attachment
        return FileLoader.getInstance(message.currentAccount).getPathToMessage(message.messageOwner).absolutePath
    }
    companion object {
        private val instance = ChatUtils()
        @JvmStatic fun getInstance() = instance
    }
}
