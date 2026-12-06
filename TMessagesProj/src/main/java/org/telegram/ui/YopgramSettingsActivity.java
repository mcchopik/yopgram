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
import org.telegram.messenger.YopgramConfig;
import org.telegram.messenger.YopgramUpdater;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ActionBar.ThemeBind;
import org.telegram.ui.Components.AlertsCreator;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalFragment;

import java.io.File;
import java.util.ArrayList;

public class YopgramSettingsActivity extends UniversalFragment {
    private static final int SCROLL_ANIMATIONS = 1;
    private static final int FULL_EFFECTS = 2;
    private static final int DEVICE_NAME = 3;
    private static final int CHECK_UPDATES = 4;
    private static final int INSTALL_UPDATE = 5;
    private static final int INSTALL_PERMISSION = 701;
    private static final int APPEARANCE = 100, PRIVACY = 101, CHATS = 102, DEVICE = 103, UPDATES = 104;
    private static final int ORIGINAL_NAMES = 6, HIDE_PHONE = 7, SMOOTH_MENUS = 8,
            AVATAR_DROP = 9, SHOW_SECONDS = 10, EXACT_COUNTS = 11;
    private final int section;
    private YopgramUpdater.Update availableUpdate;
    private Thread updateThread;
    private File downloadedUpdate;
    private boolean checkingUpdate;
    private boolean downloadingUpdate;
    private int downloadProgress;
    private volatile boolean destroyed;
    private final boolean checkUpdatesOnOpen;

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
                : section == UPDATES ? R.string.YopgramUpdates : R.string.YopgramSettings);
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        if (section == 0) {
            items.add(UItem.asButton(APPEARANCE, getString(R.string.YopgramAppearance)));
            items.add(UItem.asButton(PRIVACY, getString(R.string.PrivacySettings)));
            items.add(UItem.asButton(CHATS, getString(R.string.ChatSettings)));
            items.add(UItem.asButton(DEVICE, getString(R.string.YopgramDeviceName)));
            items.add(UItem.asButton(UPDATES, getString(R.string.YopgramUpdates)));
            items.add(UItem.asShadow(getString(R.string.YopgramSettingsInfo)));
            return;
        }
        if (section == PRIVACY) {
            addOption(items, HIDE_PHONE, R.string.YopgramHidePhone, R.string.YopgramHidePhoneInfo, YopgramConfig.Option.HIDE_PHONE);
            return;
        }
        if (section == CHATS) {
            addOption(items, SHOW_SECONDS, R.string.YopgramShowSeconds, R.string.YopgramShowSecondsInfo, YopgramConfig.Option.SHOW_SECONDS);
            addOption(items, EXACT_COUNTS, R.string.YopgramExactCounts, R.string.YopgramExactCountsInfo, YopgramConfig.Option.EXACT_COUNTS);
            return;
        }
        if (section == APPEARANCE) {
        items.add(UItem.asHeader(getString(R.string.YopgramAppearance)));
        items.add(UItem.asCheck(SCROLL_ANIMATIONS, getString(R.string.YopgramScrollAnimations))
                .setChecked(YopgramConfig.areScrollAnimationsEnabled()));
        items.add(UItem.asShadow(getString(R.string.YopgramScrollAnimationsInfo)));
        items.add(UItem.asCheck(FULL_EFFECTS, getString(R.string.YopgramFullEffects))
                .setChecked(YopgramConfig.isFullEffectsEnabled()));
        items.add(UItem.asShadow(getString(R.string.YopgramFullEffectsInfo)));
            addOption(items, SMOOTH_MENUS, R.string.YopgramSmoothMenus, R.string.YopgramSmoothMenusInfo, YopgramConfig.Option.SMOOTH_MENUS);
            addOption(items, AVATAR_DROP, R.string.YopgramAvatarDrop, R.string.YopgramAvatarDropInfo, YopgramConfig.Option.AVATAR_DROP);
            addOption(items, ORIGINAL_NAMES, R.string.YopgramOriginalNames, R.string.YopgramOriginalNamesInfo, YopgramConfig.Option.ORIGINAL_NAMES);
            return;
        }
        if (section == DEVICE) {
        String name = YopgramConfig.getDeviceName();
        items.add(UItem.asButton(DEVICE_NAME, getString(R.string.YopgramDeviceName),
                name.isEmpty() ? YopgramConfig.getSystemDeviceName() : name));
        items.add(UItem.asShadow(getString(R.string.YopgramDeviceNameInfo)));
            return;
        }
        items.add(UItem.asHeader(getString(R.string.YopgramUpdates)));
        items.add(UItem.asButton(0, getString(R.string.YopgramInstalledVersion), YopgramUpdater.installedVersion()));
        items.add(UItem.asButton(CHECK_UPDATES, getString(checkingUpdate
                ? R.string.YopgramCheckingUpdates : R.string.YopgramCheckUpdates)));
        if (availableUpdate != null) {
            String value = downloadingUpdate ? downloadProgress + "%" : availableUpdate.versionName;
            items.add(UItem.asButton(INSTALL_UPDATE, getString(downloadingUpdate
                    ? R.string.YopgramDownloadingUpdate : R.string.YopgramInstallUpdate), value));
        }
        items.add(UItem.asShadow(getString(R.string.YopgramUpdatesInfo)));
    }

    private void addOption(ArrayList<UItem> items, int id, int title, int description, YopgramConfig.Option option) {
        items.add(UItem.asCheck(id, getString(title)).setChecked(YopgramConfig.isEnabled(option)));
        items.add(UItem.asShadow(getString(description)));
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        switch (item.id) {
            case APPEARANCE: case PRIVACY: case CHATS: case DEVICE: case UPDATES:
                presentFragment(new YopgramSettingsActivity(item.id));
                break;
            case ORIGINAL_NAMES: case HIDE_PHONE: case SMOOTH_MENUS: case AVATAR_DROP: case SHOW_SECONDS: case EXACT_COUNTS:
                YopgramConfig.Option option = item.id == ORIGINAL_NAMES ? YopgramConfig.Option.ORIGINAL_NAMES
                        : item.id == HIDE_PHONE ? YopgramConfig.Option.HIDE_PHONE
                        : item.id == SMOOTH_MENUS ? YopgramConfig.Option.SMOOTH_MENUS
                        : item.id == AVATAR_DROP ? YopgramConfig.Option.AVATAR_DROP
                        : item.id == SHOW_SECONDS ? YopgramConfig.Option.SHOW_SECONDS : YopgramConfig.Option.EXACT_COUNTS;
                YopgramConfig.toggle(option);
                updateRows();
                if (item.id == ORIGINAL_NAMES || item.id == AVATAR_DROP || item.id == SHOW_SECONDS || item.id == EXACT_COUNTS) showRestartHint();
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
