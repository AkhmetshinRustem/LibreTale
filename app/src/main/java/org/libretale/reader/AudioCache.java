package org.libretale.reader;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Comparator;
import java.util.UUID;

final class AudioCache {
    private static final long LIMIT = 192L * 1024 * 1024;
    private final File directory;

    AudioCache(File cache) {
        directory = new File(cache, "playback");
        File[] unfinished = directory.listFiles((folder, name) -> name.endsWith(".part"));
        if (unfinished != null) for (File file : unfinished) file.delete();
    }

    File load(Daisy client, PlaybackEngine.Track track, String account) throws Exception {
        return load(client, track, account, null);
    }

    File load(Daisy client, PlaybackEngine.Track track, String account,
              java.util.function.Consumer<GrowingAudio> streaming) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(
                (account + "\n" + track.lkf + "\n" + track.url.toExternalForm()).getBytes(StandardCharsets.UTF_8));
        File target = new File(directory, android.util.Base64.encodeToString(digest,
                android.util.Base64.URL_SAFE | android.util.Base64.NO_WRAP | android.util.Base64.NO_PADDING) + ".audio");
        if (target.isFile() && target.length() > 0) {
            target.setLastModified(System.currentTimeMillis());
            return target;
        }
        if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory()) {
            throw new IOException("Could not create playback cache");
        }
        File temp = new File(directory, UUID.randomUUID() + ".part");
        try {
            try (FileOutputStream out = new FileOutputStream(temp)) {
                if (streaming == null) client.saveAudio(track.url, track.lkf, out);
                else copyProgressively(client, track, temp, out, streaming);
            }
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            if (!temp.renameTo(target)) throw new IOException("Could not publish cached fragment");
            trim(target);
            return target;
        } finally {
            temp.delete();
        }
    }

    private static void copyProgressively(Daisy client, PlaybackEngine.Track track, File temp,
                                          FileOutputStream out, java.util.function.Consumer<GrowingAudio> ready)
            throws Exception {
        GrowingAudio source = new GrowingAudio(temp);
        boolean[] posted = {false};
        boolean complete = false;
        try {
            client.saveAudio(track.url, track.lkf, new java.io.OutputStream() {
                private long written;
                @Override public void write(int value) throws IOException {
                    out.write(value);
                    advance(1);
                }
                @Override public void write(byte[] bytes, int offset, int length) throws IOException {
                    out.write(bytes, offset, length);
                    advance(length);
                }
                private void advance(int count) {
                    written += count;
                    source.update(written);
                    if (!posted[0] && written >= 256 * 1024) {
                        posted[0] = true;
                        ready.accept(source);
                    }
                }
            });
            complete = true;
        } finally {
            source.finish(complete);
            if (!posted[0]) source.close();
        }
    }

    private synchronized void trim(File keep) {
        File[] files = directory.listFiles((dir, name) -> name.endsWith(".audio"));
        if (files == null) return;
        Arrays.sort(files, Comparator.comparingLong(File::lastModified));
        long total = 0;
        for (File file : files) total += file.length();
        for (File file : files) {
            if (total <= LIMIT) break;
            long length = file.length();
            if (!file.equals(keep) && file.delete()) total -= length;
        }
    }
}
