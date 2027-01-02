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
        Notification.Builder notification = ReaderDesign.notification(this,CHANNEL,R.drawable.ic_download)
                .setCategory(Notification.CATEGORY_PROGRESS)
                .setContentTitle(tr(R.string.downloads_channel))
                .setContentIntent(tap);
        if (state != null) {
            int percent=state.percent();
            boolean known=state.expectedBytes>0 || state.tracks>0;
            String detail=state.title;
            if(state.tracks>0)detail+="\n"+tr(R.string.download_count,state.completedTracks,state.tracks);
            if(known)notification.setSubText(percent+"%");
            notification.setContentText(state.title)
                    .setStyle(new Notification.BigTextStyle().bigText(detail))
                    .setProgress(100,percent,!known);
        }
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
