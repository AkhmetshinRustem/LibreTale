package org.libretale.reader;

import android.content.SharedPreferences;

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

    private final SharedPreferences preferences;

    ListeningHistory(SharedPreferences preferences) {
        this.preferences = preferences;
    }

    void add(String account, String book, String title, String author, String narrator,
             long millis, float speed, Instant end, ZoneId zone) {
        if (millis <= 0) return;
        long total = preferences.getLong(TOTAL, Math.max(0, preferences.getInt("seconds_listened", 0)) * 1000L);
        SharedPreferences.Editor edit = preferences.edit().putLong(TOTAL, total + millis);
        String speedTime = SPEED_TIME + account;
        String speedWeighted = SPEED_WEIGHTED + account;
        edit.putLong(speedTime, preferences.getLong(speedTime, 0) + millis);
        long weighted = Math.round(millis * (double) speed * 1000);
        edit.putLong(speedWeighted, preferences.getLong(speedWeighted, 0) + weighted);
        if (book != null && title != null) {
            edit.putLong(BOOK + book, preferences.getLong(BOOK + book, 0) + millis);
            edit.putString(TITLE + book, title);
            edit.putString(ACCOUNT + book, account);
            if (author != null && !author.trim().isEmpty()) edit.putString(AUTHOR + book, author.trim());
            if (narrator != null && !narrator.trim().isEmpty()) edit.putString(NARRATOR + book, narrator.trim());
        }
        Instant start = end.minusMillis(millis);
        while (start.isBefore(end)) {
            LocalDate date = start.atZone(zone).toLocalDate();
            Instant nextMidnight = date.plusDays(1).atStartOfDay(zone).toInstant();
            Instant until = nextMidnight.isBefore(end) ? nextMidnight : end;
            long part = until.toEpochMilli() - start.toEpochMilli();
            String key = DAY + date;
            edit.putLong(key, preferences.getLong(key, 0) + part);
            start = until;
        }
        edit.apply();
    }

    Snapshot snapshot(LocalDate today, String account) {
        Map<String, ?> values = preferences.getAll();
        long legacy = values.get("seconds_listened") instanceof Integer
                ? Math.max(0, (Integer) values.get("seconds_listened")) * 1000L : 0;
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
        long speedTime = preferences.getLong(SPEED_TIME + account, 0);
        long weighted = preferences.getLong(SPEED_WEIGHTED + account, 0);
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
