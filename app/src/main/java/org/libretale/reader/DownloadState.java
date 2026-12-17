package org.libretale.reader;

import java.io.IOException;
import java.io.OutputStream;

final class DownloadState {
    final String shelfKey;
    final String bookId;
    final String title;
    final long expectedBytes;
    volatile int tracks;
    volatile long reusedBytes;
    final long startedAt = android.os.SystemClock.elapsedRealtime();
    volatile long written;
    volatile int completedTracks;

    DownloadState(String shelfKey, String bookId, String title, long expectedBytes, int tracks) {
        this.shelfKey = shelfKey;
        this.bookId = bookId;
        this.title = title;
        this.expectedBytes = expectedBytes;
        this.tracks = tracks;
    }

    int percent() {
        return expectedBytes > 0 ? (int) Math.min(99, written * 100 / expectedBytes)
                : (int) Math.min(99, completedTracks * 100L / Math.max(1, tracks));
    }

    double bytesPerSecond() {
        return Math.max(0L, written - reusedBytes) * 1000.0 / Math.max(1000L, android.os.SystemClock.elapsedRealtime() - startedAt);
    }

    OutputStream count(OutputStream file) {
        return new OutputStream() {
            @Override public void write(int byteValue) throws IOException {
                file.write(byteValue);
                written++;
            }
            @Override public void write(byte[] bytes, int offset, int length) throws IOException {
                file.write(bytes, offset, length);
                written += length;
            }
        };
    }
}
