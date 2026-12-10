package org.libretale.reader;

import static org.libretale.reader.AppLanguage.tr;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

// Java adaptation of github.com/kvark128/lkf v0.1.0. See assets/LKF-LICENSE.txt.
final class LkfDecoder {
    private static final int BLOCK_SIZE = 512;
    private static final int DELTA = 0x9e3779b9;
    private static final int[] KEY = {0x8ac14c27, 0x42845ac1, 0x136506bb, 0x05d47c66};

    static void decode(InputStream source, OutputStream destination) throws IOException {
        byte[] bytes = new byte[64 * 1024];
        int[] words = new int[BLOCK_SIZE / Integer.BYTES];
        ByteBuffer buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        long total = 0;
        int count;
        while ((count = readChunk(source, bytes)) > 0) {
            if (Thread.currentThread().isInterrupted()) throw new IOException(tr(R.string.ui_track_download_interrupted));
            total += count;
            if (total > 128L * 1024 * 1024) throw new IOException(tr(R.string.ui_the_track_exceeds_128_mb));
            for (int offset = 0; offset + BLOCK_SIZE <= count; offset += BLOCK_SIZE) {
                for (int word = 0; word < words.length; word++) {
                    words[word] = buffer.getInt(offset + word * Integer.BYTES);
                }
                decrypt(words);
                for (int word = 0; word < words.length; word++) {
                    buffer.putInt(offset + word * Integer.BYTES, words[word]);
                }
            }
            destination.write(bytes, 0, count);
        }
        if (total < BLOCK_SIZE) throw new IOException(tr(R.string.ui_the_server_returned_an_incomplete_lkf_track));
    }

    private static int readChunk(InputStream source, byte[] bytes) throws IOException {
        int offset = 0;
        while (offset < bytes.length) {
            if (Thread.currentThread().isInterrupted()) throw new IOException(tr(R.string.ui_track_download_interrupted));
            int count = source.read(bytes, offset, bytes.length - offset);
            if (count < 0) break;
            offset += count;
        }
        return offset;
    }

    private static void decrypt(int[] words) {
        int last = words.length - 1;
        for (int round = 3; round > 0; round--) {
            int sum = round * DELTA;
            int right = words[0];
            for (int index = last; index > 0; index--) {
                words[index] -= mix(words[index - 1], right, sum, index);
                right = words[index];
            }
            words[0] -= mix(words[last], right, sum, 0);
        }
    }

    private static int mix(int left, int right, int sum, int index) {
        int shifts = ((left >>> 5) ^ (right << 2)) + ((right >>> 3) ^ (left << 4));
        return shifts ^ ((KEY[((sum >>> 2) ^ index) & 3] ^ left) + (sum ^ right));
    }
}
