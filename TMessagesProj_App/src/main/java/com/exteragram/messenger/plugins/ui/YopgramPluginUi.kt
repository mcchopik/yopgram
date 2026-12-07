package com.exteragram.messenger.plugins.ui

import android.content.Intent
import android.net.Uri
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.messenger.plugins.YopgramPluginController
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.YopgramSettingsActivity
import java.io.File

/** Navigation adapter between the original Extera engine and Yopgram's settings. */
object YopgramPluginUi {
    @JvmStatic fun manager(fragment: BaseFragment) {
        fragment.parentActivity?.let { it.startActivity(YopgramPluginController.createActivityIntent(it)) }
    }
    @JvmStatic fun install(fragment: BaseFragment, path: String) {
        fragment.presentFragment(org.telegram.ui.YopgramPluginsFragment(Uri.fromFile(File(path))))
    }
    @JvmStatic fun safeMode(fragment: BaseFragment) {
        fragment.showDialog(AlertDialog.Builder(fragment.parentActivity, fragment.resourceProvider)
            .setTitle(LocaleController.getString(R.string.YopgramPlugins))
            .setMessage(LocaleController.getString(R.string.YopgramPluginsUnavailable))
            .setPositiveButton(LocaleController.getString(R.string.OK), null).create())
    }
    @JvmStatic fun viewFile(fragment: BaseFragment, file: File) {
        fragment.showDialog(AlertDialog.Builder(fragment.parentActivity, fragment.resourceProvider)
            .setTitle(file.name)
            .setMessage(file.readText().take(65536))
            .setPositiveButton(LocaleController.getString(R.string.OK), null).create())
    }
}
