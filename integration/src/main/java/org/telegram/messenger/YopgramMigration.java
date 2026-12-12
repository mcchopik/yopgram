package org.telegram.messenger;

import android.content.Context;
import android.content.SharedPreferences;

/** Preserve existing display preferences when their implementation moves to exteraGram. */
public final class YopgramMigration {
    private YopgramMigration() {}

    public static void migrate() {
        Context context = ApplicationLoader.applicationContext;
        SharedPreferences target = context.getSharedPreferences("exteraconfig", Context.MODE_PRIVATE);
        if (target.getBoolean("yopgram_migrated", false)) return;
        SharedPreferences source = context.getSharedPreferences("yopgram", Context.MODE_PRIVATE);
        SharedPreferences.Editor editor = target.edit();
        transfer(source, target, editor, "hide_phone", "hidePhoneNumber");
        transfer(source, target, editor, "show_seconds", "formatTimeWithSeconds");
        transfer(source, target, editor, "exact_counts", "disableNumberRounding");
        transfer(source, target, editor, "material3_switches", "newSwitchStyle");
        editor.putBoolean("yopgram_migrated", true).apply();
    }

    private static void transfer(SharedPreferences source, SharedPreferences target, SharedPreferences.Editor editor,
                                 String oldKey, String newKey) {
        if (source.contains(oldKey) && !target.contains(newKey)) editor.putBoolean(newKey, source.getBoolean(oldKey, false));
    }
}
