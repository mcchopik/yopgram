package org.telegram.ui

import android.view.View
import com.exteragram.messenger.plugins.PluginsController
import com.exteragram.messenger.plugins.ui.PluginsActivity
import com.exteragram.messenger.preferences.BasePreferencesActivity
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.R
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter
import java.io.File
import java.util.ArrayList

/** Credits refer to each supplied function only. The original engine handles installation and settings. */
class YopgramFunctionsActivity : BasePreferencesActivity() {
    private data class Feature(val file: String, val id: String, val name: String, val author: String)
    private val features = listOf(
        Feature("antispam.elyx", "antispam", "Antispam", "@lisurgut"),
        Feature("glass_touch.plugin", "glass_touch", "Glass Touch", "@vibecodersnotes, Claude"),
        Feature("ios_message_menu.plugin", "ios_message_menu", "iOS Message Menu", "@nufxa, @zerrkalv"),
        Feature("ios_profile_v2.plugin", "ios_profile_v2", "iOS Profile V2", "@nufxa"),
        Feature("seasons_flow.plugin", "seasons_flow", "Seasons Flow", "@exteraFlow"),
        Feature("unlimited_rounds.plugin", "unlimited_rounds", "Unlimited Rounds", "@Vernyak6"),
    )

    override fun getTitle(): String = getString(R.string.YopgramAdditionalFunctions)

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        for ((index, feature) in features.withIndex()) {
            items.add(UItem.asButton(index + 1, feature.name))
            items.add(UItem.asShadow(getString(R.string.YopgramFunctionAuthor) + ": " + feature.author))
        }
        items.add(UItem.asButton(100, getString(R.string.Plugins)))
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        if (item.id == 100) { presentFragment(PluginsActivity()); return }
        val feature = features.getOrNull(item.id - 1) ?: return
        val controller = PluginsController.getInstance()
        val installed = controller.plugins[feature.id]
        if (installed != null) {
            val engine = controller.getPluginEngine(feature.id)
            if (engine != null) engine.openPluginSettings(installed, this)
            return
        }
        try {
            val file = File(ApplicationLoader.applicationContext.cacheDir, feature.file)
            ApplicationLoader.applicationContext.assets.open("yopgram_features/${feature.file}").use { input ->
                file.outputStream().use { input.copyTo(it) }
            }
            controller.showInstallDialog(this, file.absolutePath)
        } catch (error: Exception) {
            FileLog.e(error)
            org.telegram.ui.Components.BulletinFactory.of(this)
                .createErrorBulletin(error.message ?: getString(R.string.UnknownError)).show()
        }
    }
}
