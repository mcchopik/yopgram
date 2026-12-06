package org.telegram.messenger;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;

/** App-wide yopgram preferences, shared by all signed-in accounts. */
public final class YopgramConfig {
    public enum Option {
        ORIGINAL_NAMES("original_names", false),
        HIDE_PHONE("hide_phone", true),
        SMOOTH_MENUS("smooth_menus", true),
        AVATAR_DROP("avatar_drop", true),
        SHOW_SECONDS("show_seconds", false),
        EXACT_COUNTS("exact_counts", false);

        private final String key;
        private volatile boolean value;
        Option(String key, boolean defaultValue) {
            this.key = key;
            value = defaultValue;
        }
    }
    private static boolean loaded;
    private static boolean scrollAnimations = true;
    private static boolean fullEffects = true;
    private static String deviceName = "";

    private YopgramConfig() {}

    private static SharedPreferences preferences() {
        return ApplicationLoader.applicationContext.getSharedPreferences("yopgram", Context.MODE_PRIVATE);
    }

    private static void load() {
        if (loaded || ApplicationLoader.applicationContext == null) {
            return;
        }
        SharedPreferences preferences = preferences();
        scrollAnimations = preferences.getBoolean("scroll_animations", true);
        fullEffects = preferences.getBoolean("full_effects", true);
        deviceName = preferences.getString("device_name", "");
        for (Option option : Option.values()) {
            option.value = preferences.getBoolean(option.key, option.value);
        }
        loaded = true;
    }

    public static boolean isEnabled(Option option) {
        load();
        return option.value;
    }

    public static void toggle(Option option) {
        load();
        option.value = !option.value;
        preferences().edit().putBoolean(option.key, option.value).apply();
    }

    public static boolean areScrollAnimationsEnabled() {
        load();
        return scrollAnimations;
    }

    public static void setScrollAnimationsEnabled(boolean enabled) {
        load();
        scrollAnimations = enabled;
        preferences().edit().putBoolean("scroll_animations", enabled).apply();
    }

    public static boolean isFullEffectsEnabled() {
        load();
        return fullEffects;
    }

    public static void setFullEffectsEnabled(boolean enabled) {
        load();
        fullEffects = enabled;
        preferences().edit().putBoolean("full_effects", enabled).apply();
    }

    public static String getDeviceName() {
        load();
        return deviceName;
    }

    public static String getSystemDeviceName() {
        return (Build.MANUFACTURER + " " + Build.MODEL).trim();
    }

    public static void setDeviceName(String name) {
        load();
        deviceName = name.replaceAll("[\\p{Cntrl}]", "").trim();
        if (deviceName.length() > 64) {
            deviceName = deviceName.substring(0, 64);
        }
        preferences().edit().putString("device_name", deviceName).apply();
    }
}
