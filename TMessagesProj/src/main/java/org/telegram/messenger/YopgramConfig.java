package org.telegram.messenger;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;

/** App-wide yopgram preferences, shared by all signed-in accounts. */
public final class YopgramConfig {
    public enum UpdateChannel {
        BETA("beta"), RELEASE("release");

        public final String id;

        UpdateChannel(String id) {
            this.id = id;
        }

        static UpdateChannel fromId(String id) {
            if ("alpha".equals(id)) return BETA;
            for (UpdateChannel channel : values()) {
                if (channel.id.equals(id)) return channel;
            }
            return RELEASE;
        }
    }

    public enum Option {
        HIDE_PHONE("hide_phone", true),
        SMOOTH_MENUS("smooth_menus", true),
        AVATAR_DROP("avatar_drop", true),
        LOGIN_BLUR("login_blur", true),
        SNOWFALL("snowfall", false),
        SNOW_DEPTH("snow_depth", true),
        SNOW_CHAT_LIST("snow_chat_list", false),
        SNOW_ACCUMULATION("snow_accumulation", false),
        MATERIAL3_SWITCHES("material3_switches", false),
        SHOW_SECONDS("show_seconds", false),
        EXACT_COUNTS("exact_counts", false),
        LIVE_TRANSCRIPTION("live_transcription", true);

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
    private static int snowDensity = 1;
    private static int snowSpeed = 1;
    private static String deviceName = "";
    private static volatile UpdateChannel updateChannel = UpdateChannel.BETA;

    private YopgramConfig() {}

    private static SharedPreferences preferences() {
        return ApplicationLoader.applicationContext.getSharedPreferences("yopgram", Context.MODE_PRIVATE);
    }

    private static synchronized void load() {
        if (loaded || ApplicationLoader.applicationContext == null) {
            return;
        }
        SharedPreferences preferences = preferences();
        scrollAnimations = preferences.getBoolean("scroll_animations", true);
        fullEffects = preferences.getBoolean("full_effects", true);
        snowDensity = Math.max(0, Math.min(2, preferences.getInt("snow_density", 1)));
        snowSpeed = Math.max(0, Math.min(2, preferences.getInt("snow_speed", 1)));
        deviceName = preferences.getString("device_name", "");
        updateChannel = UpdateChannel.fromId(preferences.getString("update_channel", "beta"));
        for (Option option : Option.values()) {
            option.value = preferences.getBoolean(option.key, option.value);
        }
        if (Option.SNOW_CHAT_LIST.value) {
            Option.SNOWFALL.value = true;
            Option.SNOW_CHAT_LIST.value = false;
            preferences.edit().putBoolean("snowfall", true).putBoolean("snow_chat_list", false).apply();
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

    public static int getSnowDensity() {
        load();
        return snowDensity;
    }

    public static int getSnowSpeed() {
        load();
        return snowSpeed;
    }

    public static void setSnowDensity(int value) {
        load();
        snowDensity = Math.max(0, Math.min(2, value));
        preferences().edit().putInt("snow_density", snowDensity).apply();
    }

    public static void setSnowSpeed(int value) {
        load();
        snowSpeed = Math.max(0, Math.min(2, value));
        preferences().edit().putInt("snow_speed", snowSpeed).apply();
    }

    public static String getDeviceName() {
        load();
        return deviceName;
    }

    public static UpdateChannel getUpdateChannel() {
        load();
        return updateChannel;
    }

    public static void setUpdateChannel(UpdateChannel channel) {
        if (channel == null) throw new IllegalArgumentException("An update channel is required");
        load();
        updateChannel = channel;
        preferences().edit().putString("update_channel", channel.id).apply();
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
