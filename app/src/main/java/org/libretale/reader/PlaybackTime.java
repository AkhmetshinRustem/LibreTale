package org.libretale.reader;

final class PlaybackTime {
    static long parseMillis(String value) {
        try {
            String text = value.trim();
            if (text.startsWith("P")) return Math.max(0, java.time.Duration.parse(text).toMillis());
            String[] parts = text.split(":", -1);
            if (parts.length != 2 && parts.length != 3) return 0;
            long seconds = 0;
            for (int i = 0; i < parts.length; i++) {
                long part = Long.parseLong(parts[i]);
                if (part < 0 || (i > 0 && part >= 60)) return 0;
                seconds = Math.addExact(Math.multiplyExact(seconds, 60), part);
            }
            return Math.multiplyExact(seconds, 1000);
        } catch (IllegalArgumentException | ArithmeticException | java.time.DateTimeException error) {
            return 0;
        }
    }

    private PlaybackTime() {}
}
