package org.telegram.ui;

import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.content.SharedPreferences;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.Components.IconBackgroundColors;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;

import java.util.ArrayList;
import java.util.List;

/** Local order of the main Settings categories, shared by all accounts. */
final class SettingsCategoryOrder {
    private static final String KEY = "settings_category_order";
    private static final int[] DEFAULT_ORDER = {1, 2, 3, 5, 6, 7, 8, 9, 10, 28};

    private SettingsCategoryOrder() {}

    private static SharedPreferences preferences() {
        return ApplicationLoader.applicationContext.getSharedPreferences("yopgram", Context.MODE_PRIVATE);
    }

    static ArrayList<Integer> load() {
        String saved;
        try {
            saved = preferences().getString(KEY, "");
        } catch (ClassCastException e) {
            saved = "";
        }
        return parse(saved);
    }

    static boolean isCategory(int id) {
        for (int category : DEFAULT_ORDER) {
            if (id == category) return true;
        }
        return false;
    }

    // Ignore removed/unknown IDs and duplicates; append new or missing categories in default order.
    static ArrayList<Integer> parse(String saved) {
        final ArrayList<Integer> order = new ArrayList<>();
        if (saved != null) {
            for (String part : saved.split(",")) {
                try {
                    int id = Integer.parseInt(part.trim());
                    if (isCategory(id) && !order.contains(id)) order.add(id);
                } catch (NumberFormatException ignored) {}
            }
        }
        for (int id : DEFAULT_ORDER) {
            if (!order.contains(id)) order.add(id);
        }
        return order;
    }

    static void save(ArrayList<UItem> items) {
        final ArrayList<Integer> order = new ArrayList<>();
        for (UItem item : items) {
            if (!item.instanceOf(SettingsActivity.SettingCell.Factory.class)
                    || !isCategory(item.id) || order.contains(item.id)) {
                return;
            }
            order.add(item.id);
        }
        if (order.size() == DEFAULT_ORDER.length) {
            preferences().edit().putString(KEY, encode(order)).apply();
        }
    }

    static String encode(List<Integer> order) {
        final StringBuilder saved = new StringBuilder();
        for (int id : order) {
            if (saved.length() > 0) saved.append(',');
            saved.append(id);
        }
        return saved.toString();
    }

    static void reset() {
        preferences().edit().remove(KEY).apply();
    }

    static int fillItems(ArrayList<UItem> items, UniversalAdapter adapter, boolean showHandles) {
        final int section = adapter.reorderSectionStart();
        for (int id : load()) {
            items.add(createItem(id).setReordering(showHandles));
        }
        adapter.reorderSectionEnd();
        return section;
    }

    private static UItem createItem(int id) {
        switch (id) {
            case 1:
                return SettingsActivity.SettingCell.Factory.of(id, IconBackgroundColors.BLUE.top, IconBackgroundColors.BLUE.bottom, R.drawable.settings_account, getString(R.string.SettingsAccount), getString(R.string.SettingsAccountInfo));
            case 2:
                return SettingsActivity.SettingCell.Factory.of(id, IconBackgroundColors.ORANGE.top, IconBackgroundColors.ORANGE.bottom, R.drawable.settings_chat, getString(R.string.SettingsChat), getString(R.string.SettingsChatInfo));
            case 3:
                return SettingsActivity.SettingCell.Factory.of(id, IconBackgroundColors.GREEN.top, IconBackgroundColors.GREEN.bottom, R.drawable.settings_privacy, getString(R.string.SettingsPrivacySecurity), getString(R.string.SettingsPrivacySecurityInfo));
            case 5:
                return SettingsActivity.SettingCell.Factory.of(id, IconBackgroundColors.RED.top, IconBackgroundColors.RED.bottom, R.drawable.settings_sounds, getString(R.string.SettingsNotifications), getString(R.string.SettingsNotificationsInfo));
            case 6:
                return SettingsActivity.SettingCell.Factory.of(id, IconBackgroundColors.BLUE_DEEP.top, IconBackgroundColors.BLUE_DEEP.bottom, R.drawable.settings_data, getString(R.string.SettingsData), getString(R.string.SettingsDataInfo));
            case 7:
                return SettingsActivity.SettingCell.Factory.of(id, IconBackgroundColors.BLUE_ALT.top, IconBackgroundColors.BLUE_ALT.bottom, R.drawable.settings_folders, getString(R.string.SettingsFolders), getString(R.string.SettingsFoldersInfo));
            case 8:
                return SettingsActivity.SettingCell.Factory.of(id, IconBackgroundColors.CYAN.top, IconBackgroundColors.CYAN.bottom, R.drawable.settings_devices, getString(R.string.SettingsDevices), getString(R.string.SettingsDevicesInfo));
            case 9:
                return SettingsActivity.SettingCell.Factory.of(id, IconBackgroundColors.ORANGE_DEEP.top, IconBackgroundColors.ORANGE_DEEP.bottom, R.drawable.settings_power, getString(R.string.SettingsPowerSaving), getString(R.string.SettingsPowerSavingInfo));
            case 10:
                return SettingsActivity.SettingCell.Factory.of(id, IconBackgroundColors.PURPLE.top, IconBackgroundColors.PURPLE.bottom, R.drawable.settings_language, getString(R.string.SettingsLanguage), LocaleController.getCurrentLanguageName());
            case 28:
                return SettingsActivity.SettingCell.Factory.of(id, IconBackgroundColors.CYAN.top, IconBackgroundColors.CYAN.bottom, R.drawable.settings_chat, getString(R.string.YopgramSettings), getString(R.string.YopgramSettingsInfo));
            default:
                throw new IllegalArgumentException("Unknown Settings category: " + id);
        }
    }
}
