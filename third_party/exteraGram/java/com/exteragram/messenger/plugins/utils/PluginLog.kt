package com.exteragram.messenger.plugins.utils

import android.util.Log

/** Plugin diagnostics go to Android Logcat without creating persistent app log files. */
object PluginLog {
    private const val TAG = "ExteraPlugins"

    @JvmStatic
    fun d(message: String) {
        Log.d(TAG, message)
    }

    @JvmStatic
    fun w(message: String) {
        Log.w(TAG, message)
    }

    @JvmStatic
    fun e(message: String) {
        Log.e(TAG, message)
    }

    @JvmStatic
    fun e(message: String, error: Throwable) {
        Log.e(TAG, message, error)
    }

    @JvmStatic
    fun e(error: Throwable) {
        Log.e(TAG, error.message ?: error.javaClass.simpleName, error)
    }
}
