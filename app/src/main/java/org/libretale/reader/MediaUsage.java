package org.libretale.reader;

import android.net.TrafficStats;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.io.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

/** Network workers only accumulate deltas. LibraryStore is accessed on the main thread. */
final class MediaUsage {
    static final String BOOK = "usage/book/", RADIO = "usage/radio/", TIME = RADIO+"time/",
            BYTES = RADIO+"bytes/", STATION = RADIO+"station/", SINCE = "usage/since";
    private static ReaderApplication app;
    private static Handler main;
    private static final AtomicLong bookBytes = new AtomicLong();
    private static final AtomicLong wifiBooks = new AtomicLong(), mobileBooks = new AtomicLong();
    static final String WIFI = "usage/wifi/", CELL = "usage/mobile/",
            RADIO_WIFI = RADIO+"wifi/", RADIO_CELL = RADIO+"mobile/";
    private static volatile int transport;
    private static long wifiRadio, mobileRadio;

    private static void network(android.net.NetworkCapabilities caps) {
        int next = caps == null ? 0 : caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) ? 1
                : caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) ? 2 : 0;
        synchronized (MediaUsage.class) {
            if (transport != next && connections > 0) sampleRadio();
            transport = next;
        }
    }
    private static long lastRx, lastBooks, radioBytes;
    private static int connections;
    private static boolean scheduled;
    private static long started = -1;
    private static String station;

    static void init(ReaderApplication application) {
        app = application;
        main = new Handler(Looper.getMainLooper());
        android.net.ConnectivityManager cm = app.getSystemService(android.net.ConnectivityManager.class);
        network(cm.getNetworkCapabilities(cm.getActiveNetwork()));
        cm.registerDefaultNetworkCallback(new android.net.ConnectivityManager.NetworkCallback() {
            @Override public void onCapabilitiesChanged(android.net.Network n,android.net.NetworkCapabilities caps) {
                network(caps);
            }
            @Override public void onLost(android.net.Network n) {
                network(cm.getNetworkCapabilities(cm.getActiveNetwork()));
            }
        });
        main.post(MediaUsage::flush);
    }

    private static synchronized void schedule() {
        if (scheduled) return;
        scheduled = true;
        main.postDelayed(() -> {
            synchronized (MediaUsage.class) { scheduled = false; }
            flush();
        },10_000);
    }

    static InputStream book(InputStream source) {
        return new FilterInputStream(source) {
            private void count(int size) {
                if (size <= 0) return;
                synchronized (MediaUsage.class) {
                    if (transport == 1) wifiBooks.addAndGet(size);
                    if (transport == 2) mobileBooks.addAndGet(size);
                    if (bookBytes.getAndAdd(size) == 0) schedule();
                }
            }
            @Override public int read() throws IOException {
                int value = in.read();
                if (value >= 0) count(1);
                return value;
            }
            @Override public int read(byte[] b) throws IOException { return read(b,0,b.length); }
            @Override public int read(byte[] b,int offset,int length) throws IOException {
                int n = in.read(b,offset,length);
                count(n);
                return n;
            }
        };
    }

    static long received() {
        try { return TrafficStats.getUidRxBytes(android.os.Process.myUid()); }
        catch (SecurityException unavailable) { return TrafficStats.UNSUPPORTED; }
    }

    // Count overlapping playback, directory requests and scans as one network interval.
    static synchronized void enterRadio() {
        if (connections++ == 0) {
            lastRx = received();
            lastBooks = bookBytes.get();
            schedule();
        }
    }

    static synchronized void leaveRadio() {
        if (--connections == 0) sampleRadio();
    }

    private static void sampleRadio() {
        long current = received();
        long books = bookBytes.get();
        if (lastRx >= 0 && current >= lastRx) {
            long delta = Math.max(0,current-lastRx-(books-lastBooks));
            radioBytes += delta;
            if (transport == 1) wifiRadio += delta;
            if (transport == 2) mobileRadio += delta;
        }
        lastRx = current;
        lastBooks = books;
    }

    static void listening(String name) {
        if (started >= 0 && Objects.equals(station,name)) return;
        if (started >= 0) flush();
        station = name;
        started = name == null ? -1 : SystemClock.elapsedRealtime();
        if (started >= 0) schedule();
    }

    static void flush() {
        LibraryStore store = app.libraryStore();
        Map<String,Object> update = new HashMap<>();
        LocalDate today = LocalDate.now();
        if (store.getLong(SINCE,Long.MIN_VALUE) == Long.MIN_VALUE) update.put(SINCE,today.toEpochDay());
        long bytes, radio;
        synchronized (MediaUsage.class) {
            if (connections > 0) sampleRadio();
            add(store,update,WIFI+today,wifiBooks.getAndSet(0));
            add(store,update,CELL+today,mobileBooks.getAndSet(0));
            add(store,update,RADIO_WIFI+today,wifiRadio);
            add(store,update,RADIO_CELL+today,mobileRadio);
            wifiRadio = mobileRadio = 0;
            bytes = bookBytes.getAndSet(0);
            lastBooks = 0;
            radio = radioBytes;
            radioBytes = 0;
            if (connections > 0 || started >= 0) schedule();
        }
        add(store,update,BOOK+today,bytes);
        add(store,update,BYTES+today,radio);
        if (started >= 0) {
            long now = SystemClock.elapsedRealtime();
            long duration = now-started;
            started = now;
            add(store,update,STATION+station,duration);
            Instant end = Instant.now(), cursor = end.minusMillis(duration);
            ZoneId zone = ZoneId.systemDefault();
            while (cursor.isBefore(end)) {
                LocalDate date = cursor.atZone(zone).toLocalDate();
                Instant next = date.plusDays(1).atStartOfDay(zone).toInstant();
                if (next.isAfter(end)) next = end;
                add(store,update,TIME+date,next.toEpochMilli()-cursor.toEpochMilli());
                cursor = next;
            }
        }
        if (!update.isEmpty()) store.updateMetrics(update);
    }

    private static void add(LibraryStore store,Map<String,Object> update,String key,long delta) {
        if (delta > 0) update.put(key,store.getLong(key,0)+delta);
    }

    static final class Snapshot {
        final LocalDate since;
        final Map<String,Long> totals = new HashMap<>();
        final List<ListeningHistory.RankedItem> stations = new ArrayList<>();
        final Map<String,?> data;
        Snapshot(Map<String,?> entries,LocalDate today) {
            data = entries;
            since = LocalDate.ofEpochDay(entries.get(SINCE) instanceof Long ? (long)entries.get(SINCE) : today.toEpochDay());
            String[] prefixes = {BOOK,TIME,BYTES,WIFI,CELL,RADIO_WIFI,RADIO_CELL};
            for (Map.Entry<String,?> e : entries.entrySet()) {
                if (!(e.getValue() instanceof Long)) continue;
                long n = (long)e.getValue();
                String key = e.getKey();
                if (key.startsWith(STATION) && n > 0)
                    stations.add(new ListeningHistory.RankedItem(key.substring(STATION.length()),n));
                else for (String prefix : prefixes)
                    if (key.startsWith(prefix)) totals.merge(prefix,n,Long::sum);
            }
            stations.sort(Comparator.comparingLong((ListeningHistory.RankedItem item) -> item.millis).reversed());
        }
        long sum(String prefix,LocalDate last,int days) {
            if (days == 0) return totals.getOrDefault(prefix,0L);
            long result = 0;
            for (int i=0;i<days;i++) {
                Object n = data.get(prefix+last.minusDays(i));
                if (n instanceof Long) result += (long)n;
            }
            return result;
        }
    }
}
