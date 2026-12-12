package org.telegram.messenger;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import org.telegram.ui.LaunchActivity;

/** Keeps user-requested media transfers alive after leaving a chat or the application task. */
public final class YopgramDownloadsService extends Service {
    private static final String CHANNEL = "yopgram-downloads";
    private static final int ID = 8732835;
    private static YopgramDownloadsService instance;
    private PowerManager.WakeLock wakeLock;
    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            if (instance != YopgramDownloadsService.this) return;
            int count = 0;
            for (int account = 0; account < UserConfig.MAX_ACCOUNT_COUNT; account++) {
                if (!UserConfig.getInstance(account).isClientActivated()) continue;
                FileLoader loader = FileLoader.getInstance(account);
                for (MessageObject message : DownloadController.getInstance(account).downloadingFiles) {
                    if (message != null && loader.isLoadingFile(message.getFileName())) count++;
                }
            }
            if (count == 0) {
                stopSelf();
            } else {
                try { getSystemService(NotificationManager.class).notify(ID, notification(count).build()); }
                catch (RuntimeException error) { FileLog.e(error); }
                AndroidUtilities.runOnUIThread(this, 1000);
            }
        }
    };

    public static void start() {
        if (instance != null) return;
        try {
            ContextCompat.startForegroundService(ApplicationLoader.applicationContext,
                    new Intent(ApplicationLoader.applicationContext, YopgramDownloadsService.class));
        } catch (RuntimeException error) { FileLog.e(error); }
    }

    private NotificationCompat.Builder notification(int count) {
        PendingIntent open = PendingIntent.getActivity(this, ID, new Intent(this, LaunchActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new NotificationCompat.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle("Yopgram").setContentText(LocaleController.getString(R.string.Downloading) + " · " + count)
                .setContentIntent(open).setOnlyAlertOnce(true).setOngoing(true).setProgress(0, 0, true);
    }

    @Override public void onCreate() {
        super.onCreate();
        instance = this;
        if (Build.VERSION.SDK_INT >= 26) getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(CHANNEL, "Yopgram", NotificationManager.IMPORTANCE_LOW));
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        try {
            startForeground(ID, notification(1).build());
            if (wakeLock == null) {
                PowerManager manager = (PowerManager) getSystemService(POWER_SERVICE);
                wakeLock = manager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, getPackageName() + ":downloads");
                wakeLock.acquire(30 * 60 * 1000L);
            }
            AndroidUtilities.cancelRunOnUIThread(refresh);
            AndroidUtilities.runOnUIThread(refresh, 1000);
        } catch (RuntimeException error) {
            FileLog.e(error);
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() {
        instance = null;
        AndroidUtilities.cancelRunOnUIThread(refresh);
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        stopForeground(true);
        super.onDestroy();
    }

    @Override public void onTimeout(int startId, int type) { stopSelf(); }
    @Override public IBinder onBind(Intent intent) { return null; }
}
