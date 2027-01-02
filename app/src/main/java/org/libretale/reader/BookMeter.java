package org.libretale.reader;

/** Position in the book, not cumulative listening time. Zero hides the meter. */
final class BookMeter {
    private BookMeter() {}

    // Negative values indicate an estimate based on equal-length fragments.
    static int value(int index, long position, int count, long before, long length, long total) {
        if (index < 0 || position < 0 || (index == 0 && position == 0)
                || (count > 0 && index >= count)) return 0;
        if (before >= 0 && total > 0 && before < total && position <= total-before)
            return scale((before + position)/(double)total);
        if (count <= 0) return 0;
        double fraction = length > 0 ? Math.min(1d,position/(double)length) : 0;
        if (index == 0 && fraction == 0) return 0;
        return -scale((index+fraction)/count);
    }

    private static int scale(double fraction) {
        return Math.max(1,Math.min(999,(int)(fraction*1000)));
    }
}
