package org.libretale.reader;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import static org.libretale.reader.AppLanguage.tr;

public final class DownloadService extends Service {
    private static final String CHANNEL = "book_downloads";
    private static final int NOTIFICATION_ID = 7302;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private DownloadQueue queue() { return ((ReaderApplication) getApplication()).downloads(); }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL,
                tr(R.string.downloads_channel), NotificationManager.IMPORTANCE_LOW));
        try {
            startForeground(NOTIFICATION_ID, notification(queue().active()), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } catch (IllegalStateException | SecurityException error) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        handler.removeCallbacks(refresh);
        handler.post(refresh);
        return START_NOT_STICKY;
    }

    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            DownloadState state = queue().active();
            if (state == null) {
                stopSelf();
                return;
            }
            getSystemService(NotificationManager.class).notify(NOTIFICATION_ID, notification(state));
            handler.postDelayed(this, 2500);
        }
    };

    private Notification notification(DownloadState state) {
        Intent open = new Intent(this, MainActivity.class).setAction(Intent.ACTION_VIEW).putExtra("showDownloads", true);
        PendingIntent tap = PendingIntent.getActivity(this, NOTIFICATION_ID, open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder notification = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification_reading)
                .setContentTitle(tr(R.string.downloads_channel))
                .setContentIntent(tap)
                .setOnlyAlertOnce(true)
                .setOngoing(true);
        if (state != null) notification.setContentText(state.title)
                .setProgress(100, state.percent(), state.tracks == 0);
        return notification.build();
    }

    @Override public void onTimeout(int startId, int foregroundServiceType) {
        queue().pause();
        stopSelf();
    }

    @Override public void onDestroy() {
        handler.removeCallbacks(refresh);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
