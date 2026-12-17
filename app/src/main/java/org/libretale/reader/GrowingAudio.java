package org.libretale.reader;

import android.media.MediaDataSource;
import android.os.SystemClock;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;

/** Reads a fragment while the network worker decodes it into a private file. */
final class GrowingAudio extends MediaDataSource {
    private final RandomAccessFile input;
    private long available;
    private boolean complete;
    private boolean failed;
    private boolean closed;

    GrowingAudio(File file) throws IOException { input = new RandomAccessFile(file, "r"); }

    synchronized void update(long bytes) {
        available = bytes;
        notifyAll();
    }

    synchronized void finish(boolean success) {
        complete = true;
        failed = !success;
        notifyAll();
    }

    @Override public synchronized int readAt(long position, byte[] buffer, int offset, int size) throws IOException {
        if (size == 0) return 0;
        long deadline = SystemClock.elapsedRealtime() + 15_000;
        while (position >= available && !complete && !closed) {
            long remaining = deadline - SystemClock.elapsedRealtime();
            if (remaining <= 0) throw new IOException("Audio buffer timed out");
            try { wait(remaining); }
            catch (InterruptedException error) {
                Thread.currentThread().interrupt();
                throw new IOException(error);
            }
        }
        if (closed || failed) throw new IOException("Audio source unavailable");
        if (position >= available) return -1;
        input.seek(position);
        return input.read(buffer, offset, (int) Math.min(size, available - position));
    }

    @Override public synchronized long getSize() { return complete && !failed ? available : -1; }

    @Override public synchronized void close() throws IOException {
        if (closed) return;
        closed = true;
        notifyAll();
        input.close();
    }
}
