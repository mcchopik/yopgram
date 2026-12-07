/* Yopgram navigation and cells for exteraGram's original setting models and callbacks. */
package com.exteragram.messenger.plugins.ui

import android.content.Context
import android.text.InputType
import android.view.View
import com.chaquo.python.PyObject
import com.exteragram.messenger.plugins.Plugin
import com.exteragram.messenger.plugins.PluginsController
import com.exteragram.messenger.plugins.PythonPluginsEngine
import com.exteragram.messenger.plugins.models.*
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.*

class PluginSettingsActivity @JvmOverloads constructor(
    private val plugin: Plugin,
    private val customTitle: String? = null,
    private val definitions: List<SettingItem>? = null,
) : UniversalFragment(), NotificationCenter.NotificationCenterDelegate {
    private val controller get() = PluginsController.getInstance()
    private val settingItems get() = definitions ?: controller.settings[plugin.getId()].orEmpty()
    override fun useSimpleActionBar() = true
    override fun getTitle(): CharSequence = customTitle ?: plugin.getName()
    override fun getListViewForSimpleGlass(): RecyclerListView? = listView
    override fun createView(context: Context): View {
        setHasOwnBackground(true)
        val view = super.createView(context)
        listView.setSections()
        listView.setSectionsDrawBackground(true)
        return view
    }
    override fun onFragmentCreate(): Boolean {
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.pluginSettingsRegistered)
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.pluginSettingsUnregistered)
        return super.onFragmentCreate()
    }
    override fun onFragmentDestroy() {
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.pluginSettingsRegistered)
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.pluginSettingsUnregistered)
        super.onFragmentDestroy()
    }
    override fun didReceivedNotification(id: Int, account: Int, vararg args: Any?) {
        if (args.firstOrNull() == plugin.getId()) listView?.adapter?.update(true)
    }
    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        for ((index, setting) in settingItems.withIndex()) {
            val id = index + 1
            val row = when (setting) {
                is HeaderSetting -> UItem.asHeader(setting.text)
                is DividerSetting -> UItem.asShadow(setting.text)
                is SwitchSetting -> UItem.asCheck(id, setting.text).setChecked(
                    controller.getPluginSettingBoolean(plugin.getId(), setting.key, setting.defaultValue))
                is SelectorSetting -> {
                    val selected = controller.getPluginSettingInt(plugin.getId(), setting.key, setting.defaultValue)
                    UItem.asButton(id, setting.text, setting.items?.getOrNull(selected))
                }
                is InputSetting -> UItem.asButton(id, setting.text,
                    controller.getPluginSettingString(plugin.getId(), setting.key, setting.defaultValue))
                is EditTextSetting -> UItem.asButton(id, setting.hint,
                    controller.getPluginSettingString(plugin.getId(), setting.key, setting.defaultValue))
                is TextSetting -> UItem.asButton(id, setting.text, setting.subtext)
                is CustomSetting -> setting.item ?: setting.factory?.create(plugin, setting, setting.factoryArgs)
                else -> null
            }
            if (row != null) {
                row.id = id
                row.settingItem = setting
                items.add(row)
            }
            if (setting is SwitchSetting && !setting.subtext.isNullOrEmpty()) items.add(UItem.asShadow(setting.subtext))
        }
    }
    private fun commit(key: String?, value: Any, callback: PyObject?) {
        if (key == null) return
        PluginsController.runOnPluginsQueue {
            try {
                controller.setPluginSetting(plugin.getId(), key, value)
                callback?.call(value)
            } catch (error: Throwable) { FileLog.e(error) }
            AndroidUtilities.runOnUIThread { listView?.adapter?.update(true) }
        }
    }
    private fun edit(key: String?, text: String?, value: String?, callback: PyObject?, multiline: Boolean = false) {
        val input = EditTextBoldCursor(context)
        input.setTextSize(18f)
        input.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText))
        input.setInputType(InputType.TYPE_CLASS_TEXT or if (multiline) InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0)
        input.setSingleLine(!multiline)
        input.setText(value)
        input.setPadding(AndroidUtilities.dp(24f), AndroidUtilities.dp(16f), AndroidUtilities.dp(24f), AndroidUtilities.dp(16f))
        showDialog(AlertDialog.Builder(parentActivity, resourceProvider).setTitle(text).setView(input)
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .setPositiveButton(LocaleController.getString(R.string.Save)) { _, _ -> commit(key, input.text.toString(), callback) }.create())
        input.requestFocus()
        AndroidUtilities.showKeyboard(input)
    }
    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        when (val setting = item.settingItem) {
            is SwitchSetting -> commit(setting.key, !item.checked, setting.onChangeCallback)
            is SelectorSetting -> {
                val choices = setting.items.orEmpty()
                showDialog(AlertDialog.Builder(parentActivity, resourceProvider).setTitle(setting.text)
                    .setItems(choices) { _, selected -> commit(setting.key, selected, setting.onChangeCallback) }.create())
            }
            is InputSetting -> edit(setting.key, setting.text, item.textValue?.toString(), setting.onChangeCallback)
            is EditTextSetting -> edit(setting.key, setting.hint, item.textValue?.toString(), setting.onChangeCallback, setting.multiline)
            is TextSetting -> {
                val create = setting.createSubFragmentCallback
                if (create != null) openSubpage(setting.text, create)
                else setting.onClickCallback?.let { callback -> invoke(callback, view) }
            }
            is CustomSetting -> {
                if (setting.createSubFragmentCallback != null) openSubpage(null, setting.createSubFragmentCallback!!)
                else if (setting.onClickCallback != null) invoke(setting.onClickCallback!!, view)
                else setting.factory?.onClick(plugin, item, view)
            }
        }
    }
    private fun invoke(callback: PyObject, view: View) {
        AndroidUtilities.runOnUIThread { try { callback.call(view) } catch (error: Throwable) { FileLog.e(error) } }
    }
    private fun openSubpage(title: String?, callback: PyObject) {
        PluginsController.runOnPluginsQueue {
            try {
                val engine = PluginsController.getEngines()["python"] as PythonPluginsEngine
                val result = callback.call() ?: return@runOnPluginsQueue
                val settings = engine.parsePySettingDefinitions(result.asList())
                AndroidUtilities.runOnUIThread { presentFragment(PluginSettingsActivity(plugin, title, settings)) }
            } catch (error: Throwable) { FileLog.e(error) }
        }
    }
    override fun onLongClick(item: UItem, view: View, position: Int, x: Float, y: Float): Boolean {
        val setting = item.settingItem as? SettingItem ?: return false
        val callback = setting.onLongClickCallback ?: return false
        invoke(callback, view)
        return true
    }
}
