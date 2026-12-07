package org.telegram.ui.Components;

/** Stable preference values; CURRENT preserves Telegram's existing blur strength. */
public enum BlurPreset {
    NONE("none", 0f, false),
    BASIC("basic", .5f, false),
    CURRENT("current", 1f, true),
    MAX("max", 1.5f, false),
    FULL("full", 2f, true);

    public final String key;
    public final float radiusMultiplier;
    public final boolean allowsLiquidGlass;

    BlurPreset(String key, float radiusMultiplier, boolean allowsLiquidGlass) {
        this.key = key;
        this.radiusMultiplier = radiusMultiplier;
        this.allowsLiquidGlass = allowsLiquidGlass;
    }

    public boolean allowsBlur(boolean enabled) {
        return this != NONE && enabled;
    }

    public static BlurPreset fromKey(String key) {
        for (BlurPreset preset : values()) {
            if (preset.key.equals(key)) {
                return preset;
            }
        }
        return CURRENT;
    }
}
