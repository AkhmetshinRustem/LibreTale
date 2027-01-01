package org.libretale.reader;

import static org.libretale.reader.AppLanguage.tr;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class LkfDownload extends InputStream {
    private static final int CHUNK = 262144;
    private static final Pattern RANGE = Pattern.compile("bytes (\\d+)-(\\d+)/(\\d+)");
    private final Daisy client;
    private final URL url;
    private long total;
    private long downloaded;
    private byte[] chunk;
    private int offset;

    LkfDownload(Daisy client, URL url, HttpURLConnection first) throws IOException {
        this.client = client;
        this.url = url;
        readChunk(first);
    }

    private void readChunk(HttpURLConnection connection) throws IOException {
        try {
            String header = connection.getHeaderField("Content-Range");
            Matcher match = RANGE.matcher(header == null ? "" : header);
            if (!match.matches()) throw new IOException(tr(R.string.ui_the_server_returned_an_incomplete_track));
            long start = Long.parseLong(match.group(1));
            long end = Long.parseLong(match.group(2));
            long size = Long.parseLong(match.group(3));
            if (size > 128L * 1024 * 1024 || (total != 0 && total != size)
                    || start != downloaded || end < start || end >= size || end - start >= CHUNK) {
                throw new IOException(tr(R.string.ui_the_server_returned_an_invalid_part_of_the));
            }
            byte[] next = new byte[(int) (end - start + 1)];
            try (DataInputStream input = new DataInputStream(MediaUsage.book(connection.getInputStream()))) {
                input.readFully(next);
            }
            chunk = next;
            offset = 0;
            total = size;
            downloaded = end + 1;
        } finally {
            connection.disconnect();
        }
    }

    @Override public int read(byte[] target, int start, int count) throws IOException {
        if (count == 0) return 0;
        if (offset == chunk.length) {
            if (downloaded == total) return -1;
            fetchChunk();
        }
        int copied = Math.min(count, chunk.length - offset);
        System.arraycopy(chunk, offset, target, start, copied);
        offset += copied;
        return copied;
    }

    private void fetchChunk() throws IOException {
        long end = Math.min(downloaded + CHUNK - 1, total - 1);
        String range = "bytes=" + downloaded + "-" + end;
        try {
            for (int attempt = 0; ; attempt++) {
                if (Thread.currentThread().isInterrupted()) throw new IOException(tr(R.string.ui_track_download_interrupted));
                try {
                    readChunk(client.audioConnection(url, range));
                    return;
                } catch (SocketTimeoutException error) {
                    if (attempt == 1) throw error;
                }
            }
        } catch (IOException error) {
            throw error;
        } catch (Exception error) {
            throw new IOException(tr(R.string.ui_could_not_download_part_of_the_track), error);
        }
    }

    @Override public int read() throws IOException {
        byte[] one = new byte[1];
        return read(one, 0, 1) == -1 ? -1 : one[0] & 0xff;
    }
}
