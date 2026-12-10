package org.libretale.reader;

import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.IBinder;
import android.os.PowerManager;

public final class PlaybackService extends Service {
    private PlaybackEngine playback;
    private PowerManager.WakeLock wakeLock;

    // Audiobooks can play for hours. The lock is released with the active playback service.
    @android.annotation.SuppressLint("WakelockTimeout")
    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        playback = PlaybackEngine.get(this);
        try {
            startForeground(PlaybackNotifications.ID, playback.notifications.foreground(playback),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } catch (IllegalStateException | SecurityException denied) {
            stopSelf(startId);
            playback.onForegroundStartDenied();
            return START_NOT_STICKY;
        }
        if (wakeLock == null) {
            wakeLock = getSystemService(PowerManager.class)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "LibreTale:Playback");
            wakeLock.acquire();
        }
        playback.onForegroundReady(this);
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() {
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        if (playback != null) playback.onForegroundDestroyed(this);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
