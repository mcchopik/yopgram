package org.telegram.ui.Components;

import android.content.Context;
import android.content.SharedPreferences;

import org.telegram.messenger.ApplicationLoader;

/** Blur preferences are independent of device classification and animation budgets. */
public final class BlurPreferences {
    private static volatile BlurPreset preset;
    private static volatile boolean backgroundBlur;
    private static volatile int generation;

    private static SharedPreferences preferences() {
        return ApplicationLoader.applicationContext.getSharedPreferences("yopgram-rendering", Context.MODE_PRIVATE);
    }

    public static BlurPreset getPreset() {
        if (preset == null) {
            SharedPreferences preferences = preferences();
            backgroundBlur = preferences.getBoolean("background_blur", false);
            preset = BlurPreset.fromKey(preferences.getString("blur_preset", "current"));
        }
        return preset;
    }

    public static void setPreset(BlurPreset value) {
        getPreset();
        if (preset != value) {
            preset = value;
            generation++;
            preferences().edit().putString("blur_preset", value.key).apply();
        }
    }

    public static int getGeneration() {
        getPreset();
        return generation;
    }

    public static boolean isBackgroundBlurEnabled() {
        return getPreset() != BlurPreset.NONE && backgroundBlur;
    }

    public static void setBackgroundBlurEnabled(boolean enabled) {
        getPreset();
        backgroundBlur = enabled;
        generation++;
        preferences().edit().putBoolean("background_blur", enabled).apply();
    }

    private BlurPreferences() {}
}
