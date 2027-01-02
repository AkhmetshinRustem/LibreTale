package org.libretale.reader;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Account-scoped collections. Existing installations migrate each collection on first use. */
final class LibraryStore extends SQLiteOpenHelper {
    private final SharedPreferences legacy;
    private final Map<String, Object> metrics = new HashMap<>();
    private boolean metricsLoaded;
    private final Map<String, String> snapshots = new HashMap<>();
    private final ExecutorService writer = Executors.newSingleThreadExecutor();

    LibraryStore(Context context) {
        super(context, "library.db", null, 1);
        legacy = context.getSharedPreferences("reader", Context.MODE_PRIVATE);
        setWriteAheadLoggingEnabled(true);
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE shelf (scope TEXT PRIMARY KEY, entries TEXT NOT NULL)");
        db.execSQL("CREATE TABLE listening (key TEXT PRIMARY KEY, value NOT NULL)");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        throw new IllegalStateException("Missing library database migration");
    }

    JSONArray records(String scope) {
        String value = snapshots.get(scope);
        if (value == null) {
            try (Cursor cursor = getReadableDatabase().query("shelf", new String[]{"entries"},
                    "scope = ?", new String[]{scope}, null, null, null)) {
                if (cursor.moveToFirst()) value = cursor.getString(0);
            }
            if (value == null) {
                value = legacy.getString(scope, "[]");
                if (legacy.contains(scope)) write(scope, value, null);
            }
            snapshots.put(scope, value);
        }
        try { return new JSONArray(value); }
        catch (JSONException error) { return new JSONArray(); }
    }

    void update(String scope, String id, JSONObject item, int limit, java.util.function.Consumer<Boolean> persisted) {
        JSONArray before = records(scope);
        JSONArray after = new JSONArray();
        if (item != null) after.put(item);
        for (int i = 0; i < before.length() && after.length() < limit; i++) {
            JSONObject row = before.optJSONObject(i);
            if (row != null && !id.equals(row.optString("id"))) after.put(row);
        }
        String value = after.toString();
        snapshots.put(scope, value);
        write(scope, value, persisted);
    }

    void cacheShelf(String scope,JSONArray entries) {
        String value=entries.toString();
        if(value.equals(snapshots.get(scope)))return;
        snapshots.put(scope,value);
        write(scope,value,null);
    }

    private void loadMetrics() {
        if (metricsLoaded) return;
        Map<String, ?> saved = legacy.getAll();
        for (Map.Entry<String, ?> entry : saved.entrySet()) {
            String key = entry.getKey();
            Object value = entry.getValue();
            if (!(value instanceof String) && !(value instanceof Number)) continue;
            if (key.startsWith("listening/") || key.equals("seconds_listened")
                    || ((key.startsWith("position/") || key.startsWith("playback/"))
                    && (key.endsWith("/track") || key.endsWith("/position") || key.endsWith("/pausedAt")))) {
                metrics.put(key, value instanceof Number ? ((Number) value).longValue() : value);
            }
        }
        try (Cursor cursor = getReadableDatabase().query("listening", new String[]{"key", "value"},
                null, null, null, null, null)) {
            while (cursor.moveToNext()) metrics.put(cursor.getString(0),
                    cursor.getType(1) == Cursor.FIELD_TYPE_INTEGER ? cursor.getLong(1) : cursor.getString(1));
        }
        metricsLoaded = true;
    }

    long getLong(String key, long fallback) {
        loadMetrics();
        Object value = metrics.get(key);
        return value instanceof Number ? ((Number) value).longValue() : fallback;
    }

    Map<String, Object> metrics() {
        loadMetrics();
        return new HashMap<>(metrics);
    }

    void clearRadioMetrics() {
        loadMetrics();
        metrics.keySet().removeIf(key -> key.startsWith(MediaUsage.RADIO));
        writer.execute(() -> {
            try { getWritableDatabase().delete("listening","key LIKE ?",new String[]{MediaUsage.RADIO+"%"}); }
            catch (android.database.sqlite.SQLiteException error) {
                android.util.Log.w("LibreTale","Could not clear radio statistics");
            }
        });
    }

    void updateMetrics(Map<String, Object> values) {
        loadMetrics();
        metrics.putAll(values);
        writer.execute(() -> {
            try {
                SQLiteDatabase db = getWritableDatabase();
                db.beginTransaction();
                try {
                    for (Map.Entry<String, Object> entry : values.entrySet()) {
                        ContentValues row = new ContentValues();
                        row.put("key", entry.getKey());
                        Object value = entry.getValue();
                        if (value instanceof Number) row.put("value", ((Number) value).longValue());
                        else row.put("value", (String) value);
                        db.insertWithOnConflict("listening", null, row, SQLiteDatabase.CONFLICT_REPLACE);
                    }
                    db.setTransactionSuccessful();
                } finally {
                    db.endTransaction();
                }
            } catch (android.database.sqlite.SQLiteException error) {
                android.util.Log.w("LibreTale", "Could not persist listening history");
            }
        });
    }

    private void write(String scope, String value, java.util.function.Consumer<Boolean> persisted) {
        writer.execute(() -> {
            try {
                ContentValues row = new ContentValues();
                row.put("scope", scope);
                row.put("entries", value);
                boolean success = getWritableDatabase().insertWithOnConflict("shelf", null, row,
                        SQLiteDatabase.CONFLICT_REPLACE) != -1;
                if (persisted != null) persisted.accept(success);
            } catch (android.database.sqlite.SQLiteException error) {
                android.util.Log.w("LibreTale", "Could not persist library collection");
                if (persisted != null) persisted.accept(false);
            }
        });
    }
}
