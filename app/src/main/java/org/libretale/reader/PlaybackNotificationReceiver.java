package org.libretale.reader;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public final class PlaybackNotificationReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if (action == null) return;
        PlaybackEngine playback = PlaybackEngine.get(context);
        switch (action) {
            case PlaybackNotifications.HIDE:
                playback.notifications.hide();
                playback.refreshNotification();
                break;
            case PlaybackNotifications.TOGGLE:
                if (playback.tracks != null) playback.togglePlayback();
                break;
            case PlaybackNotifications.FORWARD:
                playback.skip(context.getSharedPreferences("reader", Context.MODE_PRIVATE).getInt("jump_forward", 30) * 1000);
                break;
        }
    }
}
