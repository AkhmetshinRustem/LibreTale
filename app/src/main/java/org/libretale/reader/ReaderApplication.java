package org.libretale.reader;

import android.app.Application;

public final class ReaderApplication extends Application {
    private PlaybackEngine playback;
    private DownloadQueue downloads;

    @Override public void onCreate() {
        super.onCreate();
        AppLanguage.initialize(this);
    }

    PlaybackEngine playback() {
        if (playback == null) playback = new PlaybackEngine(this);
        return playback;
    }

    DownloadQueue downloads() {
        if (downloads == null) downloads = new DownloadQueue(this);
        return downloads;
    }
}
