package org.libretale.reader;

import android.app.Application;

public final class ReaderApplication extends Application {
    private PlaybackEngine playback;
    private volatile Daisy activeLibrary;
    private final android.os.Handler sessions = new android.os.Handler(android.os.Looper.getMainLooper());
    private final java.util.concurrent.ExecutorService sessionWorker =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private static final long SESSION_IDLE = 4 * 60_000L;

    // Keep the library independent of tab changes, Activity recreation and the radio player.
    void useLibrary(Daisy client) {
        sessions.removeCallbacks(checkSession);
        activeLibrary=client;
        if (client!=null) sessions.postDelayed(checkSession,SESSION_IDLE);
    }

    private final Runnable checkSession = new Runnable() {
        @Override public void run() {
            Daisy client=activeLibrary;
            if (client==null) return;
            long remaining=client.untilIdle(SESSION_IDLE);
            if (remaining>0) {
                sessions.postDelayed(this,remaining);
                return;
            }
            sessionWorker.execute(() -> {
                try {
                    android.app.ActivityManager.RunningAppProcessInfo process =
                            new android.app.ActivityManager.RunningAppProcessInfo();
                    android.app.ActivityManager.getMyMemoryState(process);
                    if (process.importance>android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE) return;
                    android.net.ConnectivityManager cm=getSystemService(android.net.ConnectivityManager.class);
                    android.net.NetworkCapabilities caps=cm.getNetworkCapabilities(cm.getActiveNetwork());
                    if (caps!=null && caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
                            && client==activeLibrary && client.untilIdle(SESSION_IDLE)==0) client.checkSession();
                } catch (Exception ignored) {
                    // Daisy reports network failures to the library and shelf screens.
                } finally {
                    sessions.post(() -> {
                        if (client==activeLibrary) sessions.postDelayed(this,SESSION_IDLE);
                    });
                }
            });
        }
    };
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
        LibraryCookies.install();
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
