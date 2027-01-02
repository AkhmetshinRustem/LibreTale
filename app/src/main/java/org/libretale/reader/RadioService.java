package org.libretale.reader;

import android.app.*;
import android.content.*;
import android.media.*;
import android.os.*;
import static org.libretale.reader.AppLanguage.tr;

public final class RadioService extends Service {
    static String name = "", url = "", status = "";
    static Runnable changed;
    private static RadioService active;

    static void clear(Context context) {
        if (active != null) active.release();
        context.stopService(new Intent(context, RadioService.class));
        name = url = status = "";
    }
    private MediaPlayer player;
    private Intent last;
    private int startId;
    private int attempts;
    private String song = "";
    private boolean reported;
    private long liveSince;
    private void poll(MediaPlayer owner) {
        if (owner != player || !playing || !RadioExtras.prefs(this).getBoolean("metadata",true)) return;
        String address = last.getStringExtra("stream");
        RadioExtras.metadata.execute(() -> {
            String result;
            try { result = RadioExtras.readTitle(address); }
            catch (Exception unavailable) { result = ""; }
            String title = result;
            handler.post(() -> {
                if (owner != player || !playing || !RadioExtras.prefs(this).getBoolean("metadata",true)) return;
                if (!title.isEmpty() && !title.equals(song)) {
                    song = title;
                    RadioExtras.heard(this,name,title);
                    update(R.string.radio_live);
                }
                handler.postDelayed(() -> poll(owner),title.isEmpty()?90000:45000);
            });
        });
    }
    private boolean measuring, playing;
    private AudioManager audio;
    private AudioFocusRequest focus;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final BroadcastReceiver unplug = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { stopSelf(); }
    };

    @Override public void onCreate() {
        active = this;
        audio = getSystemService(AudioManager.class);
        IntentFilter filter = new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(unplug, filter, RECEIVER_NOT_EXPORTED);
        else registerReceiver(unplug, filter);
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel("radio", tr(R.string.radio), NotificationManager.IMPORTANCE_LOW));
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int id) {
        if (intent == null || !intent.hasExtra("url")) {
            stopSelf();
            return START_NOT_STICKY;
        }
        release();
        attempts = 0;
        reported = false;
        last = new Intent(intent);
        startId = id;
        if (!last.hasExtra("stream")) last.putExtra("stream",intent.getStringExtra("url"));
        return connect(last,id);
    }

    private int connect(Intent intent,int id) {
        liveSince = 0;
        song = "";
        name = intent.getStringExtra("name");
        url = intent.getStringExtra("url");
        try {
            update(R.string.radio_connect);
            PlaybackEngine book = PlaybackEngine.get(this);
            if (book.player != null) book.pausePlayback();
            AudioAttributes attrs = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
            focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attrs)
                    .setOnAudioFocusChangeListener(change -> {
                        if (change < 0 && player != null) stopSelf(id);
                    }).build();
            if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                stopSelf(id);
                return START_NOT_STICKY;
            }
            player = new MediaPlayer();
            player.setAudioAttributes(attrs);
            player.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK);
            player.setOnInfoListener((mp,what,extra) -> {
                if (mp == player && playing) {
                    if (what == MediaPlayer.MEDIA_INFO_BUFFERING_START) MediaUsage.listening(null);
                    if (what == MediaPlayer.MEDIA_INFO_BUFFERING_END) MediaUsage.listening(name);
                }
                return false;
            });
            player.setOnPreparedListener(mp -> {
                if (mp != player) return;
                handler.removeCallbacksAndMessages(null);
                try {
                    mp.start();
                    playing = true;
                    MediaUsage.listening(name);
                    RadioHistory.played(this,url);
                    RadioExtras.started(this,intent.getStringExtra("logoUuid"));
                    String uuid = intent.getStringExtra("stationuuid");
                    if (uuid != null && !reported) {
                        reported = true;
                        SharedPreferences browser = getSharedPreferences("radio_browser",MODE_PRIVATE);
                        new Thread(() -> {
                            if (browser.getBoolean(RadioBrowser.REPORT,false)) RadioBrowser.reportPlay(uuid);
                        },"radio-popularity").start();
                    }
                    liveSince = SystemClock.elapsedRealtime();
                    update(R.string.radio_live);
                    handler.postDelayed(() -> poll(mp),2000);
                } catch (RuntimeException error) { fail(); }
            });
            player.setOnErrorListener((mp, what, extra) -> {
                if (mp == player) fail();
                return true;
            });
            player.setOnCompletionListener(mp -> { if (mp == player) fail(); });
            MediaUsage.enterRadio();
            measuring = true;
            player.setDataSource(intent.getStringExtra("stream"));
            player.prepareAsync();
            handler.postDelayed(this::fail, 30000);
        } catch (Exception error) { fail(); }
        return START_NOT_STICKY;
    }

    private void update(int message) {
        status = message == R.string.radio_live && !song.isEmpty() ? song
                : message == R.string.reconnecting_radio ? tr(message,attempts,5) : tr(message);
        Intent open = new Intent(this, MainActivity.class).putExtra("showRadio",true).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent show = PendingIntent.getActivity(this, 7310, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stop = PendingIntent.getService(this, 1, new Intent(this, RadioService.class), PendingIntent.FLAG_IMMUTABLE);
        Notification notification = ReaderDesign.notification(this,"radio",R.drawable.ic_radio)
                .setCategory(Notification.CATEGORY_TRANSPORT).setSubText(tr(R.string.radio))
                .setContentTitle(name).setContentText(status).setContentIntent(show)
                .setStyle(new Notification.BigTextStyle().bigText(status))
                .addAction(new Notification.Action.Builder(null, tr(R.string.radio_stop), stop).build()).build();
        startForeground(7310, notification);
        if (changed != null) changed.run();
    }

    private void fail() {
        if (liveSince != 0 && SystemClock.elapsedRealtime()-liveSince > 60000) attempts = 0;
        if (last != null && RadioExtras.prefs(this).getBoolean("reconnect",true) && attempts < 5) {
            release();
            attempts++;
            update(R.string.reconnecting_radio);
            handler.postDelayed(() -> {
                if (last != null && !((AudioManager)getSystemService(AUDIO_SERVICE)).isMusicActive())
                    connect(last,startId);
                else stopSelf();
            },1000L << attempts);
            return;
        }
        status = tr(R.string.radio_failed);
        stopSelf();
    }

    private void release() {
        RadioExtras.stopped();
        handler.removeCallbacksAndMessages(null);
        if (player != null) player.release();
        playing = false;
        if (measuring) {
            MediaUsage.leaveRadio();
            MediaUsage.listening(null);
            measuring = false;
        }
        player = null;
        if (focus != null) audio.abandonAudioFocusRequest(focus);
        focus = null;
    }

    @Override public void onDestroy() {
        last = null;
        active = null;
        release();
        unregisterReceiver(unplug);
        url = "";
        if (!name.isEmpty() && !status.equals(tr(R.string.radio_failed))) {
            status = tr(R.string.radio_stopped);
        }
        if (changed != null) changed.run();
        super.onDestroy();
    }
}
