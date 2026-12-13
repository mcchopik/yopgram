package org.telegram.ui

import android.view.View
import android.widget.Toast
import com.exteragram.messenger.DefaultProfileTab
import com.exteragram.messenger.appicons.ui.AppIconsActivity
import com.exteragram.messenger.defaultProfileTab
import com.exteragram.messenger.glassMessageMenu
import com.exteragram.messenger.hidePhoneNumber
import com.exteragram.messenger.preferences.BasePreferencesActivity
import com.exteragram.messenger.preferences.MainPreferencesActivity
import com.exteragram.messenger.showIdAndDc
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.messenger.YopgramConfig as Config
import org.telegram.messenger.YopgramConfig.Option
import org.telegram.messenger.YopgramUpdateService as Transfer
import org.telegram.messenger.YopgramUpdater as Updater
import org.telegram.tgnet.ConnectionsManager
import org.telegram.ui.ActionBar.INavigationLayout.REBUILD_FLAG_REBUILD_LAST
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter
import org.telegram.ui.Components.YopgramSnow
import org.telegram.ui.Components.yopgram.YopgramUpdateSheet
import org.telegram.ui.Components.yopgram.IosAnimationPreviewSheet

class YopgramSettingsActivity @JvmOverloads constructor(private var openUpdates: Boolean = false) : BasePreferencesActivity() {
    private enum class Row {
        IOS, TOUCH, MENUS, GLASS, HOLD, SCROLL, ICON, PROFILE, PHONE, TAB, ID, CALLS, SPAM, ROUNDS, LIVE,
        WEATHER, SEASON, TILT, DEPTH, DENSITY, SPEED, ACCUMULATE, CLEAR, VERSION, CHANNEL, CHECK, DOWNLOAD, EXTERA,
        BLUR, MOTION_TEST
    }

    private var checking = false
    private var destroyed = false
    private var checkThread: Thread? = null
    private val profileTabs get() = arrayOf(getString(R.string.Default), getString(R.string.SharedMediaTab2), getString(R.string.SharedGroupsTab2))
    private val ids get() = arrayOf(getString(R.string.Hide), "Telegram API", "Bot API")
    private val channels = arrayOf("Beta", "Release")
    private val delays get() = arrayOf(getString(R.string.Default), "300 ms", "450 ms", "600 ms")
    private val seasons get() = arrayOf(R.string.YopgramSnowfall, R.string.YopgramPetals, R.string.YopgramLeaves,
        R.string.YopgramStars, R.string.YopgramHearts, R.string.YopgramRain).map { getString(it) }.toTypedArray()
    private val levels get() = arrayOf(getString(R.string.YopgramLow), getString(R.string.YopgramMedium), getString(R.string.YopgramHigh))
    private val blurPresets get() = arrayOf(
        getString(R.string.YopgramBlurOff), getString(R.string.YopgramBlurSoft),
        getString(R.string.YopgramBlurCurrent), getString(R.string.YopgramBlurMaximum),
        getString(R.string.YopgramBlurExtra)
    )

    override fun getTitle() = "Yopgram"

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        fun check(row: Row, label: Int, option: Option) {
            items.add(uCheck(row, getString(label), Config.isEnabled(option)))
        }
        fun header(label: Int) { items.add(UItem.asHeader(getString(label))) }
        fun info(label: Int) { items.add(UItem.asShadow(getString(label))) }
        header(R.string.Appearance)
        check(Row.IOS, R.string.YopgramIOS, Option.IOS_STYLE)
        if (Config.ios()) {
            check(Row.TOUCH, R.string.YopgramTouch, Option.GLASS_TOUCH)
            check(Row.MENUS, R.string.YopgramMenus, Option.SMOOTH_MENUS)
        }
        items.add(uCheck(Row.GLASS, getString(R.string.YopgramGlass), glassMessageMenu))
        items.add(uButton(Row.HOLD, getString(R.string.YopgramHold), value = delays[Config.getMenuHold()]))
        items.add(uCheck(Row.SCROLL, getString(R.string.YopgramScrollAnimations), Config.areScrollAnimationsEnabled()))
        items.add(uButton(Row.MOTION_TEST, getString(R.string.YopgramAnimationTest), value = getString(R.string.YopgramAnimationTestRun)))
        items.add(uButton(Row.BLUR, getString(R.string.YopgramBlurStrength), value = blurPresets[Config.getBlurPreset()]))
        items.add(uButton(Row.ICON, getString(R.string.AppIcon), R.drawable.menu_edit_appearance))
        info(R.string.YopgramIOSInfo)
        header(R.string.YopgramProfile)
        if (Config.ios()) check(Row.PROFILE, R.string.YopgramPortrait, Option.IOS_PROFILE)
        items.add(uCheck(Row.PHONE, getString(R.string.HidePhoneNumber), hidePhoneNumber))
        items.add(uButton(Row.TAB, getString(R.string.DefaultProfileTab), value = profileTabs[defaultProfileTab.ordinal]))
        items.add(uButton(Row.ID, getString(R.string.ShowIdAndDc), value = ids[showIdAndDc.coerceIn(0, 2)]))
        info(R.string.ShowIdAndDcInfo)
        if (Config.ios()) {
            header(R.string.YopgramCalls)
            check(Row.CALLS, R.string.YopgramCallGlass, Option.IOS_CALLS)
            info(R.string.YopgramCallInfo)
        }
        header(R.string.YopgramMessages)
        check(Row.SPAM, R.string.YopgramSpam, Option.ANTI_SPAM)
        info(R.string.YopgramSpamInfo)
        check(Row.ROUNDS, R.string.YopgramRounds, Option.LONG_ROUNDS)
        info(R.string.YopgramRoundsInfo)
        check(Row.LIVE, R.string.YopgramLiveTranscription, Option.LIVE_TRANSCRIPTION)
        info(R.string.YopgramLiveTranscriptionInfo)
        header(R.string.YopgramSeasons)
        check(Row.WEATHER, R.string.YopgramWeather, Option.SNOWFALL)
        if (YopgramSnow.isEnabled()) {
            items.add(uButton(Row.SEASON, getString(R.string.YopgramEffect), value = seasons[Config.getSeason()]))
            check(Row.TILT, R.string.YopgramTilt, Option.SEASON_TILT)
            check(Row.DEPTH, R.string.YopgramSnowDepth, Option.SNOW_DEPTH)
            items.add(uButton(Row.DENSITY, getString(R.string.YopgramSnowDensity), value = levels[Config.getSnowDensity()]))
            items.add(uButton(Row.SPEED, getString(R.string.YopgramSnowSpeed), value = levels[Config.getSnowSpeed()]))
            if (Config.getSeason() == 0) {
                check(Row.ACCUMULATE, R.string.YopgramSnowAccumulation, Option.SNOW_ACCUMULATION)
                items.add(uButton(Row.CLEAR, getString(R.string.YopgramClearSnow), accent = true))
            }
        }
        items.add(UItem.asShadow(null))
        header(R.string.YopgramUpdates)
        items.add(uButton(Row.VERSION, getString(R.string.YopgramInstalledVersion), value = Updater.installedVersion()))
        items.add(uButton(Row.CHANNEL, getString(R.string.YopgramUpdateChannel), value = channels[Config.getUpdateChannel().ordinal])
            .setEnabled(!checking && !Transfer.isDownloading()))
        items.add(uButton(Row.CHECK, getString(if (checking) R.string.YopgramCheckingUpdates else R.string.YopgramCheckUpdates),
            R.drawable.msg_download).setEnabled(!checking && !Transfer.isDownloading()))
        if (Transfer.getUpdate() != null || Updater.getAvailableUpdate() != null) {
            items.add(uButton(Row.DOWNLOAD, getString(if (Transfer.isDownloading()) R.string.YopgramDownloadingUpdate else R.string.YopgramInstallUpdate),
                value = if (Transfer.isDownloading()) "${Transfer.getProgress()}%" else null))
        }
        info(R.string.YopgramBackgroundDownloadInfo)
        header(R.string.YopgramAccountsDc)
        for (account in 0 until UserConfig.MAX_ACCOUNT_COUNT) {
            val config = UserConfig.getInstance(account)
            if (config.isClientActivated) items.add(uButton(100 + account, "ID ${config.clientUserId}",
                value = "DC ${ConnectionsManager.getInstance(account).currentDatacenterId}", searchable = false))
        }
        items.add(UItem.asShadow(null))
        items.add(uButton(Row.EXTERA, "exteraGram", R.drawable.msg_settings))
        info(R.string.YopgramExteraAttribution)
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        fun toggle(option: Option) = toggleBooleanSettingAndRefresh(item) { Config.toggle(option) }
        when (Row.entries.getOrNull(item.id - 1) ?: return) {
            Row.IOS -> {
                toggle(Option.IOS_STYLE)
                parentLayout.rebuildFragments(REBUILD_FLAG_REBUILD_LAST)
            }
            Row.TOUCH -> toggle(Option.GLASS_TOUCH)
            Row.MENUS -> toggle(Option.SMOOTH_MENUS)
            Row.GLASS -> toggleBooleanSettingAndRefresh(item) { glassMessageMenu = it }
            Row.HOLD -> showListDialog(item, delays, getString(R.string.YopgramHold), Config.getMenuHold()) {
                Config.setMenuHold(it)
                parentLayout.rebuildFragments(0)
            }
            Row.SCROLL -> toggleBooleanSettingAndRefresh(item) { Config.setScrollAnimationsEnabled(it) }
            Row.MOTION_TEST -> IosAnimationPreviewSheet.show(this)
            Row.BLUR -> showListDialog(item, blurPresets, getString(R.string.YopgramBlurStrength), Config.getBlurPreset()) {
                Config.setBlurPreset(it)
                parentLayout.rebuildFragments(0)
            }
            Row.ICON -> presentFragment(AppIconsActivity())
            Row.PROFILE -> { toggle(Option.IOS_PROFILE); parentLayout.rebuildFragments(0) }
            Row.PHONE -> {
                toggleBooleanSettingAndRefresh(item) { hidePhoneNumber = it }
                notificationCenter.postNotificationName(NotificationCenter.mainUserInfoChanged)
                parentLayout.rebuildFragments(0)
            }
            Row.TAB -> showListDialog(item, profileTabs, getString(R.string.DefaultProfileTab), defaultProfileTab.ordinal) {
                defaultProfileTab = DefaultProfileTab.entries[it]
            }
            Row.ID -> showListDialog(item, ids, getString(R.string.ShowIdAndDc), showIdAndDc) {
                showIdAndDc = it
                parentLayout.rebuildFragments(0)
            }
            Row.CALLS -> toggle(Option.IOS_CALLS)
            Row.SPAM -> toggle(Option.ANTI_SPAM)
            Row.ROUNDS -> toggle(Option.LONG_ROUNDS)
            Row.LIVE -> toggle(Option.LIVE_TRANSCRIPTION)
            Row.WEATHER -> { toggle(Option.SNOWFALL); YopgramSnow.refresh() }
            Row.SEASON -> showListDialog(item, seasons, getString(R.string.YopgramEffect), Config.getSeason()) {
                Config.setSeason(it)
                YopgramSnow.clear()
            }
            Row.TILT -> { toggle(Option.SEASON_TILT); YopgramSnow.refresh() }
            Row.DEPTH -> toggle(Option.SNOW_DEPTH)
            Row.DENSITY -> showListDialog(item, levels, getString(R.string.YopgramSnowDensity), Config.getSnowDensity()) { Config.setSnowDensity(it) }
            Row.SPEED -> showListDialog(item, levels, getString(R.string.YopgramSnowSpeed), Config.getSnowSpeed()) { Config.setSnowSpeed(it) }
            Row.ACCUMULATE -> toggle(Option.SNOW_ACCUMULATION)
            Row.CLEAR -> YopgramSnow.clear()
            Row.CHANNEL -> showListDialog(item, channels, getString(R.string.YopgramUpdateChannel), Config.getUpdateChannel().ordinal) {
                if (!checking && Transfer.clearFinished()) {
                    Config.setUpdateChannel(Config.UpdateChannel.values()[it])
                    Updater.clearAvailableUpdate()
                }
            }
            Row.CHECK -> checkUpdates()
            Row.DOWNLOAD -> showUpdate()
            Row.EXTERA -> presentFragment(MainPreferencesActivity())
            Row.VERSION -> Unit
        }
    }

    private fun showUpdate() {
        val update = Updater.getAvailableUpdate() ?: Transfer.getUpdate()
        if (update != null) YopgramUpdateSheet.show(this, update) else checkUpdates()
    }

    private fun checkUpdates() {
        if (checking || Transfer.isDownloading()) return
        checking = true
        listView.adapter?.update(false)
        checkThread = Thread({
            val result = runCatching { Updater.check() }
            AndroidUtilities.runOnUIThread {
                if (destroyed) return@runOnUIThread
                checking = false
                if (fragmentView == null) return@runOnUIThread
                listView.adapter?.update(false)
                val update = result.getOrNull()
                if (update != null) YopgramUpdateSheet.show(this, update) else {
                    val error = result.exceptionOrNull()
                    val id = if (error == null) R.string.YourVersionIsLatest else (error as? Updater.UpdateException)?.messageId ?: R.string.YopgramUpdateFailed
                    Toast.makeText(context, getString(id), Toast.LENGTH_LONG).show()
                }
            }
        }, "yopgram-update-check").also { it.start() }
    }

    private val progress = object : Runnable {
        override fun run() {
            if (destroyed || fragmentView == null) return
            listView.adapter?.update(false)
            if (Transfer.isDownloading()) AndroidUtilities.runOnUIThread(this, 500)
        }
    }

    override fun onResume() {
        super.onResume()
        AndroidUtilities.cancelRunOnUIThread(progress)
        progress.run()
        if (openUpdates) {
            openUpdates = false
            AndroidUtilities.runOnUIThread { if (!destroyed && fragmentView != null) showUpdate() }
        }
    }

    override fun onPause() {
        AndroidUtilities.cancelRunOnUIThread(progress)
        super.onPause()
    }

    override fun onFragmentDestroy() {
        destroyed = true
        AndroidUtilities.cancelRunOnUIThread(progress)
        checkThread?.interrupt()
        super.onFragmentDestroy()
    }
}
