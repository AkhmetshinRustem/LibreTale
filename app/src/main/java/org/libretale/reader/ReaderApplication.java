package org.libretale.reader;

import android.app.Application;

public final class ReaderApplication extends Application {
    private PlaybackEngine playback;
    private DownloadQueue downloads;
    private LibraryStore libraryStore;

    @Override public void onCreate() {
        super.onCreate();
        AppLanguage.initialize(this);
        MediaUsage.init(this);
    }

    PlaybackEngine playback() {
        if (playback == null) playback = new PlaybackEngine(this);
        return playback;
    }

    LibraryStore libraryStore() {
        if (libraryStore == null) libraryStore = new LibraryStore(this);
        return libraryStore;
    }

    DownloadQueue downloads() {
        if (downloads == null) downloads = new DownloadQueue(this);
        return downloads;
    }
}
