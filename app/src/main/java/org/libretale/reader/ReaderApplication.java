package org.libretale.reader;

import android.app.Application;

public final class ReaderApplication extends Application {
    private PlaybackEngine playback;
    private NearbySync nearby;
    NearbySync sync() {
        if (nearby==null) nearby=new NearbySync(this);
        return nearby;
    }
    String openBook() { return playback==null || playback.tracks==null ? null : playback.bookKey; }
    void syncChanged() { if(nearby!=null) nearby.changed(); }
    private DownloadQueue downloads;
    private LibraryStore libraryStore;

    @Override public void onCreate() {
        super.onCreate();
        AppLanguage.initialize(this);
        MediaUsage.init(this);
        RadioExtras.removeOldFiles(this);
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
