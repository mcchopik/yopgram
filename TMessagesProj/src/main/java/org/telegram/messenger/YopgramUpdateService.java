package org.telegram.messenger;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import org.telegram.ui.LaunchActivity;

import java.io.File;

/** One update transfer owned by Android, independent of any activity or bottom sheet. */
public final class YopgramUpdateService extends Service {
    private static final String CHANNEL = "yopgram-updates";
    private static final int NOTIFICATION = 8732834;
    private static volatile YopgramUpdater.Update current;
    private static volatile boolean downloading;
    private static volatile int progress;
    private static volatile Exception failure;
    private static volatile File ready;
    private Thread worker;
    private PowerManager.WakeLock wakeLock;

    public static boolean isDownloading() { return downloading; }
    public static int getProgress() { return progress; }
    public static Exception getFailure() { return failure; }
    public static YopgramUpdater.Update getUpdate() { return current; }
    public static File getReadyFile() { File file = ready; return file != null && file.isFile() ? file : null; }

    public static synchronized boolean clearFinished() {
        if (downloading) return false;
        current = null;
        ready = null;
        failure = null;
        progress = 0;
        ApplicationLoader.applicationContext.getSystemService(NotificationManager.class).cancel(NOTIFICATION);
        return true;
    }

    public static synchronized void start(YopgramUpdater.Update update) throws Exception {
        if (downloading || update == null) return;
        if (current != null && current.sha256.equals(update.sha256) && getReadyFile() != null) return;
        current = update;
        ready = null;
        failure = null;
        downloading = true;
        progress = 0;
        try {
            ContextCompat.startForegroundService(ApplicationLoader.applicationContext,
                    new Intent(ApplicationLoader.applicationContext, YopgramUpdateService.class));
        } catch (Exception error) {
            downloading = false;
            failure = error;
            throw error;
        }
    }

    @Override public void onCreate() {
        super.onCreate();
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager.class).createNotificationChannel(
                    new NotificationChannel(CHANNEL, "Yopgram", NotificationManager.IMPORTANCE_LOW));
        }
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        try {
            startForeground(NOTIFICATION, notification(false, false));
        } catch (Exception error) {
            failure = error;
            downloading = false;
            stopSelf();
            return START_NOT_STICKY;
        }
        if (worker != null) return START_NOT_STICKY;
        YopgramUpdater.Update update = current;
        if (update == null) {
            downloading = false;
            stopSelf();
            return START_NOT_STICKY;
        }
        PowerManager manager = (PowerManager) getSystemService(POWER_SERVICE);
        wakeLock = manager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, getPackageName() + ":update");
        wakeLock.acquire(30 * 60 * 1000L);
        worker = new Thread(() -> {
            try {
                ready = YopgramUpdater.download(update, value -> {
                    if (progress != value) {
                        progress = value;
                        publish(false, false);
                    }
                });
            } catch (Exception error) {
                failure = error;
            } finally {
                if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
                AndroidUtilities.runOnUIThread(() -> {
                    worker = null;
                    downloading = false;
                    stopForeground(false);
                    publish(true, failure != null);
                    stopSelf();
                });
            }
        }, "yopgram-update-transfer");
        worker.start();
        return START_NOT_STICKY;
    }

    private Notification notification(boolean done, boolean failed) {
        Intent open = new Intent(this, LaunchActivity.class).putExtra("yopgram_update", true)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pending = PendingIntent.getActivity(this, NOTIFICATION, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(done ? android.R.drawable.stat_sys_download_done : android.R.drawable.stat_sys_download)
                .setContentTitle("Yopgram")
                .setContentText(LocaleController.getString(failed ? R.string.YopgramUpdateFailed
                        : done ? R.string.YopgramInstallUpdate : R.string.YopgramDownloadingUpdate))
                .setContentIntent(pending).setOnlyAlertOnce(true).setOngoing(!done).setAutoCancel(done);
        if (!done) builder.setProgress(100, progress, progress == 0);
        return builder.build();
    }

    private void publish(boolean done, boolean failed) {
        try { getSystemService(NotificationManager.class).notify(NOTIFICATION, notification(done, failed)); }
        catch (RuntimeException error) { FileLog.e(error); }
    }

    @Override public void onTimeout(int startId, int fgsType) {
        if (worker != null) worker.interrupt();
        downloading = false;
        stopForeground(true);
        stopSelf();
    }

    @Override public void onDestroy() {
        if (worker != null && worker.isAlive()) worker.interrupt();
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
