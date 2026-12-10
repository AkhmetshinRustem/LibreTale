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
import java.io.FileOutputStream;
import java.net.URL;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

final class PlaybackEngine {
    private final Context context;
    private final SharedPreferences preferences;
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

    private final ExecutorService audioWorker = Executors.newSingleThreadExecutor();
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
    String listeningAccount;
    int track;
    boolean prepared;
    private final AudioManager audioManager;
    private final AudioFocusRequest audioFocus;
    final MediaSession mediaSession;
    float speed = 1;
    long sleepDeadline;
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
        notifications = new PlaybackNotifications(context, preferences);
        history = new ListeningHistory(preferences);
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
                            && preferences.getBoolean("pause_on_call", true))) pausePlayback();
                }, handler).build();
        mediaSession = new MediaSession(context, context.getString(R.string.app_name));
        mediaSession.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { if (prepared && !player.isPlaying()) startPlayback(); }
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
            prepareStream(next, () -> next.setDataSource(selected.file.getAbsolutePath()), start, play);
            return;
        }
        audioLoad = audioWorker.submit(() -> {
            try {
                File file = File.createTempFile("audio-", ".tmp", context.getCacheDir());
                boolean queued = false;
                try {
                    try (FileOutputStream output = new FileOutputStream(file)) {
                        client.saveAudio(selected.url, selected.lkf, output);
                    }
                    queued = handler.post(() -> {
                        try (FileInputStream input = new FileInputStream(file)) {
                            if (player == next) prepareStream(next, () -> next.setDataSource(input.getFD()), start, play);
                        } catch (java.io.IOException error) {
                            if (player == next) playbackError(tr(R.string.ui_could_not_open_the_prepared_track));
                        } finally {
                            file.delete();
                        }
                    });
                } finally {
                    if (!queued) file.delete();
                }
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

    private interface AudioSource { void set() throws Exception; }

    private void prepareStream(MediaPlayer next, AudioSource source, int start, boolean play) {
        try {
            next.setAudioAttributes(speechAttributes());
            source.set();
            next.setOnPreparedListener(ready -> {
                if (player != ready) return;
                prepared = true;
                tracks.get(track).duration = Math.max(0, ready.getDuration());
                long totalDuration = trackDuration();
                String durationKey = catalogKey + "/duration";
                if (totalDuration > 0 && preferences.getLong(durationKey, 0) == 0) {
                    preferences.edit().putLong(durationKey, totalDuration).apply();
                }
                if (start > 0 && start < ready.getDuration() - 750) ready.seekTo(start);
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
                    playbackError(extra == MediaPlayer.MEDIA_ERROR_UNSUPPORTED || extra == MediaPlayer.MEDIA_ERROR_MALFORMED
                            ? tr(R.string.ui_android_could_not_recognize_the_audio_in_this)
                            : tr(R.string.ui_the_audio_stream_was_interrupted_or_unavailable_player) + extra + ".");
                }
                return true;
            });
            next.prepareAsync();
        } catch (Exception error) {
            playbackError(tr(R.string.ui_android_could_not_open_the_downloaded_track));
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
            prepare(preferences.getInt(bookKey + "/position", 0), true);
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
        player.start();
        listeningSince = android.os.SystemClock.elapsedRealtime();
        applySpeed();
        updatePlayer();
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
        recordListening(true);
        if (!prepared && player != null) release();
        if (prepared && player.isPlaying()) {
            player.pause();
            savePosition();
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
        track = index;
        preferences.edit().putInt(bookKey + "/track", track).putInt(bookKey + "/position", 0).apply();
        prepare(0, play);
    }

    void skip(int delta) {
        if (prepared) seek(player.getCurrentPosition() + delta);
    }

    void seek(int position) {
        if (!prepared) return;
        int duration = player.getDuration();
        if (duration <= 0) return;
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

    void savePosition() {
        if (prepared && bookKey != null) {
            preferences.edit().putInt(bookKey + "/track", track).putInt(bookKey + "/position", player.getCurrentPosition()).apply();
        }
    }

    void release() {
        release(false);
    }

    private void release(boolean keepForeground) {
        recordListening(true);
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
                message(tr(R.string.ui_the_sleep_timer_stopped_playback));
            }
            if (listeningSince >= 0 && android.os.SystemClock.elapsedRealtime() - listeningSince >= 10_000) {
                boolean playing = prepared && player.isPlaying();
                recordListening(!playing);
                savePosition();
            }
            handler.postDelayed(this, 1000);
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
