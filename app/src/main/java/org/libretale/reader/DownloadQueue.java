package org.libretale.reader;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.MediaMetadataRetriever;
import android.os.Handler;
import android.os.Looper;
import org.json.JSONArray;
import org.json.JSONObject;
import org.libretale.reader.PlaybackEngine.Track;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class DownloadQueue {
    interface Listener {
        void completed(Job job, boolean success);
    }

    static final class Job {
        final String shelf;
        final String id;
        final String title;
        final JSONObject book;
        final List<Track> tracks;
        final BookFacts facts;
        final Daisy client;

        Job(String shelf, String id, String title, JSONObject book, List<Track> tracks, BookFacts facts, Daisy client) {
            this.shelf = shelf;
            this.id = id;
            this.title = title;
            this.book = book;
            this.tracks = new ArrayList<>(tracks);
            this.facts = facts;
            this.client = client;
        }
    }

    private final File files;
    private final SharedPreferences preferences;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ArrayDeque<Job> waiting = new ArrayDeque<>();
    private Listener listener;
    private DownloadState active;

    DownloadQueue(Context context) {
        files = context.getFilesDir();
        preferences = context.getSharedPreferences("reader", Context.MODE_PRIVATE);
    }

    void attach(Listener listener) { this.listener = listener; }
    void detach(Listener listener) { if (this.listener == listener) this.listener = null; }
    DownloadState active() { return active; }

    boolean isActive(String shelf, String id) {
        return active != null && active.shelfKey.equals(shelf) && active.bookId.equals(id);
    }

    List<Job> waiting(String shelf) {
        ArrayList<Job> jobs = new ArrayList<>();
        for (Job job : waiting) if (job.shelf.equals(shelf)) jobs.add(job);
        return jobs;
    }

    boolean hasJobs(String shelf) {
        return (active != null && active.shelfKey.equals(shelf)) || !waiting(shelf).isEmpty();
    }

    Job findWaiting(String shelf, String id) {
        for (Job job : waiting) if (job.shelf.equals(shelf) && job.id.equals(id)) return job;
        return null;
    }

    boolean remove(Job job) { return waiting.remove(job); }

    boolean enqueue(Job job) {
        if (isActive(job.shelf, job.id) || findWaiting(job.shelf, job.id) != null) return false;
        waiting.addLast(job);
        startNext();
        return true;
    }

    private void startNext() {
        if (active != null || waiting.isEmpty()) return;
        Job job = waiting.removeFirst();
        DownloadState progress = new DownloadState(job.shelf, job.id, job.title, job.facts.bytes, job.tracks.size());
        active = progress;
        worker.execute(() -> download(job, progress));
    }

    private void download(Job job, DownloadState progress) {
        String folder = UUID.randomUUID().toString();
        File directory = new File(files, "audio-" + folder);
        try {
            if (!directory.mkdir()) throw new IOException("Could not create download directory");
            JSONArray lengths = new JSONArray();
            JSONArray names = new JSONArray();
            for (int i = 0; i < job.tracks.size(); i++) {
                Track track = job.tracks.get(i);
                File destination = new File(directory, i + ".audio");
                try (FileOutputStream output = new FileOutputStream(destination)) {
                    job.client.saveAudio(track.url, track.lkf, progress.count(output));
                }
                lengths.put(audioDuration(destination));
                names.put(track.name);
                progress.completedTracks = i + 1;
            }
            job.book.put("directory", folder).put("tracks", job.tracks.size()).put("durations", lengths)
                    .put("durationMillis", job.facts.duration).put("names", names).put("bytes", progress.written);
            handler.post(() -> finish(job, directory));
        } catch (Exception error) {
            purge(directory);
            handler.post(() -> finish(job, null));
        }
    }

    private void finish(Job job, File directory) {
        boolean success = directory != null;
        if (success) {
            try { save(job); }
            catch (Exception error) {
                success = false;
                worker.execute(() -> purge(directory));
            }
        }
        active = null;
        startNext();
        if (listener != null) listener.completed(job, success);
    }

    private void save(Job job) throws Exception {
        String suffix = job.shelf.substring("downloads".length());
        if (contains("added" + suffix, job.id)) job.book.put("added", true);
        else if (contains("removed" + suffix, job.id)) job.book.put("added", false);
        JSONArray previous = records(job.shelf);
        JSONArray next = new JSONArray().put(job.book);
        for (int i = 0; i < previous.length(); i++) {
            JSONObject item = previous.optJSONObject(i);
            if (item != null && !job.id.equals(item.optString("id"))) next.put(item);
        }
        if (!preferences.edit().putString(job.shelf, next.toString()).commit()) {
            throw new IOException("Could not save download");
        }
    }

    private JSONArray records(String key) throws org.json.JSONException {
        return new JSONArray(preferences.getString(key, "[]"));
    }

    private boolean contains(String key, String id) throws org.json.JSONException {
        JSONArray items = records(key);
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item != null && id.equals(item.optString("id"))) return true;
        }
        return false;
    }

    static int audioDuration(File file) {
        try (MediaMetadataRetriever retriever = new MediaMetadataRetriever()) {
            retriever.setDataSource(file.getAbsolutePath());
            return Math.max(0, Integer.parseInt(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)));
        } catch (Exception ignored) {
            return 0;
        }
    }

    static void purge(File directory) {
        File[] files = directory.listFiles();
        if (files != null) for (File file : files) file.delete();
        directory.delete();
    }
}
