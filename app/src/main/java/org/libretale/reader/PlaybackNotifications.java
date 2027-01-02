package org.libretale.reader;

import static org.libretale.reader.AppLanguage.tr;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.view.View;
import android.widget.RemoteViews;
import org.json.JSONObject;

final class PlaybackNotifications {
    static final int ID = 1;
    static final String PREFERENCE = "playback_notification";
    static final String RESUME_BOOK = "org.libretale.reader.RESUME_BOOK";
    static final String HIDE = "org.libretale.reader.HIDE_NOTIFICATION";
    static final String TOGGLE = "org.libretale.reader.TOGGLE_AUDIO";
    static final String FORWARD = "org.libretale.reader.FORWARD_AUDIO";
    private static final String CHANNEL = "book_playback";
    private static final String RESUME_TOKEN = "notification_resume_token";

    private final Context context;
    private final SharedPreferences preferences;
    private final NotificationManager manager;
    private boolean hidden;
    private String lastState;

    PlaybackNotifications(Context context, SharedPreferences preferences) {
        this.context = context;
        this.preferences = preferences;
        manager = context.getSystemService(NotificationManager.class);
    }

    void hide() { hidden = true; }
    void restoreVisibility() { hidden = false; invalidate(); }
    void invalidate() { lastState = null; }

    private String selectionKey() {
        return "notification_book/" + preferences.getString("address", "") + "/" + preferences.getString("name", "");
    }

    JSONObject selection() {
        try { return new JSONObject(preferences.getString(selectionKey(), "{}")); }
        catch (org.json.JSONException ignored) { return new JSONObject(); }
    }

    void select(JSONObject book) {
        if (book == null) preferences.edit().remove(selectionKey()).apply();
        else preferences.edit().putString(selectionKey(), book.toString()).apply();
    }

    void refresh(PlaybackEngine playback, PlaybackService service) {
        JSONObject book = selection();
        boolean playing = playback.prepared && playback.player.isPlaying();
        String state = (service != null) + "/" + visible() + "/" + playing + "/" + (playback.tracks != null)
                + "/" + playback.track + "/" + preferences.getInt("theme",-1)
                + "/" + AppLanguage.locale().toLanguageTag()
                + "/" + preferences.getInt("jump_forward", 30) + "/" + book;
        if (state.equals(lastState)) return;
        lastState = state;
        if (service != null || keepAfterPlayback()) {
            manager.notify(ID, build(playback, book, service != null));
        } else {
            manager.cancel(ID);
        }
    }

    private boolean visible() {
        return !hidden && preferences.getBoolean(PREFERENCE, true);
    }

    boolean keepAfterPlayback() {
        return visible() && !selection().optString("id").isEmpty()
                && (android.os.Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                == android.content.pm.PackageManager.PERMISSION_GRANTED);
    }

    Notification foreground(PlaybackEngine playback) {
        return build(playback, selection(), true);
    }

    private Notification build(PlaybackEngine playback, JSONObject book, boolean foreground) {
        manager.createNotificationChannel(new NotificationChannel(CHANNEL, tr(R.string.book_playback_channel),
                NotificationManager.IMPORTANCE_LOW));
        boolean active = playback.tracks != null;
        boolean playing = playback.prepared && playback.player.isPlaying();
        boolean details = visible();
        String title = active ? playback.bookTitle : book.optString("title");
        String author = active ? playback.author : book.optString("author");
        int separator = title.indexOf(" - ");
        if (separator > 0) {
            if (author.isEmpty()) author = title.substring(0, separator);
            title = title.substring(separator + 3);
        }
        String narrator = active ? playback.narrator : book.optString("narrator");
        String suffix = " (" + narrator + ")";
        if (!narrator.isEmpty() && title.endsWith(suffix)) title = title.substring(0, title.length() - suffix.length());
        String byline = author.isEmpty() ? tr(R.string.ui_unknown_author) : author;
        Notification.Builder builder = ReaderDesign.notification(context,CHANNEL,R.drawable.ic_notification_reading)
                .setCategory(Notification.CATEGORY_TRANSPORT)
                .setContentTitle(details && !title.isEmpty() ? title : context.getString(R.string.app_name))
                .setContentText(details ? byline : tr(R.string.ui_background_playback))
                .setContentIntent(open(null))
                .setVisibility(details ? Notification.VISIBILITY_PRIVATE : Notification.VISIBILITY_SECRET);
        if (details && active && playback.tracks.size()>0)
            builder.setSubText(tr(R.string.ui_track_2)+(playback.track+1)+tr(R.string.ui_of)+playback.tracks.size());
        if (foreground) builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        if (details && !title.isEmpty()) {
            builder.setStyle(new Notification.DecoratedCustomViewStyle())
                    .setCustomContentView(card(title, byline, narrator, active, playing, false))
                    .setCustomBigContentView(card(title, byline, narrator, active, playing, true));
            builder.setDeleteIntent(receiver(HIDE));
        }
        return builder.build();
    }

    private RemoteViews card(String title, String byline, String narrator,
                             boolean active, boolean playing, boolean expanded) {
        RemoteViews views = new RemoteViews(context.getPackageName(),
                expanded ? R.layout.playback_notification_expanded : R.layout.playback_notification);
        views.setTextViewText(R.id.notification_title, title);
        control(views, R.id.notification_play, playing ? R.drawable.ic_pause : R.drawable.ic_play,
                playing ? tr(R.string.ui_pause) : tr(R.string.ui_play), active ? receiver(TOGGLE) : open(RESUME_BOOK));
        if (expanded) {
            String description = byline;
            if (!narrator.isEmpty()) description += "\n" + tr(R.string.ui_narrator) + narrator;
            views.setTextViewText(R.id.notification_byline, description);
            views.setOnClickPendingIntent(R.id.notification_details, open(null));
            views.setViewVisibility(R.id.notification_forward, active ? View.VISIBLE : View.GONE);
            control(views, R.id.notification_forward, R.drawable.ic_forward,
                    tr(R.string.ui_forward) + preferences.getInt("jump_forward", 30) + tr(R.string.ui_sec), receiver(FORWARD));
            control(views, R.id.notification_hide, R.drawable.ic_shelf_close, tr(R.string.ui_hide), receiver(HIDE));
        }
        return views;
    }

    private void control(RemoteViews views, int id, int icon, String label, PendingIntent intent) {
        views.setImageViewResource(id, icon);
        views.setContentDescription(id, label);
        views.setOnClickPendingIntent(id, intent);
    }

    private PendingIntent receiver(String action) {
        return PendingIntent.getBroadcast(context, 0, new Intent(context, PlaybackNotificationReceiver.class).setAction(action),
                PendingIntent.FLAG_IMMUTABLE);
    }

    private PendingIntent open(String action) {
        Intent intent = new Intent(context, MainActivity.class).setAction(action)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (RESUME_BOOK.equals(action)) {
            String token = preferences.getString(RESUME_TOKEN, "");
            if (token.isEmpty()) {
                token = java.util.UUID.randomUUID().toString();
                preferences.edit().putString(RESUME_TOKEN, token).apply();
            }
            intent.putExtra(RESUME_TOKEN, token);
        }
        return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE);
    }

    boolean shouldResume(Intent intent) {
        String token = preferences.getString(RESUME_TOKEN, "");
        return intent != null && RESUME_BOOK.equals(intent.getAction()) && !token.isEmpty()
                && token.equals(intent.getStringExtra(RESUME_TOKEN));
    }
}
