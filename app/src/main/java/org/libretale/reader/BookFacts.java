package org.libretale.reader;

import org.w3c.dom.Node;

final class BookFacts {
    static final BookFacts UNKNOWN = new BookFacts(0, 0);
    final long duration;
    final long bytes;

    BookFacts(long duration, long bytes) {
        this.duration = duration;
        this.bytes = bytes;
    }

    BookFacts withFallback(BookFacts fallback) {
        return new BookFacts(duration > 0 ? duration : fallback.duration, bytes > 0 ? bytes : fallback.bytes);
    }

    boolean complete() {
        return duration > 0 && bytes > 0;
    }

    static BookFacts fromDaisy(Node node) {
        long duration = PlaybackTime.parseMillis(Daisy.value(Daisy.first(node, "duration")));
        if (duration == 0) duration = PlaybackTime.parseMillis(Daisy.value(Daisy.first(node, "totalTime")));
        long bytes = 0;
        try { bytes = Math.max(0, Long.parseLong(Daisy.value(Daisy.first(node, "size")))); }
        catch (NumberFormatException ignored) { }
        return new BookFacts(duration, bytes);
    }
}
