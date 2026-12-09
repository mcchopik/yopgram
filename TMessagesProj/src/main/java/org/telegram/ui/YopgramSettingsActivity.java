package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.text.InputFilter;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.Toast;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LiteMode;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.YopgramConfig;
import org.telegram.messenger.YopgramUpdater;
import org.telegram.messenger.YopgramPhone;
import org.telegram.messenger.YopgramLinks;
import org.telegram.messenger.UserObject;
import org.telegram.messenger.browser.Browser;
import org.telegram.messenger.plugins.YopgramPluginController;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ActionBar.ThemeBind;
import org.telegram.ui.Components.AlertsCreator;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.BlurPreferences;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalFragment;
import org.telegram.ui.Cells.TextDetailCell;
import org.telegram.ui.Cells.AppIconsSelectorCell;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;

import java.io.File;
import java.util.ArrayList;

public class YopgramSettingsActivity extends UniversalFragment {
    private static final int SCROLL_ANIMATIONS = 1;
    private static final int FULL_EFFECTS = 2;
    private static final int DEVICE_NAME = 3;
    private static final int CHECK_UPDATES = 4;
    private static final int INSTALL_UPDATE = 5;
    private static final int SETTINGS_ORDER = 12;
    private static final int PLUGINS = 13, UPDATE_CHANNEL = 16, TELEGRAM_ID = 17;
    private static final int CHANNEL = 18, SUPPORT = 19, MODULES_CHANNEL = 20, EXTERA_SOURCE = 21;
    private static final int INSTALL_PERMISSION = 701;
    private static final int APPEARANCE = 100, PRIVACY = 101, CHATS = 102, DEVICE = 103, UPDATES = 104, GLASS = 105, ACCOUNTS = 106;
    private static final int HIDE_PHONE = 7, SMOOTH_MENUS = 8,
            AVATAR_DROP = 9, SHOW_SECONDS = 10, EXACT_COUNTS = 11,
            LOGIN_BLUR = 22, SNOWFALL = 23, SNOW_DEPTH = 24;
    private static final int SNOW_CHAT_LIST = 25, SNOW_ACCUMULATION = 26, MATERIAL3_SWITCHES = 27;
    private static final int GLASS_PRESETS = 28, GLASS_BACKGROUND = 29, GLASS_LIQUID = 30;
    private static final int SNOW_DENSITY = 31, SNOW_SPEED = 32;
    private final int section;
    private YopgramUpdater.Update availableUpdate;
    private Thread updateThread;
    private File downloadedUpdate;
    private boolean checkingUpdate;
    private boolean downloadingUpdate;
    private int downloadProgress;
    private volatile boolean destroyed;
    private final boolean checkUpdatesOnOpen;
    private boolean checkingPlugins;
    private boolean pluginsAvailable;
    private Thread pluginsThread;
    private int pluginsGeneration;
    private AppIconsSelectorCell appIconsSelector;

    public YopgramSettingsActivity() {
        this(false);
    }

    public YopgramSettingsActivity(boolean checkUpdatesOnOpen) {
        this.section = checkUpdatesOnOpen ? UPDATES : 0;
        this.checkUpdatesOnOpen = checkUpdatesOnOpen;
    }

    private YopgramSettingsActivity(int section) {
        this.section = section;
        this.checkUpdatesOnOpen = false;
    }

    @Override
    protected boolean useSimpleActionBar() {
        return true;
    }

    @Override
    public View createView(Context context) {
        appIconsSelector = null;
        setHasOwnBackground(true);
        fragmentView = super.createView(context);
        listView.setSections();
        listView.setSectionsDrawBackground(true);
        if (checkUpdatesOnOpen) {
            AndroidUtilities.runOnUIThread(this::checkUpdates);
        }
        return fragmentView;
    }

    @Override
    protected RecyclerListView getListViewForSimpleGlass() {
        return listView;
    }

    @Override
    protected CharSequence getTitle() {
        return getString(section == APPEARANCE ? R.string.YopgramAppearance
                : section == PRIVACY ? R.string.PrivacySettings
                : section == CHATS ? R.string.ChatSettings
                : section == DEVICE ? R.string.YopgramDeviceName
                : section == UPDATES ? R.string.YopgramUpdates
                : section == GLASS ? R.string.YopgramGlassSettings
                : section == ACCOUNTS ? R.string.YopgramAccountsDc : R.string.YopgramSettings);
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        if (section == 0) {
            adapter.whiteSectionStart();
            items.add(UItem.asButton(APPEARANCE, getString(R.string.YopgramAppearance)));
            items.add(UItem.asButton(PRIVACY, getString(R.string.PrivacySettings)));
            items.add(UItem.asButton(CHATS, getString(R.string.ChatSettings)));
            items.add(UItem.asButton(DEVICE, getString(R.string.YopgramDeviceName)));
            items.add(UItem.asButton(UPDATES, getString(R.string.YopgramUpdates)));
            items.add(UItem.asButton(GLASS, getString(R.string.YopgramGlassSettings)));
            items.add(UItem.asButton(ACCOUNTS, getString(R.string.YopgramAccountsDc)));
            adapter.whiteSectionEnd();
            items.add(UItem.asShadow(getString(R.string.YopgramSettingsInfo)));
            adapter.whiteSectionStart();
            items.add(UItem.asButton(PLUGINS, getString(R.string.YopgramPlugins), getString(checkingPlugins
                    ? R.string.Loading : pluginsAvailable ? R.string.YopgramPluginsManage : R.string.YopgramPluginsUnavailable))
                    .setEnabled(pluginsAvailable && !checkingPlugins));
            adapter.whiteSectionEnd();
            items.add(UItem.asShadow(getString(R.string.YopgramPluginsInfo)));
            adapter.whiteSectionStart();
            items.add(UItem.asButton(CHANNEL, getString(R.string.YopgramChannel), "@yopgram"));
            items.add(UItem.asButton(SUPPORT, getString(R.string.YopgramSupport), "@yopgram"));
            items.add(UItem.asButton(MODULES_CHANNEL, getString(R.string.YopgramModulesChannel), "@Yopgrammodules"));
            items.add(UItem.asButton(EXTERA_SOURCE, getString(R.string.YopgramSourceCode), "exteraGram"));
            adapter.whiteSectionEnd();
            items.add(UItem.asShadow(getString(R.string.YopgramExteraAttribution)));
            adapter.whiteSectionStart();
            items.add(UItem.asButton(SETTINGS_ORDER, R.drawable.msg_reorder, getString(R.string.YopgramSettingsOrder)));
            adapter.whiteSectionEnd();
            items.add(UItem.asShadow(getString(R.string.YopgramSettingsOrderInfo)));
            adapter.whiteSectionStart();
            addOption(items, HIDE_PHONE, R.string.YopgramHidePhone, R.string.YopgramHidePhoneInfo, YopgramConfig.Option.HIDE_PHONE);
            if (isSelectedAccount()) {
                long userId = UserConfig.getInstance(currentAccount).getClientUserId();
                TextDetailCell idCell = new TextDetailCell(getContext(), getResourceProvider());
                idCell.setTextAndValue(YopgramPhone.protectTelegramId(userId),
                        getString(R.string.YopgramTelegramId), false);
                idCell.setImage(getContext().getDrawable(R.drawable.msg_copy),
                        getString(R.string.YopgramTelegramId));
                idCell.setImageClickListener(view -> copyTelegramId());
                items.add(UItem.asCustom(TELEGRAM_ID, idCell));
                items.add(UItem.asShadow(getString(R.string.YopgramTelegramIdInfo)));
            }
            adapter.whiteSectionEnd();
            return;
        }
        if (section == PRIVACY) {
            adapter.whiteSectionStart();
            addOption(items, HIDE_PHONE, R.string.YopgramHidePhone, R.string.YopgramHidePhoneInfo, YopgramConfig.Option.HIDE_PHONE);
            adapter.whiteSectionEnd();
            return;
        }
        if (section == CHATS) {
            adapter.whiteSectionStart();
            addOption(items, SHOW_SECONDS, R.string.YopgramShowSeconds, R.string.YopgramShowSecondsInfo, YopgramConfig.Option.SHOW_SECONDS);
            addOption(items, EXACT_COUNTS, R.string.YopgramExactCounts, R.string.YopgramExactCountsInfo, YopgramConfig.Option.EXACT_COUNTS);
            adapter.whiteSectionEnd();
            return;
        }
        if (section == APPEARANCE) {
            adapter.whiteSectionStart();
            items.add(UItem.asHeader(getString(R.string.YopgramAppearance)));
            items.add(UItem.asButton(SETTINGS_ORDER, R.drawable.msg_reorder, getString(R.string.YopgramSettingsOrder)));
            items.add(UItem.asShadow(getString(R.string.YopgramSettingsOrderInfo)));
            items.add(UItem.asCheck(SCROLL_ANIMATIONS, getString(R.string.YopgramScrollAnimations))
                    .setChecked(YopgramConfig.areScrollAnimationsEnabled()));
            items.add(UItem.asShadow(getString(R.string.YopgramScrollAnimationsInfo)));
            items.add(UItem.asCheck(FULL_EFFECTS, getString(R.string.YopgramFullEffects))
                    .setChecked(YopgramConfig.isFullEffectsEnabled()));
            items.add(UItem.asShadow(getString(R.string.YopgramFullEffectsInfo)));
            adapter.whiteSectionEnd();

            adapter.whiteSectionStart();
            addOption(items, SMOOTH_MENUS, R.string.YopgramSmoothMenus, R.string.YopgramSmoothMenusInfo, YopgramConfig.Option.SMOOTH_MENUS);
            addOption(items, AVATAR_DROP, R.string.YopgramAvatarDrop, R.string.YopgramAvatarDropInfo, YopgramConfig.Option.AVATAR_DROP);
            addOption(items, LOGIN_BLUR, R.string.YopgramLoginBlur, R.string.YopgramLoginBlurInfo, YopgramConfig.Option.LOGIN_BLUR);
            adapter.whiteSectionEnd();

            adapter.whiteSectionStart();
            addOption(items, SNOWFALL, R.string.YopgramSnowfall, R.string.YopgramSnowfallInfo, YopgramConfig.Option.SNOWFALL);
            addOption(items, SNOW_DEPTH, R.string.YopgramSnowDepth, R.string.YopgramSnowDepthInfo, YopgramConfig.Option.SNOW_DEPTH);
            addOption(items, SNOW_CHAT_LIST, R.string.YopgramSnowChatList, R.string.YopgramSnowChatListInfo, YopgramConfig.Option.SNOW_CHAT_LIST);
            addOption(items, SNOW_ACCUMULATION, R.string.YopgramSnowAccumulation, R.string.YopgramSnowAccumulationInfo, YopgramConfig.Option.SNOW_ACCUMULATION);
            items.add(UItem.asButton(SNOW_DENSITY, getString(R.string.YopgramSnowDensity), snowLevelName(YopgramConfig.getSnowDensity())));
            items.add(UItem.asShadow(getString(R.string.YopgramSnowDensityInfo)));
            items.add(UItem.asButton(SNOW_SPEED, getString(R.string.YopgramSnowSpeed), snowLevelName(YopgramConfig.getSnowSpeed())));
            items.add(UItem.asShadow(getString(R.string.YopgramSnowSpeedInfo)));
            addOption(items, MATERIAL3_SWITCHES, R.string.YopgramMaterial3Switches, R.string.YopgramMaterial3SwitchesInfo, YopgramConfig.Option.MATERIAL3_SWITCHES);
            adapter.whiteSectionEnd();

            adapter.whiteSectionStart();
            items.add(UItem.asHeader(getString(R.string.AppIcon)));
            if (appIconsSelector == null) {
                appIconsSelector = new AppIconsSelectorCell(getContext(), this, currentAccount);
            }
            items.add(UItem.asCustom(appIconsSelector, 104));
            items.add(UItem.asShadow(getString(R.string.YopgramAppIconInfo)));
            adapter.whiteSectionEnd();
            return;
        }
        if (section == DEVICE) {
            String name = YopgramConfig.getDeviceName();
            adapter.whiteSectionStart();
            items.add(UItem.asButton(DEVICE_NAME, getString(R.string.YopgramDeviceName),
                    name.isEmpty() ? YopgramConfig.getSystemDeviceName() : name));
            items.add(UItem.asShadow(getString(R.string.YopgramDeviceNameInfo)));
            adapter.whiteSectionEnd();
            return;
        }
        if (section == GLASS) {
            adapter.whiteSectionStart();
            items.add(UItem.asHeader(getString(R.string.YopgramGlassSettings)));
            items.add(UItem.asButton(GLASS_PRESETS, getString(R.string.LiteOptionsBlur2),
                    org.telegram.ui.BlurSettingsBottomSheet.presetName(BlurPreferences.getPreset())));
            items.add(UItem.asShadow(getString(R.string.YopgramGlassSettingsInfo)));
            items.add(UItem.asCheck(GLASS_BACKGROUND, getString(R.string.BackgroundBlurred))
                    .setChecked(BlurPreferences.isBackgroundBlurEnabled())
                    .setEnabled(android.os.Build.VERSION.SDK_INT >= 31));
            items.add(UItem.asShadow(getString(R.string.YopgramGlassSettingsInfo)));
            items.add(UItem.asCheck(GLASS_LIQUID, getString(R.string.LiteOptionsLiquidGlass))
                    .setChecked(LiteMode.isEnabledSetting(LiteMode.FLAG_LIQUID_GLASS)));
            items.add(UItem.asShadow(getString(R.string.YopgramGlassSettingsInfo)));
            adapter.whiteSectionEnd();
            return;
        }
        if (section == ACCOUNTS) {
            adapter.whiteSectionStart();
            items.add(UItem.asHeader(getString(R.string.YopgramAccountsDc)));
            items.add(UItem.asShadow(getString(R.string.YopgramAccountsDcInfo)));
            for (int account = 0; account < UserConfig.MAX_ACCOUNT_COUNT; account++) {
                UserConfig config = UserConfig.getInstance(account);
                if (!config.isConfigLoaded() || !config.isClientActivated()) continue;
                TLRPC.User user = config.getCurrentUser();
                String name = user == null ? "Account " + (account + 1) : UserObject.getUserName(user);
                String details = "DC " + ConnectionsManager.getInstance(account).getCurrentDatacenterId()
                        + " · ID " + config.getClientUserId();
                items.add(UItem.asButton(1000 + account, name, details));
            }
            adapter.whiteSectionEnd();
            return;
        }
        adapter.whiteSectionStart();
        items.add(UItem.asHeader(getString(R.string.YopgramUpdates)));
        items.add(UItem.asButton(UPDATE_CHANNEL, getString(R.string.YopgramUpdateChannel),
                channelName(YopgramConfig.getUpdateChannel())).setEnabled(!checkingUpdate && !downloadingUpdate));
        items.add(UItem.asShadow(getString(R.string.YopgramUpdateChannelInfo)));
        items.add(UItem.asButton(0, getString(R.string.YopgramInstalledVersion), YopgramUpdater.installedVersion()));
        items.add(UItem.asButton(CHECK_UPDATES, getString(checkingUpdate
                ? R.string.YopgramCheckingUpdates : R.string.YopgramCheckUpdates)));
        if (availableUpdate != null) {
            String value = downloadingUpdate ? downloadProgress + "%" : availableUpdate.versionName;
            items.add(UItem.asButton(INSTALL_UPDATE, getString(downloadingUpdate
                    ? R.string.YopgramDownloadingUpdate : R.string.YopgramInstallUpdate), value));
        }
        items.add(UItem.asShadow(getString(R.string.YopgramUpdatesInfo)));
        adapter.whiteSectionEnd();
    }

    private void addOption(ArrayList<UItem> items, int id, int title, int description, YopgramConfig.Option option) {
        UItem item = UItem.asCheck(id, getString(title)).setChecked(YopgramConfig.isEnabled(option));
        item.subtext = getString(description);
        items.add(item);
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item.id >= 1000 && item.id < 1000 + UserConfig.MAX_ACCOUNT_COUNT) {
            if (getParentActivity() instanceof LaunchActivity) {
                ((LaunchActivity) getParentActivity()).switchToAccount(item.id - 1000, true);
            }
            return;
        }
        switch (item.id) {
            case CHANNEL: Browser.openUrl(getContext(), YopgramLinks.CHANNEL); break;
            case SUPPORT: Browser.openUrl(getContext(), YopgramLinks.SUPPORT); break;
            case MODULES_CHANNEL: Browser.openUrl(getContext(), YopgramLinks.MODULES); break;
            case EXTERA_SOURCE: Browser.openUrl(getContext(), YopgramLinks.EXTERA_SOURCE); break;
            case PLUGINS:
                openPlugins();
                break;
            case UPDATE_CHANNEL:
                chooseUpdateChannel();
                break;
            case SETTINGS_ORDER:
                presentFragment(new SettingsCategoryOrderActivity());
                break;
            case APPEARANCE: case PRIVACY: case CHATS: case DEVICE: case UPDATES: case GLASS: case ACCOUNTS:
                presentFragment(new YopgramSettingsActivity(item.id));
                break;
            case HIDE_PHONE:
                YopgramConfig.toggle(YopgramConfig.Option.HIDE_PHONE);
                updateRows();
                break;
            case SMOOTH_MENUS: case AVATAR_DROP: case SHOW_SECONDS: case EXACT_COUNTS:
                YopgramConfig.Option option = item.id == SMOOTH_MENUS ? YopgramConfig.Option.SMOOTH_MENUS
                        : item.id == AVATAR_DROP ? YopgramConfig.Option.AVATAR_DROP
                        : item.id == SHOW_SECONDS ? YopgramConfig.Option.SHOW_SECONDS : YopgramConfig.Option.EXACT_COUNTS;
                YopgramConfig.toggle(option);
                updateRows();
                if (item.id == AVATAR_DROP || item.id == SHOW_SECONDS || item.id == EXACT_COUNTS) showRestartHint();
                break;
            case LOGIN_BLUR:
                YopgramConfig.toggle(YopgramConfig.Option.LOGIN_BLUR);
                updateRows();
                showRestartHint();
                break;
            case SNOWFALL:
                YopgramConfig.toggle(YopgramConfig.Option.SNOWFALL);
                updateRows();
                break;
            case SNOW_DEPTH:
                YopgramConfig.toggle(YopgramConfig.Option.SNOW_DEPTH);
                updateRows();
                break;
            case SNOW_CHAT_LIST:
                YopgramConfig.toggle(YopgramConfig.Option.SNOW_CHAT_LIST);
                updateRows();
                break;
            case SNOW_ACCUMULATION:
                YopgramConfig.toggle(YopgramConfig.Option.SNOW_ACCUMULATION);
                updateRows();
                break;
            case MATERIAL3_SWITCHES:
                YopgramConfig.toggle(YopgramConfig.Option.MATERIAL3_SWITCHES);
                updateRows();
                break;
            case SNOW_DENSITY:
                YopgramConfig.setSnowDensity((YopgramConfig.getSnowDensity() + 1) % 3);
                updateRows();
                break;
            case SNOW_SPEED:
                YopgramConfig.setSnowSpeed((YopgramConfig.getSnowSpeed() + 1) % 3);
                updateRows();
                break;
            case GLASS_PRESETS:
                org.telegram.ui.BlurSettingsBottomSheet.showPresets(this, this::updateRows);
                break;
            case GLASS_BACKGROUND:
                if (android.os.Build.VERSION.SDK_INT >= 31) {
                    BlurPreferences.setBackgroundBlurEnabled(!BlurPreferences.isBackgroundBlurEnabled());
                    updateRows();
                }
                break;
            case GLASS_LIQUID:
                LiteMode.toggleFlag(LiteMode.FLAG_LIQUID_GLASS,
                        !LiteMode.isEnabledSetting(LiteMode.FLAG_LIQUID_GLASS));
                org.telegram.utils.glass.GlassEngine.getCurrentGlassSettings();
                updateRows();
                break;
            case SCROLL_ANIMATIONS:
                YopgramConfig.setScrollAnimationsEnabled(!YopgramConfig.areScrollAnimationsEnabled());
                listView.adapter.update(true);
                break;
            case FULL_EFFECTS:
                boolean enabled = !YopgramConfig.isFullEffectsEnabled();
                YopgramConfig.setFullEffectsEnabled(enabled);
                if (enabled) {
                    LiteMode.enableFullVisualEffects();
                }
                listView.adapter.update(true);
                showRestartHint();
                break;
            case DEVICE_NAME:
                editDeviceName();
                break;
            case CHECK_UPDATES:
                checkUpdates();
                break;
            case INSTALL_UPDATE:
                downloadUpdate();
                break;
        }
    }

    private void updateRows() {
        if (!destroyed && listView != null) {
            listView.adapter.update(true);
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        updateRows();
        if (section == 0) checkPluginAvailability();
    }

    private boolean isSelectedAccount() {
        return currentAccount == UserConfig.selectedAccount && UserConfig.getInstance(currentAccount).isConfigLoaded()
                && UserConfig.getInstance(currentAccount).isClientActivated();
    }

    private void copyTelegramId() {
        if (isSelectedAccount()) {
            AndroidUtilities.addToClipboard(Long.toString(UserConfig.getInstance(currentAccount).getClientUserId()));
            Toast.makeText(getContext(), getString(R.string.YopgramTelegramIdCopied), Toast.LENGTH_SHORT).show();
        }
    }

    private void checkPluginAvailability() {
        if (destroyed || checkingPlugins || getContext() == null) return;
        checkingPlugins = true;
        pluginsAvailable = false;
        int generation = ++pluginsGeneration;
        long owner = isSelectedAccount() ? UserConfig.getInstance(currentAccount).getClientUserId() : 0;
        Context context = getContext().getApplicationContext();
        updateRows();
        pluginsThread = new Thread(() -> {
            boolean available;
            try {
                available = owner > 0 && YopgramPluginController.commands() != null
                        && YopgramPluginController.createActivityIntent(context).resolveActivity(context.getPackageManager()) != null;
            } catch (RuntimeException | LinkageError error) {
                available = false;
            }
            boolean result = available;
            AndroidUtilities.runOnUIThread(() -> {
                if (destroyed || generation != pluginsGeneration) return;
                checkingPlugins = false;
                pluginsAvailable = result && isSelectedAccount()
                        && UserConfig.getInstance(currentAccount).getClientUserId() == owner;
                updateRows();
            });
        }, "yopgram-plugin-navigation");
        pluginsThread.start();
    }

    private void openPlugins() {
        if (destroyed || !isSelectedAccount() || getParentActivity() == null) return;
        try {
            if (!pluginsAvailable || YopgramPluginController.commands() == null) {
                throw new IllegalStateException("Plugin host unavailable");
            }
            presentFragment(new YopgramPluginsFragment());
        } catch (RuntimeException | LinkageError error) {
            pluginsAvailable = false;
            updateRows();
            Toast.makeText(getContext(), getString(R.string.YopgramPluginsUnavailable), Toast.LENGTH_LONG).show();
        }
    }

    private String channelName(YopgramConfig.UpdateChannel channel) {
        return getString(channel == YopgramConfig.UpdateChannel.BETA
                ? R.string.YopgramUpdateBeta : R.string.YopgramUpdateRelease);
    }

    private String snowLevelName(int level) {
        return getString(level == 0 ? R.string.YopgramSnowLow
                : level == 1 ? R.string.YopgramSnowNormal : R.string.YopgramSnowHigh);
    }

    private void chooseUpdateChannel() {
        if (checkingUpdate || downloadingUpdate || getParentActivity() == null) return;
        YopgramConfig.UpdateChannel[] channels = YopgramConfig.UpdateChannel.values();
        CharSequence[] names = new CharSequence[channels.length];
        for (int index = 0; index < channels.length; index++) names[index] = channelName(channels[index]);
        showDialog(new AlertDialog.Builder(getParentActivity(), getResourceProvider())
                .setTitle(getString(R.string.YopgramUpdateChannel)).setItems(names, (dialog, which) -> {
                    if (destroyed || checkingUpdate || downloadingUpdate || channels[which] == YopgramConfig.getUpdateChannel()) return;
                    YopgramConfig.setUpdateChannel(channels[which]);
                    YopgramUpdater.clearAvailableUpdate();
                    availableUpdate = null;
                    if (downloadedUpdate != null) downloadedUpdate.delete();
                    downloadedUpdate = null;
                    updateRows();
                }).create());
    }

    private void checkUpdates() {
        if (destroyed || checkingUpdate || downloadingUpdate) {
            return;
        }
        checkingUpdate = true;
        updateRows();
        updateThread = new Thread(() -> {
            try {
                YopgramUpdater.Update update = YopgramUpdater.check();
                AndroidUtilities.runOnUIThread(() -> {
                    if (destroyed) return;
                    checkingUpdate = false;
                    availableUpdate = update;
                    if (downloadedUpdate != null) {
                        downloadedUpdate.delete();
                        downloadedUpdate = null;
                    }
                    updateRows();
                    if (update == null) {
                        Toast.makeText(getContext(), getString(R.string.YourVersionIsLatest), Toast.LENGTH_LONG).show();
                    }
                });
            } catch (Exception error) {
                showUpdateError(error);
            }
        }, "yopgram-update-check");
        updateThread.start();
    }

    private void downloadUpdate() {
        if (checkingUpdate || downloadingUpdate || availableUpdate == null) {
            return;
        }
        if (downloadedUpdate != null && downloadedUpdate.isFile()) {
            installUpdate();
            return;
        }
        downloadingUpdate = true;
        downloadProgress = 0;
        updateRows();
        YopgramUpdater.Update update = availableUpdate;
        updateThread = new Thread(() -> {
            try {
                File file = YopgramUpdater.download(update, progress -> AndroidUtilities.runOnUIThread(() -> {
                    if (destroyed) return;
                    downloadProgress = progress;
                    updateRows();
                }));
                AndroidUtilities.runOnUIThread(() -> {
                    if (destroyed) {
                        file.delete();
                        return;
                    }
                    downloadingUpdate = false;
                    downloadedUpdate = file;
                    updateRows();
                    installUpdate();
                });
            } catch (Exception error) {
                showUpdateError(error);
            }
        }, "yopgram-update-download");
        updateThread.start();
    }

    private void showUpdateError(Exception error) {
        AndroidUtilities.runOnUIThread(() -> {
            if (destroyed || getParentActivity() == null) return;
            checkingUpdate = false;
            downloadingUpdate = false;
            updateRows();
            int message = error instanceof YopgramUpdater.UpdateException
                    ? ((YopgramUpdater.UpdateException) error).messageId : R.string.YopgramUpdateFailed;
            Toast.makeText(getContext(), getString(message), Toast.LENGTH_LONG).show();
        });
    }

    private void installUpdate() {
        if (getParentActivity() == null || downloadedUpdate == null || !downloadedUpdate.isFile()) {
            return;
        }
        if (Build.VERSION.SDK_INT >= 26 && !getParentActivity().getPackageManager().canRequestPackageInstalls()) {
            showDialog(new AlertDialog.Builder(getParentActivity())
                    .setTitle(getString(R.string.YopgramInstallUpdate))
                    .setMessage(getString(R.string.YopgramUpdateInstallPermission))
                    .setPositiveButton(getString(R.string.Settings), (dialog, which) -> {
                        try {
                            startActivityForResult(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                    Uri.parse("package:" + getParentActivity().getPackageName())), INSTALL_PERMISSION);
                        } catch (Exception error) {
                            showUpdateError(error);
                        }
                    })
                    .setNegativeButton(getString(R.string.Cancel), null).create());
            return;
        }
        try {
            AndroidUtilities.openForView(downloadedUpdate, "yopgram.apk", "application/vnd.android.package-archive",
                    getParentActivity(), getResourceProvider(), false);
        } catch (Exception error) {
            showUpdateError(error);
        }
    }

    @Override
    public void onActivityResultFragment(int requestCode, int resultCode, Intent data) {
        super.onActivityResultFragment(requestCode, resultCode, data);
        if (requestCode == INSTALL_PERMISSION && getParentActivity() != null
                && (Build.VERSION.SDK_INT < 26 || getParentActivity().getPackageManager().canRequestPackageInstalls())) {
            installUpdate();
        }
    }

    @Override
    public void onFragmentDestroy() {
        destroyed = true;
        ++pluginsGeneration;
        if (pluginsThread != null) pluginsThread.interrupt();
        if (updateThread != null) {
            updateThread.interrupt();
        }
        super.onFragmentDestroy();
    }

    private void editDeviceName() {
        Context context = getParentActivity();
        if (context == null) {
            return;
        }
        AlertsCreator.ThemedCursorEditText input = new AlertsCreator.ThemedCursorEditText(context);
        input.setSingleLine(true);
        input.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(64)});
        input.setBackground(null);
        ThemeBind.textColor(input, Theme.key_dialogTextBlack);
        ThemeBind.hintTextColor(input, Theme.key_dialogTextHint);
        ThemeBind.lineColors(input, Theme.key_dialogInputField, Theme.key_dialogInputFieldActivated, Theme.key_text_RedBold);
        input.setHint(YopgramConfig.getSystemDeviceName());
        input.setText(YopgramConfig.getDeviceName());
        input.setSelection(input.length());
        input.setCursorColorKey(Theme.key_dialogTextBlack, null);
        input.setCursorSize(dp(20));
        input.setCursorWidth(1.5f);

        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);
        container.addView(input, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48,
                Gravity.TOP | Gravity.LEFT, 24, 8, 24, 8));
        AlertDialog dialog = new AlertDialog.Builder(context)
                .setTitle(getString(R.string.YopgramDeviceName))
                .setView(container)
                .setPositiveButton(getString(R.string.Save), (d, which) -> saveDeviceName(input.getText().toString()))
                .setNeutralButton(getString(R.string.Reset), (d, which) -> saveDeviceName(""))
                .setNegativeButton(getString(R.string.Cancel), null)
                .create();
        dialog.setOnShowListener(d -> AndroidUtilities.runOnUIThread(() -> {
            input.requestFocus();
            AndroidUtilities.showKeyboard(input);
        }));
        showDialog(dialog);
    }

    private void saveDeviceName(String name) {
        YopgramConfig.setDeviceName(name);
        listView.adapter.update(true);
        showRestartHint();
    }

    private void showRestartHint() {
        Toast.makeText(getContext(), getString(R.string.YopgramRestartRequired), Toast.LENGTH_LONG).show();
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        return false;
    }
}
