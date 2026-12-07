package org.telegram.ui.ActionBar;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.PowerManager;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;

/** Process-wide receiver: only retains the application context, never an activity. */
final class BatteryThemeController {
    private static boolean registered;

    static void start() {
        if (registered) {
            return;
        }
        Context context = ApplicationLoader.applicationContext;
        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                refresh();
            }
        };
        try {
            IntentFilter filter = new IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED);
            if (Build.VERSION.SDK_INT >= 33) {
                context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                context.registerReceiver(receiver, filter);
            }
            registered = true;
        } catch (Exception error) {
            FileLog.e(error);
        }
        AndroidUtilities.runOnUIThread(BatteryThemeController::refresh);
    }

    static boolean refresh() {
        PowerManager power = (PowerManager) ApplicationLoader.applicationContext.getSystemService(Context.POWER_SERVICE);
        if (power != null) {
            return Theme.setBatterySaverTheme(power.isPowerSaveMode());
        }
        return false;
    }
}
