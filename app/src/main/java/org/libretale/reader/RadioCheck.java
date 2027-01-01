package org.libretale.reader;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.Handler;
import android.os.Looper;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;

final class RadioCheck {
    private static final Handler main = new Handler(Looper.getMainLooper());
    static Runnable listener;
    static volatile boolean running, cancelled;
    static volatile int checked, total, failures;
    private static volatile Set<String> failed;
    private static SharedPreferences prefs;
    private static volatile List<String> pending = Collections.emptyList();
    private static volatile long elapsedBefore, startedAt;
    private static volatile int baseline;
    static volatile long finishedAt;
    static volatile boolean offline;
    private static volatile Thread scanner;
    private static volatile Set<String> currentFailures = ConcurrentHashMap.newKeySet();

    static void init(Context context) {
        if (prefs != null) return;
        prefs = context.getSharedPreferences("radio_checks", Context.MODE_PRIVATE);
        failed = prefs.getStringSet("failed", Collections.emptySet());
        checked = prefs.getInt("checked",0);
        failures = prefs.getInt("failures",0);
        elapsedBefore = prefs.getLong("elapsed",0);
        baseline = prefs.getInt("baseline",checked);
        finishedAt = prefs.getLong("finished",0);
        offline = prefs.getBoolean("offline",false);
        total = prefs.getInt("total",checked);
        String queue = prefs.getString("queue","");
        if (!queue.isEmpty()) {
            pending = Arrays.asList(queue.split("\n"));
            total = pending.size();
            cancelled = checked < total;
            for (int i = 0; i < Math.min(checked,total); i++) {
                String url = pending.get(i);
                if (failed.contains(url)) currentFailures.add(url);
            }
        }
    }

    static boolean hidden() { return prefs.getBoolean("hide",false); }
    static void toggle() { prefs.edit().putBoolean("hide",!hidden()).apply(); }
    static boolean unavailable(String url) { return failed.contains(url); }
    static boolean paused() { return !running && cancelled && checked < total; }
    static int unavailableCount() { return failed.size(); }

    static long elapsed() {
        long start = startedAt;
        return elapsedBefore + (start == 0 ? 0 : Math.max(0,System.nanoTime() / 1000000 - start));
    }

    static long remainingMillis() {
        int measured = checked - baseline;
        long duration = elapsed();
        if (measured < 4 || duration < 1000) return -1;
        long average = Math.round((double)duration / measured * (total - checked));
        return checked >= total ? 0 : Math.max(average,hostEstimate);
    }

    static synchronized String nextUrl() {
        if (running) return currentUrl == null ? "" : currentUrl;
        int index = checked;
        return index < pending.size() ? pending.get(index) : "";
    }

    static synchronized Boolean resultFor(String url) {
        List<String> snapshot = pending;
        int index = snapshot.indexOf(url);
        if (index >= 0 && index < checked) return !currentFailures.contains(url);
        return failed.contains(url) ? Boolean.FALSE : null;
    }

    static synchronized List<String> results(boolean unavailable) {
        int limit = Math.min(checked,pending.size());
        List<String> matches = new ArrayList<>();
        for (int i = 0; i < limit; i++) {
            String url = pending.get(i);
            if (currentFailures.contains(url) == unavailable) matches.add(url);
        }
        return matches;
    }

    static boolean hasDetails() { return !pending.isEmpty(); }

    static void pause() {
        Thread thread = scanner;
        if (!running || thread == null) return;
        cancelled = true;
        thread.interrupt();
    }

    static void clear() throws InterruptedException {
        Thread thread = scanner;
        if (thread != null) {
            pause();
            thread.join();
        }
        prefs.edit().clear().apply();
        failed = Collections.emptySet();
        currentFailures = ConcurrentHashMap.newKeySet();
        pending = Collections.emptyList();
        checked = total = failures = baseline = 0;
        elapsedBefore = startedAt = finishedAt = 0;
        offline = cancelled = false;
        notifyScreen();
    }

    static void start(Context context, List<RadioCatalog.Station> stations) {
        if (running || stations.isEmpty()) return;
        List<String> urls = new ArrayList<>();
        for (RadioCatalog.Station station : stations) urls.add(station.values[4]);
        checked = failures = 0;
        elapsedBefore = finishedAt = baseline = 0;
        currentFailures = ConcurrentHashMap.newKeySet();
        total = urls.size();
        pending = urls;
        resume(context);
    }

    static void resume(Context context) {
        if (running || pending.isEmpty() || checked >= total) return;
        ConnectivityManager network = context.getApplicationContext().getSystemService(ConnectivityManager.class);
        running = true;
        cancelled = false;
        offline = false;
        hostEstimate = 0;
        hostLimited = false;
        currentLimit = limitReason = 0;
        startedAt = System.nanoTime() / 1000000;
        Context app = context.getApplicationContext();
        scanner = new Thread(() -> {
            MediaUsage.enterRadio();
            try { scan(app,network,pending); }
            finally { MediaUsage.leaveRadio(); }
        }, "RadioCheck");
        scanner.start();
    }

    private static void notifyScreen() {
        main.post(() -> { if (listener != null) listener.run(); });
    }

    private static boolean online(ConnectivityManager network) {
        NetworkCapabilities caps = network.getNetworkCapabilities(network.getActiveNetwork());
        offline = caps == null || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        return !offline;
    }

    private static SharedPreferences.Editor checkpoint(Set<String> results) {
        return prefs.edit().putStringSet("failed",new HashSet<>(results))
                .putInt("checked",checked).putInt("failures",failures).putInt("total",total)
                .putInt("baseline",baseline).putLong("elapsed",elapsed())
                .putLong("finished",finishedAt).putBoolean("offline",offline);
    }

    interface Transport {
        Future<Boolean> submit(String url,BlockingQueue<Future<Boolean>> queue);
    }

    private static final int PARALLEL = 100;
    private static final int MAX_ASYNC = 500;

    static volatile int currentLimit, limitReason;
    private static int capacityReason;

    private static int cap(int limit,int reason) {
        capacityReason = reason;
        return limit;
    }

    private static int capacity(Context app,ConnectivityManager network,boolean async) {
        android.app.ActivityManager manager = app.getSystemService(android.app.ActivityManager.class);
        android.app.ActivityManager.MemoryInfo memory = new android.app.ActivityManager.MemoryInfo();
        manager.getMemoryInfo(memory);
        android.os.PowerManager power = app.getSystemService(android.os.PowerManager.class);
        int heat = power.getCurrentThermalStatus();
        capacityReason = 0;
        if (memory.lowMemory) return cap(8,R.string.limit_memory);
        if (heat >= android.os.PowerManager.THERMAL_STATUS_SEVERE) return cap(8,R.string.limit_heat);
        if (power.isPowerSaveMode()) return cap(32,R.string.limit_power);
        if (heat >= android.os.PowerManager.THERMAL_STATUS_MODERATE) return cap(32,R.string.limit_heat);
        if (manager.isLowRamDevice()) return cap(32,R.string.limit_memory);
        if (!async) return cap(PARALLEL,R.string.limit_engine);
        long headroom = memory.availMem - memory.threshold;
        if (headroom < 256L*1024*1024) return cap(100,R.string.limit_memory);
        NetworkCapabilities caps = network.getNetworkCapabilities(network.getActiveNetwork());
        if (caps == null || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                || !(caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))) return cap(200,R.string.limit_network);
        if (heat >= android.os.PowerManager.THERMAL_STATUS_LIGHT) return cap(300,R.string.limit_heat);
        if (headroom < 768L*1024*1024 || memory.totalMem < 5L*1024*1024*1024)
            return cap(300,R.string.limit_memory);
        if (app.getSystemService(android.media.AudioManager.class).isMusicActive())
            return cap(300,R.string.limit_audio);
        return MAX_ASYNC;
    }

    private static final int PER_HOST = 3;
    // Reuse the same limit across rapid pause/resume cycles, including outstanding socket reads.
    private static final ThreadPoolExecutor pool = new ThreadPoolExecutor(PARALLEL,PARALLEL,
            10,TimeUnit.SECONDS,new LinkedBlockingQueue<>());
    static { pool.allowCoreThreadTimeOut(true); }
    private static volatile String currentUrl;
    static volatile int inFlight;
    static volatile boolean hostLimited;
    private static volatile long hostEstimate;

    private static final class Host {
        final Deque<String> waiting = new ArrayDeque<>();
        int active, samples;
        long totalMillis, order;

        long remaining() {
            int left = waiting.size() + active;
            if (left == 0 || samples < 6) return 0;
            return (totalMillis / samples) * ((left + PER_HOST - 1) / PER_HOST);
        }
    }

    // Keep the busiest hosts occupied while there are still many independent
    // streams to fill the other slots. Only mutate queue keys outside the heap.
    private static final class Ready {
        private long sequence;
        private final PriorityQueue<Host> hosts = new PriorityQueue<>(
                Comparator.<Host>comparingInt(h -> h.waiting.size()).reversed()
                        .thenComparingLong(h -> h.order));
        void offer(Host host) {
            if (host.waiting.isEmpty() || host.active >= PER_HOST) return;
            host.order = sequence++;
            hosts.add(host);
        }
        Host take() { return hosts.remove(); }
        boolean isEmpty() { return hosts.isEmpty(); }
    }

    private static final class Probe {
        final long started = System.nanoTime();
        final Host host;
        final String url;
        Probe(Host host,String url) {
            this.host = host;
            this.url = url;
        }
    }

    // Persist the reordered queue together with its completed prefix, never independently.
    private static void saveProgress(Set<String> results,List<String> urls) {
        checkpoint(results).putString("queue",String.join("\n",urls)).apply();
    }

    private static void scan(Context app,ConnectivityManager network, List<String> urls) {
        Set<String> results = new HashSet<>(failed);
        BlockingQueue<Future<Boolean>> completed = new LinkedBlockingQueue<>();
        CompletionService<Boolean> legacy = new ExecutorCompletionService<>(pool,completed);
        Map<Future<Boolean>,Probe> active = new LinkedHashMap<>();
        Map<String,Integer> positions = new HashMap<>();
        Map<String,Host> hosts = new LinkedHashMap<>();
        try {
            saveProgress(results,urls);
            Transport transport = null;
            boolean supportsHttpEngine = android.os.Build.VERSION.SDK_INT >= 34
                    || android.os.ext.SdkExtensions.getExtensionVersion(android.os.Build.VERSION_CODES.S) >= 7;
            if (supportsHttpEngine) {
                try { transport = RadioHttp.get(app); }
                catch (RuntimeException | LinkageError unavailable) { /* Use the bounded blocking pool. */ }
            }
            for (int i = checked; i < urls.size() && !cancelled; i++) {
                String url = urls.get(i);
                positions.put(url,i);
                String key = new URL(url).getHost().toLowerCase(Locale.ROOT);
                hosts.computeIfAbsent(key,k -> new Host()).waiting.add(url);
            }
            Ready ready = new Ready();
            for (Host host : hosts.values()) ready.offer(host);
            long lastEstimate = 0;
            long lastSave = System.nanoTime(), lastUi = 0, lastNetwork = 0;
            int limit = MAX_ASYNC, adaptive = MAX_ASYNC, sampled = 0, errors = 0;
            while (!cancelled && checked < urls.size()) {
                long now = System.nanoTime();
                if (lastNetwork == 0 || now - lastNetwork >= 500_000_000L) {
                    if (!online(network)) { cancelled = true; break; }
                    int ceiling = capacity(app,network,transport != null);
                    // Increase only after useful completions. Back off on a burst of failures.
                    if (sampled >= 20) {
                        adaptive = errors * 2 >= sampled ? Math.max(16,limit / 2)
                                : Math.min(MAX_ASYNC,adaptive + 50);
                        sampled = errors = 0;
                    }
                    limit = Math.min(adaptive,ceiling);
                    limitReason = adaptive < ceiling ? R.string.limit_errors : capacityReason;
                    currentLimit = limit;
                    lastNetwork = now;
                }
                while (!cancelled && active.size() < limit && !ready.isEmpty()) {
                    Host host = ready.take();
                    String url = host.waiting.removeFirst();
                    host.active++;
                    ready.offer(host);
                    Future<Boolean> task = transport == null ? legacy.submit(() -> available(url))
                            : transport.submit(url,completed);
                    active.put(task,new Probe(host,url));
                }
                if (cancelled) break;
                inFlight = active.size();
                hostLimited = ready.isEmpty() && active.size() < limit && total - checked > active.size();
                currentUrl = active.values().iterator().next().url;
                Future<Boolean> done = completed.take();
                Probe probe = active.remove(done);
                boolean ok = done.get();
                sampled++;
                if (!ok) errors++;
                if (cancelled || (!ok && !online(network))) { cancelled = true; break; }
                Host host = probe.host;
                host.active--;
                if (host.active == PER_HOST - 1) ready.offer(host);
                host.samples++;
                host.totalMillis += (System.nanoTime() - probe.started) / 1_000_000L;
                String url = probe.url;
                if (ok) results.remove(url);
                else results.add(url);
                // A slow stream must not delay other results or leave gaps after a restart.
                int index = positions.remove(url);
                synchronized (RadioCheck.class) {
                    if (index != checked) {
                        positions.put(urls.get(checked),index);
                        Collections.swap(urls,checked,index);
                    }
                    if (!ok) {
                        currentFailures.add(url);
                        failures++;
                    }
                    checked++;
                }
                now = System.nanoTime();
                if (lastEstimate == 0 || now - lastEstimate >= 1_000_000_000L) {
                    long longest = 0;
                    for (Host h : hosts.values()) longest = Math.max(longest,h.remaining());
                    hostEstimate = longest;
                    lastEstimate = now;
                }
                if (now - lastSave >= 15_000_000_000L) {
                    saveProgress(results,urls);
                    lastSave = now;
                }
                if (lastUi == 0 || now - lastUi >= 250_000_000L) {
                    notifyScreen();
                    lastUi = now;
                }
            }
        } catch (Exception error) {
            cancelled = true;
        } finally {
            for (Future<Boolean> task : active.keySet()) task.cancel(true);
            currentUrl = null;
            inFlight = 0;
            hostLimited = false;
            failed = results;
            elapsedBefore = elapsed();
            startedAt = 0;
            if (checked >= total) {
                finishedAt = System.currentTimeMillis();
                cancelled = false;
            }
            saveProgress(results,urls);
            scanner = null;
            running = false;
            notifyScreen();
        }
    }

    static boolean validResponse(String type,byte[] buffer,int length) {
        if (length <= 0 || (type != null && type.toLowerCase(Locale.ROOT).contains("html"))) return false;
        String prefix = new String(buffer,0,length,java.nio.charset.StandardCharsets.US_ASCII).trim();
        if (prefix.startsWith("<") || prefix.startsWith("{")) return false;
        return type == null || !type.startsWith("text/") || prefix.startsWith("#EXTM3U");
    }

    static boolean available(String address) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection)new URL(address).openConnection();
            connection.setConnectTimeout(6000);
            connection.setReadTimeout(7000);
            connection.setUseCaches(false);
            connection.setRequestProperty("User-Agent","LibreTale/" + BuildConfig.VERSION_NAME);
            int code = connection.getResponseCode();
            if (code < 200 || code >= 300) return false;
            String type = connection.getContentType();
            if (type != null && type.toLowerCase(Locale.ROOT).contains("html")) return false;
            try (InputStream input = connection.getInputStream()) {
                byte[] buffer = new byte[512];
                int length = input.read(buffer);
                return validResponse(type,buffer,length);
            }
        } catch (IOException | RuntimeException error) {
            return false;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }
}
