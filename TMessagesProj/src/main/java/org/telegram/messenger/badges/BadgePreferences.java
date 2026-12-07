package org.telegram.messenger.badges;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Looper;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.UserConfig;

/** Local display only; this preference cannot hide public records from other clients. */
public final class BadgePreferences {
    public interface Subscription { void close(); }

    private BadgePreferences() {}

    /** Defaults to visible. An account slot reused by another identity also defaults to visible. */
    public static boolean isBadgeDisplayEnabled(int account) {
        long owner = owner(account);
        SharedPreferences preferences = preferences(account);
        return owner == 0 || preferences.getLong("owner_id", 0) != owner
                || preferences.getBoolean("display_enabled", true);
    }

    /** UI thread. Writes MODE_PRIVATE preferences, bound to the signed-in identity in this slot. */
    public static void setBadgeDisplayEnabled(int account, boolean enabled) {
        requireMainThread();
        long owner = owner(account);
        if (owner == 0) throw new IllegalStateException("A signed-in account is required");
        preferences(account).edit().clear().putLong("owner_id", owner)
                .putBoolean("display_enabled", enabled).apply();
    }

    /** UI thread; close on detach/destroy. Listener never receives account/profile data. */
    public static Subscription observe(int account, Runnable listener) {
        requireMainThread();
        SharedPreferences preferences = preferences(account);
        SharedPreferences.OnSharedPreferenceChangeListener observer = (prefs, key) -> listener.run();
        preferences.registerOnSharedPreferenceChangeListener(observer);
        return () -> {
            requireMainThread();
            preferences.unregisterOnSharedPreferenceChangeListener(observer);
        };
    }

    static long owner(int account) {
        checkAccount(account);
        UserConfig config = UserConfig.getInstance(account);
        long id = config.getClientUserId();
        return config.isClientActivated() && Badge.isValidUserId(id) ? id : 0;
    }

    static void requireMainThread() {
        if (Looper.myLooper() != Looper.getMainLooper()) throw new IllegalStateException("Use the UI thread");
    }

    private static SharedPreferences preferences(int account) {
        checkAccount(account);
        Context context = ApplicationLoader.applicationContext;
        if (context == null) throw new IllegalStateException("Application is not initialized");
        return context.getSharedPreferences("yopgram_badges_display_" + account, Context.MODE_PRIVATE);
    }

    private static void checkAccount(int account) {
        if (account < 0 || account >= UserConfig.MAX_ACCOUNT_COUNT) throw new IllegalArgumentException("Invalid account");
    }
}
