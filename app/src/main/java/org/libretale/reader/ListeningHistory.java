package org.libretale.reader;

import java.util.HashMap;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

final class ListeningHistory {
    private static final String TOTAL = "listening/total";
    private static final String DAY = "listening/day/";
    private static final String BOOK = "listening/book/";
    private static final String TITLE = "listening/title/";
    private static final String AUTHOR = "listening/author/";
    private static final String NARRATOR = "listening/narrator/";
    private static final String ACCOUNT = "listening/account/";
    private static final String SPEED_TIME = "listening/speed/time/";
    private static final String SPEED_WEIGHTED = "listening/speed/weighted/";

    private final LibraryStore store;

    ListeningHistory(LibraryStore store) {
        this.store = store;
    }

    void add(String account, String book, String title, String author, String narrator,
             long millis, float speed, Instant end, ZoneId zone) {
        if (millis <= 0) return;
        long total = store.getLong(TOTAL, Math.max(0, store.getLong("seconds_listened", 0)) * 1000L);
        Map<String, Object> update = new HashMap<>();
        update.put(TOTAL, total + millis);
        String speedTime = SPEED_TIME + account;
        String speedWeighted = SPEED_WEIGHTED + account;
        update.put(speedTime, store.getLong(speedTime, 0) + millis);
        long weighted = Math.round(millis * (double) speed * 1000);
        update.put(speedWeighted, store.getLong(speedWeighted, 0) + weighted);
        if (book != null && title != null) {
            update.put(BOOK + book, store.getLong(BOOK + book, 0) + millis);
            update.put(TITLE + book, title);
            update.put(ACCOUNT + book, account);
            if (author != null && !author.trim().isEmpty()) update.put(AUTHOR + book, author.trim());
            if (narrator != null && !narrator.trim().isEmpty()) update.put(NARRATOR + book, narrator.trim());
        }
        Instant start = end.minusMillis(millis);
        while (start.isBefore(end)) {
            LocalDate date = start.atZone(zone).toLocalDate();
            Instant nextMidnight = date.plusDays(1).atStartOfDay(zone).toInstant();
            Instant until = nextMidnight.isBefore(end) ? nextMidnight : end;
            long part = until.toEpochMilli() - start.toEpochMilli();
            String key = DAY + date;
            update.put(key, store.getLong(key, 0) + part);
            start = until;
        }
        store.updateMetrics(update);
    }

    Snapshot snapshot(LocalDate today, String account) {
        Map<String, ?> values = store.metrics();
        long legacy = Math.max(0, store.getLong("seconds_listened", 0)) * 1000L;
        long total = values.get(TOTAL) instanceof Long ? (Long) values.get(TOTAL) : legacy;
        TreeMap<LocalDate, Long> days = new TreeMap<>();
        ArrayList<RankedItem> books = new ArrayList<>();
        TreeMap<String, Long> authors = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        TreeMap<String, Long> narrators = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (Map.Entry<String, ?> entry : values.entrySet()) {
            String key = entry.getKey();
            if (!(entry.getValue() instanceof Long) || (Long) entry.getValue() <= 0) continue;
            long duration = (Long) entry.getValue();
            if (key.startsWith(DAY)) {
                days.put(LocalDate.parse(key.substring(DAY.length())), duration);
            } else if (key.startsWith(BOOK)) {
                String book = key.substring(BOOK.length());
                Object title = values.get(TITLE + book);
                if (title instanceof String) books.add(new RankedItem((String) title, duration));
                if (account.equals(values.get(ACCOUNT + book))) {
                    addCredit(authors, values.get(AUTHOR + book), duration);
                    addCredit(narrators, values.get(NARRATOR + book), duration);
                }
            }
        }
        sortRanking(books);
        long speedTime = store.getLong(SPEED_TIME + account, 0);
        long weighted = store.getLong(SPEED_WEIGHTED + account, 0);
        double averageSpeed = speedTime > 0 ? weighted / (1000.0 * speedTime) : 0;
        return new Snapshot(today, total, days, books, ranking(authors), ranking(narrators), averageSpeed);
    }

    private static void addCredit(Map<String, Long> totals, Object credit, long duration) {
        if (credit instanceof String && !((String) credit).isEmpty()) {
            totals.merge((String) credit, duration, Long::sum);
        }
    }

    private static List<RankedItem> ranking(Map<String, Long> totals) {
        ArrayList<RankedItem> items = new ArrayList<>();
        totals.forEach((name, duration) -> items.add(new RankedItem(name, duration)));
        sortRanking(items);
        return items;
    }

    private static void sortRanking(List<RankedItem> items) {
        items.sort(Comparator.comparingLong((RankedItem item) -> item.millis).reversed()
                .thenComparing(item -> item.label));
    }

    static final class RankedItem {
        final String label;
        final long millis;

        RankedItem(String label, long millis) {
            this.label = label;
            this.millis = millis;
        }
    }

    static final class Snapshot {
        final LocalDate today;
        final long total;
        final List<RankedItem> books;
        final List<RankedItem> authors;
        final List<RankedItem> narrators;
        final double averageSpeed;
        final Map<LocalDate, Long> days;
        final int streak;
        final int bestStreak;
        final LocalDate busiestDay;

        private Snapshot(LocalDate today, long total, TreeMap<LocalDate, Long> days, List<RankedItem> books,
                         List<RankedItem> authors, List<RankedItem> narrators, double averageSpeed) {
            this.today = today;
            this.total = total;
            this.days = days;
            this.books = books;
            this.authors = authors;
            this.narrators = narrators;
            this.averageSpeed = averageSpeed;
            LocalDate previous = null;
            int run = 0;
            int best = 0;
            long peak = 0;
            LocalDate busiest = null;
            for (Map.Entry<LocalDate, Long> entry : days.entrySet()) {
                LocalDate date = entry.getKey();
                if (date.isAfter(today)) break;
                if (entry.getValue() >= peak) {
                    busiest = date;
                    peak = entry.getValue();
                }
                run = previous != null && date.equals(previous.plusDays(1)) ? run + 1 : 1;
                best = Math.max(best, run);
                previous = date;
            }
            bestStreak = best;
            busiestDay = busiest;
            streak = previous != null && !previous.isBefore(today.minusDays(1)) ? run : 0;
        }

        long forDay(LocalDate date) { return days.getOrDefault(date, 0L); }

        long lastDays(int count) {
            long sum = 0;
            for (int i = 0; i < count; i++) sum += forDay(today.minusDays(i));
            return sum;
        }

        int activeDays(int count) {
            int active = 0;
            for (int i = 0; i < count; i++) if (forDay(today.minusDays(i)) > 0) active++;
            return active;
        }
    }
}
