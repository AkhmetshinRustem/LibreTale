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
        final String folder;
        volatile boolean paused;

        Job(String shelf, String id, String title, JSONObject book, List<Track> tracks, BookFacts facts, Daisy client) {
            this(shelf, id, title, book, tracks, facts, client, UUID.randomUUID().toString());
        }

        private Job(String shelf, String id, String title, JSONObject book, List<Track> tracks,
                    BookFacts facts, Daisy client, String folder) {
            this.folder = folder;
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
    private final Context context;
    private final SharedPreferences preferences;
    private final LibraryStore store;
    private Daisy connectedClient;
    private String connectedShelf;
    private boolean online;
    private Job running;
    private volatile Thread downloadingThread;
    private final java.util.Set<Job> failed = new java.util.HashSet<>();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ArrayDeque<Job> waiting = new ArrayDeque<>();
    private Listener listener;
    private DownloadState active;

    DownloadQueue(Context context) {
        this.context = context;
        files = context.getFilesDir();
        preferences = context.getSharedPreferences("reader", Context.MODE_PRIVATE);
        store = ((ReaderApplication) context).libraryStore();
        restore();
        android.net.ConnectivityManager network = context.getSystemService(android.net.ConnectivityManager.class);
        if (network != null) network.registerDefaultNetworkCallback(new android.net.ConnectivityManager.NetworkCallback() {
            @Override public void onAvailable(android.net.Network current) { handler.post(() -> networkChanged(true)); }
            @Override public void onLost(android.net.Network old) {
                handler.post(() -> networkChanged(network.getActiveNetwork() != null));
            }
        });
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

    void connect(String shelf, Daisy client) {
        connectedShelf = shelf;
        connectedClient = client;
        online = true;
        failed.removeIf(job -> job.shelf.equals(shelf));
        startNext();
    }

    void networkChanged(boolean available) {
        if (online == available) return;
        online = available;
        if (available) {
            failed.clear();
            startNext();
        }
    }

    void retry(Job job) {
        job.paused = false;
        failed.remove(job);
        persist();
        startNext();
    }

    void pause() {
        if (running == null) return;
        running.paused = true;
        persist();
        Thread thread = downloadingThread;
        if (thread != null) thread.interrupt();
    }

    boolean remove(Job job) {
        if (!waiting.remove(job)) return false;
        failed.remove(job);
        persist();
        worker.execute(() -> purge(new File(files, "audio-" + job.folder)));
        return true;
    }

    private void restore() {
        try {
            JSONArray jobs = new JSONArray(preferences.getString("download_queue", "[]"));
            for (int i = 0; i < jobs.length(); i++) {
                JSONObject row = jobs.optJSONObject(i);
                if (row == null) continue;
                String folder = row.optString("folder");
                String shelf = row.optString("shelf");
                String id = row.optString("id");
                JSONObject book = row.optJSONObject("book");
                if (!folder.matches("[0-9a-f-]{36}") || !shelf.startsWith("downloads/")
                        || id.isEmpty() || book == null || contains(shelf, id)) continue;
                Job job = new Job(shelf, id, row.optString("title"), book, java.util.Collections.emptyList(),
                        new BookFacts(row.optLong("duration"), row.optLong("bytes")), null, folder);
                job.paused = row.optBoolean("paused");
                waiting.add(job);
            }
        } catch (org.json.JSONException ignored) { }
    }

    private void persist() {
        JSONArray jobs = new JSONArray();
        if (running != null) jobs.put(describe(running));
        for (Job job : waiting) jobs.put(describe(job));
        preferences.edit().putString("download_queue", jobs.toString()).apply();
    }

    private static JSONObject describe(Job job) {
        try {
            return new JSONObject().put("shelf", job.shelf).put("id", job.id).put("title", job.title)
                    .put("book", job.book).put("folder", job.folder).put("duration", job.facts.duration)
                    .put("bytes", job.facts.bytes).put("paused", job.paused);
        } catch (org.json.JSONException error) {
            throw new IllegalStateException(error);
        }
    }

    boolean enqueue(Job job) {
        if (isActive(job.shelf, job.id) || findWaiting(job.shelf, job.id) != null) return false;
        waiting.addLast(job);
        persist();
        startNext();
        return true;
    }

    private void startNext() {
        if (!online || active != null || connectedClient == null) return;
        Job next = null;
        for (Job candidate : waiting) {
            if (candidate.shelf.equals(connectedShelf) && !candidate.paused && !failed.contains(candidate)) {
                next = candidate;
                break;
            }
        }
        if (next == null) return;
        Job job = next;
        waiting.remove(job);
        running = job;
        persist();
        Daisy client = connectedClient;
        DownloadState progress = new DownloadState(job.shelf, job.id, job.title, job.facts.bytes, job.tracks.size());
        active = progress;
        try { context.startForegroundService(new android.content.Intent(context, DownloadService.class)); }
        catch (IllegalStateException | SecurityException ignored) { }
        worker.execute(() -> download(job, progress, client));
    }

    private void download(Job job, DownloadState progress, Daisy client) {
        File directory = new File(files, "audio-" + job.folder);
        downloadingThread = Thread.currentThread();
        try {
            if (job.paused) throw new InterruptedException();
            List<Track> tracks = job.client == client && !job.tracks.isEmpty() && !directory.exists()
                    ? job.tracks : MainActivity.loadTracks(client, job.id, false,preferences);
            progress.tracks = tracks.size();
            StringBuilder manifest = new StringBuilder();
            for (Track track : tracks) {
                manifest.append(track.url.getHost()).append('/').append(track.url.getPath()).append('|')
                        .append(track.bytes).append('|').append(track.lkf).append('\n');
            }
            File index = new File(directory, "tracks.txt");
            if (directory.exists() && (!index.isFile() || !manifest.toString().equals(
                    new String(java.nio.file.Files.readAllBytes(index.toPath()), java.nio.charset.StandardCharsets.UTF_8)))) {
                purge(directory);
            }
            if (!directory.isDirectory() && !directory.mkdir()) throw new IOException("Could not create download directory");
            if (!index.isFile()) {
                android.util.AtomicFile indexFile = new android.util.AtomicFile(index);
                FileOutputStream output = indexFile.startWrite();
                try {
                    output.write(manifest.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    indexFile.finishWrite(output);
                } catch (IOException error) {
                    indexFile.failWrite(output);
                    throw error;
                }
            }
            JSONArray lengths = new JSONArray();
            long totalDuration=0;
            boolean allDurations=true;
            JSONArray names = new JSONArray();
            for (int i = 0; i < tracks.size(); i++) {
                if (job.paused) throw new InterruptedException();
                Track track = tracks.get(i);
                File destination = new File(directory, i + ".audio");
                if (!destination.isFile() || destination.length() == 0) {
                    File partial = new File(directory, i + ".part");
                    long completedBytes = progress.written;
                    if (track.bytes > 0 && track.bytes > directory.getUsableSpace()) {
                        throw new IOException("Not enough space for the next fragment");
                    }
                    for (int attempt = 0; ; attempt++) {
                        progress.written = completedBytes;
                        try (FileOutputStream output = new FileOutputStream(partial)) {
                            client.saveAudio(track.url, track.lkf, progress.count(output));
                            break;
                        } catch (java.net.SocketTimeoutException timeout) {
                            if (attempt == 1) throw timeout;
                        }
                    }
                    if (!partial.renameTo(destination)) throw new IOException("Could not save completed fragment");
                } else {
                    progress.written += destination.length();
                    progress.reusedBytes += destination.length();
                }
                int length=audioDuration(destination);
                lengths.put(length);
                if(length>0)totalDuration+=length;
                else allDurations=false;
                names.put(track.name);
                progress.completedTracks = i + 1;
            }
            JSONObject complete = new JSONObject(job.book.toString());
            long measured=allDurations && totalDuration>0 ? totalDuration : job.facts.duration;
            complete.put("directory", job.folder).put("tracks", tracks.size()).put("durations", lengths)
                    .put("durationMillis", measured).put("names", names).put("bytes", progress.written);
            String key="downloadFacts/"+job.folder+"/";
            preferences.edit().putLong(key+"stamp",directory.lastModified())
                    .putLong(key+"duration",measured).putLong(key+"bytes",progress.written).apply();
            handler.post(() -> save(job, complete));
        } catch (Exception error) {
            handler.post(() -> finish(job, false));
        } finally {
            downloadingThread = null;
            Thread.interrupted();
        }
    }

    private void finish(Job job, boolean success) {
        active = null;
        running = null;
        if (!success) {
            if (!job.paused) failed.add(job);
            waiting.addLast(job);
        }
        persist();
        startNext();
        if (listener != null) listener.completed(job, success);
    }

    private void save(Job job, JSONObject complete) {
        try {
            String suffix = job.shelf.substring("downloads".length());
            if (contains("added" + suffix, job.id)) complete.put("added", true);
            else if (contains("removed" + suffix, job.id)) complete.put("added", false);
            store.update(job.shelf, job.id, complete, Integer.MAX_VALUE,
                    success -> handler.post(() -> finish(job, success)));
        } catch (org.json.JSONException error) {
            finish(job, false);
        }
    }

    private boolean contains(String key, String id) throws org.json.JSONException {
        JSONArray items = store.records(key);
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

    static void forgetMeasurements(SharedPreferences prefs,String folder) {
        String key="downloadFacts/"+folder+"/";
        prefs.edit().remove(key+"stamp").remove(key+"bytes").remove(key+"duration")
                .remove(key+"diskStamp").remove(key+"diskBytes").apply();
    }

    static void purge(File directory) {
        File[] files = directory.listFiles();
        if (files != null) for (File file : files) file.delete();
        directory.delete();
    }
}
