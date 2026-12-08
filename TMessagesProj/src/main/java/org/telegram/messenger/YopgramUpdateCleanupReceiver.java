package org.telegram.messenger;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Cleans the private APK cache once the system has installed the downloaded update. */
public final class YopgramUpdateCleanupReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent != null && Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction())) {
            YopgramUpdater.cleanupInstalledUpdate();
        }
    }
}
