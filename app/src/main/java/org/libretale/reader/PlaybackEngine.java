package org.libretale.reader;

import static org.libretale.reader.AppLanguage.tr;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.MediaPlayer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.io.FileInputStream;
import android.content.BroadcastReceiver;
import android.content.IntentFilter;
import java.net.URL;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

final class PlaybackEngine {
    private final Context context;
    private final SharedPreferences preferences;
    private final LibraryStore store;
    final PlaybackNotifications notifications;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Runnable changed;
    private Consumer<String> status;
    Daisy source;
    String catalogKey;

    static PlaybackEngine get(Context context) {
        return ((ReaderApplication) context.getApplicationContext()).playback();
    }

    void attach(Runnable changed, Consumer<String> status) {
        this.changed = changed;
        this.status = status;
    }

    void detach(Runnable changed) {
        if (this.changed != changed) return;
        this.changed = null;
        this.status = null;
    }

    private void message(String text) {
        if (status != null) status.accept(text);
    }

    private final ExecutorService audioWorker = Executors.newFixedThreadPool(2);
    private final AudioCache audioCache;
    private java.util.concurrent.Future<?> prefetch;
    private int initialPosition = -1;
    private GrowingAudio growingAudio;
    private boolean resumeAfterFocus;
    private final BroadcastReceiver noisy = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(intent.getAction())) pausePlayback();
        }
    };
    String activeId;
    String author = "";
    String narrator = "";
    String bookSite = "";
    boolean added;
    private long lastTransportTap;
    private final ListeningHistory history;
    private long listeningSince = -1;
    private float listeningSpeed = 1f;
    private boolean playbackForeground;
    private boolean startingService;
    private boolean playWhenForeground;
    private PlaybackService foregroundService;
    MediaPlayer player;
    List<Track> tracks;
    private java.util.concurrent.Future<?> audioLoad;
    String bookTitle;
    String bookKey;
    final PlaybackProgress.Window timeline=new PlaybackProgress.Window();
    String listeningAccount;
    int track;
    boolean prepared;
    private final AudioManager audioManager;
    private final AudioFocusRequest audioFocus;
    final MediaSession mediaSession;
    float speed = 1;
    long sleepDeadline;
    private boolean ducked;
    private float gain = 1f;
    private AudioAnalysis analysis;
    private java.util.concurrent.Future<?> analysisTask;
    File playingFile;

    void audioOptionsChanged() {
        if (analysisTask != null) analysisTask.cancel(true);
        analysis = null;
        if (playingFile != null && player != null) analyse(player,playingFile);
    }

    private void analyse(MediaPlayer owner,File file) {
        playingFile = file;
        if (!preferences.getBoolean("level_audio",false) && !preferences.getBoolean("skip_quiet",false)) return;
        analysisTask = AudioAnalysis.start(file,result -> handler.post(() -> {
            if (player == owner && playingFile == file) analysis = result;
        }));
    }

    void applyVolume() { if (prepared) adjustAudio(); }

    private void adjustAudio() {
        if (!prepared || player == null) return;
        float target = analysis != null && preferences.getBoolean("level_audio",false) ? analysis.gain : 1f;
        gain += (target-gain)*0.25f;
        float fade = sleepDeadline == 0 ? 1f : Math.max(0f,Math.min(1f,
                (sleepDeadline-android.os.SystemClock.elapsedRealtime())/15000f));
        float volume = gain*fade*(ducked ? 0.25f : 1f);
        player.setVolume(volume,volume);
        if (analysis != null && player.isPlaying() && preferences.getBoolean("skip_quiet",false)) {
            int pos = player.getCurrentPosition();
            for (int[] gap : analysis.gaps) {
                if (gap[0] > pos) break;
                if (pos < gap[1]-300) {
                    player.seekTo(gap[1],MediaPlayer.SEEK_CLOSEST);
                    break;
                }
            }
        }
    }

    private boolean removeFinishedCopy() {
        if (!preferences.getBoolean("auto_delete_finished",false)
                || tracks.get(track).file == null || listeningAccount == null || !listeningAccount.startsWith("playback/")) return false;
        String scope = "downloads/" + listeningAccount.substring("playback/".length());
        org.json.JSONArray books = store.records(scope);
        for (int i=0;i<books.length();i++) {
            org.json.JSONObject book = books.optJSONObject(i);
            if (book == null || !book.optString("id").equals(activeId)) continue;
            String folder = book.optString("directory");
            File dir = new File(context.getFilesDir(),"audio-"+folder);
            if (!folder.matches("[a-fA-F0-9-]{36}") || !dir.equals(tracks.get(track).file.getParentFile())) return false;
            String progressKey = "finished/"+folder;
            java.util.Set<String> completed = new java.util.HashSet<>(preferences.getStringSet(progressKey,
                    java.util.Collections.emptySet()));
            completed.add(String.valueOf(track));
            preferences.edit().putStringSet(progressKey,completed).apply();
            if (track != tracks.size()-1 || completed.size()!=tracks.size()) return false;
            preferences.edit().remove(progressKey).apply();
            String id = activeId;
            pausePlayback();
            release();
            tracks = null;
            activeId = null;
            notifications.select(null);
            mediaSession.setActive(false);
            store.update(scope,id,null,Integer.MAX_VALUE,ok -> {
                if (ok) audioWorker.execute(() -> {
                    DownloadQueue.purge(dir);
                    DownloadQueue.forgetMeasurements(preferences,folder);
                });
            });
            updatePlayer();
            return true;
        }
        return false;
    }
    static final class Track {
        final URL url;
        final boolean lkf;
        final File file;
        int duration;
        long bytes;
        String name = "";

        Track(URL url, boolean lkf) {
            this.url = url;
            this.lkf = lkf;
            this.file = null;
        }

        Track(File file) {
            this.url = null;
            this.lkf = false;
            this.file = file;
            this.bytes = file.length();
        }
    }

    PlaybackEngine(ReaderApplication context) {
        this.context = context;
        preferences = context.getSharedPreferences("reader", Context.MODE_PRIVATE);
        audioCache = new AudioCache(context.getCacheDir());
        IntentFilter noisyFilter = new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
        if (android.os.Build.VERSION.SDK_INT >= 33) context.registerReceiver(noisy, noisyFilter, Context.RECEIVER_NOT_EXPORTED);
        else context.registerReceiver(noisy, noisyFilter);
        notifications = new PlaybackNotifications(context, preferences);
        store = context.libraryStore();
        history = new ListeningHistory(store);
        File[] stale = context.getCacheDir().listFiles((directory, name) ->
                name.startsWith("audio-") && name.endsWith(".tmp"));
        if (stale != null) for (File file : stale) file.delete();
        audioManager = context.getSystemService(AudioManager.class);
        audioFocus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(speechAttributes())
                .setOnAudioFocusChangeListener(change -> {
                    int mode = audioManager.getMode();
                    boolean call = mode == AudioManager.MODE_RINGTONE || mode == AudioManager.MODE_IN_CALL
                            || mode == AudioManager.MODE_IN_COMMUNICATION;
                    if (change == AudioManager.AUDIOFOCUS_LOSS
                            || (call && change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
                            && preferences.getBoolean("pause_on_call", true))) {
                        pausePlayback();
                    } else if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT && !call && prepared && player.isPlaying()) {
                        recordListening(true);
                        player.pause();
                        savePosition();
                        resumeAfterFocus = true;
                        updatePlayer();
                    } else if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK && prepared) {
                        ducked = true;
                        adjustAudio();
                    } else if (change == AudioManager.AUDIOFOCUS_GAIN && prepared) {
                        ducked = false;
                        adjustAudio();
                        if (resumeAfterFocus) {
                            resumeAfterFocus = false;
                            startPlayback();
                        }
                    }
                }, handler).build();
        mediaSession = new MediaSession(context, context.getString(R.string.app_name));
        mediaSession.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { if (player == null && tracks != null) togglePlayback(); else if (prepared && !player.isPlaying()) startPlayback(); }
            @Override public void onPause() { pausePlayback(); }
            @Override public void onSeekTo(long position) { seek((int) Math.min(Integer.MAX_VALUE, position)); }
            @Override public void onRewind() { skip(-preferences.getInt("jump_back", 15) * 1000); }
            @Override public void onFastForward() { skip(preferences.getInt("jump_forward", 30) * 1000); }
            @Override public void onSkipToNext() { if (tracks != null) selectTrack(track + 1); }
            @Override public void onSkipToPrevious() { if (tracks != null) selectTrack(track - 1); }
        }, handler);
        speed = preferences.getFloat("default_speed", 1);

        handler.postDelayed(tick, 1000);
    }

    private static AudioAttributes speechAttributes() {
        return new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
    }

    void prepare(int start, boolean play) {
        release(play && playbackForeground);
        Track selected = tracks.get(track);
        MediaPlayer next = new MediaPlayer();
        listeningSpeed = 1f;
        player = next;
        if (play) showPlaybackNotification();
        Daisy client = source;
        if (selected.file != null) {
            analyse(next,selected.file);
            prepareStream(next, () -> next.setDataSource(selected.file.getAbsolutePath()), start, play);
            return;
        }
        String account = listeningAccount;
        StreamingLoad stream = new StreamingLoad(next, start, play);
        audioLoad = audioWorker.submit(() -> {
            try {
                File file;
                try {
                    file = audioCache.load(client, selected, account, growing -> {
                        if (!handler.post(() -> stream.open(growing))) closeGrowing(growing);
                    });
                } catch (java.net.SocketTimeoutException timeout) {
                    if (Thread.currentThread().isInterrupted()) return;
                    file = audioCache.load(client, selected, account);
                }
                File cached = file;
                handler.post(() -> stream.completed(cached));
            } catch (Exception error) {
                handler.post(() -> {
                    if (player != next) return;
                    String reason = error.getClass() == java.io.IOException.class ? error.getMessage()
                            : error instanceof java.net.SocketTimeoutException ? tr(R.string.ui_the_audio_server_did_not_respond_in_time)
                            : tr(R.string.ui_could_not_connect_to_the_audio_server);
                    playbackError(reason);
                });
            }
        });
        message(selected.lkf ? tr(R.string.ui_loading_lkf_track) : tr(R.string.ui_connecting_to_audio));
        updatePlayer();
    }

    private static void closeGrowing(GrowingAudio source) {
        if (source == null) return;
        try { source.close(); }
        catch (java.io.IOException ignored) { }
    }

    private final class StreamingLoad {
        private final MediaPlayer target;
        private final int start;
        private boolean play;
        private int fallbackPosition;
        private File complete;
        private boolean opened;
        private boolean rejected;

        StreamingLoad(MediaPlayer target, int start, boolean play) {
            this.target = target;
            this.start = start;
            this.play = play;
            fallbackPosition = start;
        }

        void open(GrowingAudio source) {
            if (player != target) {
                closeGrowing(source);
                return;
            }
            growingAudio = source;
            opened = true;
            prepareStream(target, () -> target.setDataSource(source), start, play, this::fallback);
        }

        void completed(File file) {
            if (player != target) return;
            complete = file;
            analyse(target,file);
            if (!opened || rejected) openComplete();
        }

        void fallback() {
            if (player != target || rejected) return;
            if (prepared) {
                try {
                    fallbackPosition = Math.max(fallbackPosition, target.getCurrentPosition());
                    play = listeningSince >= 0;
                } catch (IllegalStateException ignored) { }
            }
            rejected = true;
            recordListening(true);
            prepared = false;
            closeGrowing(growingAudio);
            growingAudio = null;
            target.reset();
            if (complete != null) openComplete();
            else updatePlayer();
        }

        private void openComplete() {
            prepareStream(target, () -> {
                try (FileInputStream input = new FileInputStream(complete)) {
                    target.setDataSource(input.getFD());
                }
            }, fallbackPosition, play);
        }
    }

    private interface AudioSource { void set() throws Exception; }

    private void prepareStream(MediaPlayer next, AudioSource source, int start, boolean play) {
        prepareStream(next, source, start, play, null);
    }

    private void prepareStream(MediaPlayer next, AudioSource source, int start, boolean play, Runnable fallback) {
        try {
            next.setAudioAttributes(speechAttributes());
            source.set();
            next.setOnPreparedListener(ready -> {
                if (player != ready) return;
                prepared = true;
                int duration = ready.getDuration();
                if (duration > 0 && (growingAudio == null || tracks.get(track).duration <= 0)) {
                    tracks.get(track).duration = duration;
                }
                String durationKey = catalogKey + "/duration";
                if (preferences.getLong(durationKey,0)<=0) {
                    long totalDuration=timeline.read(tracks,track,0,tracks.get(track).duration,0).duration;
                    if(totalDuration>0)preferences.edit().putLong(durationKey,totalDuration).apply();
                }
                initialPosition = start > 0
                        ? (growingAudio == null && duration > 0 ? Math.min(start, duration - 1) : start)
                        : -1;
                if (!play && initialPosition >= 0) ready.seekTo(initialPosition);
                message("");
                mediaSession.setMetadata(new MediaMetadata.Builder()
                        .putString(MediaMetadata.METADATA_KEY_TITLE, bookTitle)
                        .putString(MediaMetadata.METADATA_KEY_ARTIST, author)
                        .putLong(MediaMetadata.METADATA_KEY_DURATION, ready.getDuration()).build());
                mediaSession.setActive(true);
                if (play) startPlayback();
                updatePlayer();
            });
            next.setOnCompletionListener(done -> {
                if (player != done) return;
                if (track == tracks.size()-1) setBookFinished(true);
                if (removeFinishedCopy()) return;
                if (track + 1 < tracks.size() && preferences.getBoolean("auto_next", true)) selectTrack(track + 1, true);
                else {
                    seek(0);
                    pausePlayback();
                    message(track + 1 == tracks.size() ? tr(R.string.ui_end_of_book) : tr(R.string.ui_end_of_track));
                    updatePlayer();
                }
            });
            next.setOnErrorListener((failed, what, extra) -> {
                if (player == failed) {
                    if (fallback != null) { fallback.run(); return true; }
                    playbackError(extra == MediaPlayer.MEDIA_ERROR_UNSUPPORTED || extra == MediaPlayer.MEDIA_ERROR_MALFORMED
                            ? tr(R.string.ui_android_could_not_recognize_the_audio_in_this)
                            : tr(R.string.ui_the_audio_stream_was_interrupted_or_unavailable_player) + extra + ".");
                }
                return true;
            });
            next.prepareAsync();
        } catch (Exception error) {
            if (fallback != null) fallback.run();
            else playbackError(tr(R.string.ui_android_could_not_open_the_downloaded_track));
        }
        updatePlayer();
    }

    private void playbackError(String reason) {
        release();
        message(reason);
        updatePlayer();
    }

    void togglePlayback() {
        long now = android.os.SystemClock.elapsedRealtime();
        if (now - lastTransportTap < 450) return;
        lastTransportTap = now;
        if (player == null) {
            prepare(savedPosition(), true);
        } else if (prepared) {
            if (player.isPlaying()) pausePlayback();
            else startPlayback();
        }
    }

    void startPlayback() {
        if (!prepared || player.isPlaying()) return;
        showPlaybackNotification();
        if (playbackForeground && foregroundService == null) {
            playWhenForeground = true;
            return;
        }
        if (audioManager.requestAudioFocus(audioFocus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            message(tr(R.string.ui_android_has_not_granted_audio_focus_yet));
            stopPlaybackNotification();
            return;
        }
        int position = initialPosition >= 0 ? initialPosition : player.getCurrentPosition();
        initialPosition = -1;
        long pausedAt = store.getLong(bookKey + "/pausedAt", 0);
        int rewind = preferences.getBoolean("smart_rewind", true)
                ? smartRewindMillis(pausedAt, System.currentTimeMillis()) : 0;
        if (position > 0 && (rewind > 0 || player.getCurrentPosition() != position)) {
            player.seekTo(Math.max(0, position - rewind));
        }
        setPauseTime(0);
        ducked = false;
        adjustAudio();
        player.start();
        setBookFinished(false);
        prefetchNext();
        listeningSince = android.os.SystemClock.elapsedRealtime();
        applySpeed();
        updatePlayer();
    }

    static int smartRewindMillis(long pausedAt, long now) {
        if (pausedAt <= 0 || now <= pausedAt) return 0;
        long elapsed = now - pausedAt;
        if (elapsed < 60_000) return 0;
        if (elapsed < 600_000) return 5_000;
        if (elapsed < 3_600_000) return 10_000;
        return elapsed < 86_400_000 ? 20_000 : 30_000;
    }

    private void prefetchNext() {
        if (!preferences.getBoolean("auto_next", true) || source == null
                || track + 1 >= tracks.size() || tracks.get(track + 1).url == null
                || (prefetch != null && !prefetch.isDone())) return;
        android.net.ConnectivityManager network = context.getSystemService(android.net.ConnectivityManager.class);
        if (network == null || network.isActiveNetworkMetered()) return;
        Track next = tracks.get(track + 1);
        Daisy client = source;
        String account = listeningAccount;
        prefetch = audioWorker.submit(() -> {
            try { audioCache.load(client, next, account); }
            catch (Exception ignored) { }
        });
    }

    void applySpeed() {
        recordListening(false);
        try {
            player.setPlaybackParams(player.getPlaybackParams().setSpeed(speed).setPitch(1));
            listeningSpeed = speed;
        } catch (IllegalArgumentException | IllegalStateException error) {
            message(tr(R.string.ui_this_device_does_not_support_the_selected_speed));
        }
    }

    void pausePlayback() {
        resumeAfterFocus = false;
        recordListening(true);
        if (!prepared && player != null) release();
        if (prepared && player.isPlaying()) {
            player.pause();
            savePosition();
            setPauseTime(System.currentTimeMillis());
            ((ReaderApplication)context.getApplicationContext()).syncChanged();
        }
        audioManager.abandonAudioFocusRequest(audioFocus);
        stopPlaybackNotification();
        updatePlayer();
    }

    void selectTrack(int index) {
        selectTrack(index, prepared && player.isPlaying());
    }

    void selectTrack(int index, boolean play) {
        if (index < 0 || index >= tracks.size()) {
            message(tr(R.string.ui_no_more_tracks));
            return;
        }
        savePosition();
        setBookFinished(false);
        track = index;
        writePosition(0, 0);
        prepare(0, play);
    }

    void skip(int delta) {
        if (prepared) seek(player.getCurrentPosition() + delta);
    }

    void seek(int position) {
        if (!prepared) return;
        int duration = player.getDuration();
        if (duration <= 0) return;
        initialPosition = -1;
        if(position>0)setBookFinished(false);
        setPauseTime(0);
        player.seekTo(Math.min(Math.max(position, 0), duration));
        updatePlayer();
    }


    private void updatePlayer() {
        boolean playing = prepared && player.isPlaying();
        int position = prepared ? player.getCurrentPosition() : 0;
        if (mediaSession.isActive()) {
            mediaSession.setPlaybackState(new PlaybackState.Builder()
                    .setActions(PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                            | PlaybackState.ACTION_SEEK_TO | PlaybackState.ACTION_REWIND | PlaybackState.ACTION_FAST_FORWARD
                            | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS)
                    .setState(playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED, position, playing ? speed : 0)
                    .build());
        }
        refreshNotification();
        if (changed != null) changed.run();
    }

    long trackDuration() {
        long total = 0;
        for (Track item : tracks) {
            if (item.duration <= 0) return 0;
            total += item.duration;
        }
        return total;
    }

    int currentBookPosition() {
        if(initialPosition>=0)return initialPosition;
        return prepared?player.getCurrentPosition():savedPosition();
    }

    int savedTrack() { return (int) store.getLong(bookKey + "/track", 0); }
    int savedPosition() { return (int) store.getLong(bookKey + "/position", 0); }

    private void setPauseTime(long millis) {
        store.updateMetrics(java.util.Collections.singletonMap(bookKey + "/pausedAt", millis));
    }

    private void setBookFinished(boolean finished) {
        if (bookKey==null) return;
        String key=bookKey+"/meterDone";
        if ((store.getLong(key,0)!=0)!=finished)
            store.updateMetrics(java.util.Collections.singletonMap(key,finished?1L:0L));
    }

    private void putChanged(java.util.Map<String,Object> values,String suffix,long value) {
        if(store.getLong(bookKey+suffix,Long.MIN_VALUE)!=value)values.put(bookKey+suffix,value);
    }

    private void writePosition(int position, long millis) {
        java.util.Map<String, Object> values = new java.util.HashMap<>();
        if (track != savedTrack() || position != store.getLong(bookKey + "/position",-1) || (millis == 0 && position == 0 && store.getLong(bookKey + "/pausedAt",0) != 0))
            values.put(bookKey + "/updated",System.currentTimeMillis());
        if (tracks!=null && track>=0 && track<tracks.size()) {
            PlaybackProgress p=timeline.read(tracks,track,0,tracks.get(track).duration,0);
            putChanged(values,"/meterCount",tracks.size());
            putChanged(values,"/meterIndex",track);
            putChanged(values,"/meterBefore",p.elapsed);
            putChanged(values,"/meterLength",tracks.get(track).duration);
            putChanged(values,"/meterTotal",p.duration);
        }
        values.put(bookKey + "/track", track);
        values.put(bookKey + "/position", position);
        values.put(bookKey + "/pausedAt", millis);
        store.updateMetrics(values);
    }

    void savePosition() {
        if (prepared && bookKey != null) {
            writePosition(initialPosition >= 0 ? initialPosition : player.getCurrentPosition(),
                    player.isPlaying() ? System.currentTimeMillis() : store.getLong(bookKey + "/pausedAt", 0));
        }
    }

    void release() {
        release(false);
    }

    private void release(boolean keepForeground) {
        if (analysisTask != null) analysisTask.cancel(true);
        analysis = null;
        playingFile = null;
        gain = 1f;
        ducked = false;
        recordListening(true);
        initialPosition = -1;
        resumeAfterFocus = false;
        if (prefetch != null) prefetch.cancel(true);
        prefetch = null;
        playWhenForeground = false;
        if (audioLoad != null) {
            audioLoad.cancel(true);
            audioLoad = null;
        }
        if (!keepForeground) {
            audioManager.abandonAudioFocusRequest(audioFocus);
            stopPlaybackNotification();
            mediaSession.setActive(false);
        }
        prepared = false;
        closeGrowing(growingAudio);
        growingAudio = null;
        if (player != null) {
            player.release();
            player = null;
        }
    }


    private void recordListening(boolean stopping) {
        if (listeningSince < 0) return;
        long now = android.os.SystemClock.elapsedRealtime();
        history.add(listeningAccount, bookKey, bookTitle, author, narrator, now - listeningSince, listeningSpeed,
                java.time.Instant.now(), java.time.ZoneId.systemDefault());
        listeningSince = stopping ? -1 : now;
    }

    ListeningHistory.Snapshot listeningStatistics(String account) {
        recordListening(false);
        return history.snapshot(java.time.LocalDate.now(), account);
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (sleepDeadline != 0 && android.os.SystemClock.elapsedRealtime() >= sleepDeadline) {
                sleepDeadline = 0;
                pausePlayback();
                applyVolume();
                message(tr(R.string.ui_the_sleep_timer_stopped_playback));
            }
            if (listeningSince >= 0 && android.os.SystemClock.elapsedRealtime() - listeningSince >= 10_000) {
                boolean playing = prepared && player.isPlaying();
                recordListening(!playing);
                savePosition();
            }
            if (prepared && (analysis != null || sleepDeadline != 0 || gain < 0.999f)) adjustAudio();
            handler.postDelayed(this, sleepDeadline != 0 && sleepDeadline-android.os.SystemClock.elapsedRealtime() < 16000
                    ? 150 : analysis != null ? 300 : 1000);
        }
    };

    void showPlaybackNotification() {
        if (!preferences.getBoolean("background", true) || playbackForeground) return;
        playbackForeground = true;
        if (startingService) return;
        try {
            context.startForegroundService(new Intent(context, PlaybackService.class));
            startingService = true;
        } catch (IllegalStateException | SecurityException error) {
            playbackForeground = false;
            message(tr(R.string.ui_android_did_not_allow_the_background_service_to));
        }
    }

    void disableBackground() {
        boolean startAfterDisabling = playWhenForeground;
        stopPlaybackNotification();
        if (startAfterDisabling) startPlayback();
        refreshNotification();
    }

    private void stopPlaybackNotification() {
        playbackForeground = false;
        playWhenForeground = false;
        if (foregroundService != null) {
            PlaybackService service = foregroundService;
            foregroundService = null;
            service.stopForeground(notifications.keepAfterPlayback() ? android.app.Service.STOP_FOREGROUND_DETACH
                    : android.app.Service.STOP_FOREGROUND_REMOVE);
            service.stopSelf();
            notifications.invalidate();
        }
    }

    void onForegroundReady(PlaybackService service) {
        startingService = false;
        foregroundService = service;
        if (!playbackForeground) {
            stopPlaybackNotification();
        } else if (playWhenForeground) {
            playWhenForeground = false;
            startPlayback();
        }
        refreshNotification();
    }

    void onForegroundStartDenied() {
        startingService = false;
        playbackError(tr(R.string.ui_android_did_not_allow_the_background_service_to));
    }

    void refreshNotification() {
        notifications.refresh(this, foregroundService);
    }

    void onForegroundDestroyed(PlaybackService service) {
        if (foregroundService != service) return;
        foregroundService = null;
        pausePlayback();
    }
}
