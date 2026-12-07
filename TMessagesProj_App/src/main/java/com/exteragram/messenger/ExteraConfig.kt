/* Yopgram host preferences for the imported exteraGram plugin engine. */
package com.exteragram.messenger

import android.content.Context
import org.telegram.messenger.ApplicationLoader

val preferences get() = ApplicationLoader.applicationContext.getSharedPreferences("yopgram_extera_host", Context.MODE_PRIVATE)
val editor get() = preferences.edit()
val pluginsEngine get() = true
val pluginsDevMode get() = false
val pluginsDisableArtOpts get() = false
var pluginsSafeMode: Boolean
    get() = ExteraConfig.pluginsSafeMode
    set(value) { ExteraConfig.pluginsSafeMode = value; preferences.edit().putBoolean("pluginsSafeMode", value).apply() }
var pinnedPlugins: Set<String>
    get() = preferences.getStringSet("pinnedPlugins", emptySet()) ?: emptySet()
    set(value) { preferences.edit().putStringSet("pinnedPlugins", value).apply() }

class ExteraConfig {
    companion object {
        @JvmField var pluginsDevMode = false
        @JvmField var pluginsSafeMode = preferences.getBoolean("pluginsSafeMode", false)
        @JvmStatic fun getPluginsDevMode() = false
        @JvmStatic fun getPluginsSafeMode() = ExteraConfig.pluginsSafeMode
    }
}
