package org.libretale.reader;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

final class PlaylistDurations {
    private final Map<String, Integer> durations = new HashMap<>();
    private final Set<String> ambiguous = new HashSet<>();

    static PlaylistDurations parse(String playlist) {
        PlaylistDurations result = new PlaylistDurations();
        int duration = 0;
        for (String raw : playlist.split("\\r\\n|\\n|\\r")) {
            String line = raw.trim();
            if (line.startsWith("\uFEFF")) line = line.substring(1).trim();
            if (line.regionMatches(true, 0, "#EXTINF:", 0, 8)) {
                int comma = line.indexOf(',', 8);
                String seconds = line.substring(8, comma < 0 ? line.length() : comma).trim();
                duration = parseDuration(seconds);
            } else if (!line.isEmpty() && !line.startsWith("#")) {
                if (duration > 0) result.put(fileName(line), duration);
                duration = 0;
            }
        }
        return result;
    }

    private static int parseDuration(String seconds) {
        if (!seconds.matches("\\d{1,7}(?:\\.\\d{1,6})?")) return 0;
        long millis = new BigDecimal(seconds).movePointRight(3).longValue();
        return millis <= Integer.MAX_VALUE ? (int) millis : 0;
    }

    private void put(String name, int duration) {
        if (name.isEmpty() || ambiguous.contains(name)) return;
        Integer previous = durations.putIfAbsent(name, duration);
        if (previous != null) {
            durations.remove(name);
            ambiguous.add(name);
        }
    }

    int duration(String localName, String uri) {
        int local = durations.getOrDefault(fileName(localName), 0);
        return local > 0 ? local : durations.getOrDefault(fileName(uri), 0);
    }

    private static String fileName(String path) {
        int suffix = path.indexOf('?');
        if (suffix >= 0) path = path.substring(0, suffix);
        suffix = path.indexOf('#');
        if (suffix >= 0) path = path.substring(0, suffix);
        int slash = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
        try {
            path = java.net.URLDecoder.decode(path.substring(slash + 1).replace("+", "%2B"), "UTF-8");
        } catch (IllegalArgumentException | java.io.UnsupportedEncodingException ignored) {
            path = path.substring(slash + 1);
        }
        return path.toLowerCase(Locale.ROOT).replaceFirst("\\.lkf$", ".mp3");
    }
}
