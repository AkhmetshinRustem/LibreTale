package org.libretale.reader;

import android.util.JsonReader;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

final class RadioMirrors {
    interface Decode<T> { T read(InputStream input) throws IOException; }
    private static List<String> servers = Collections.emptyList();
    private static long expires;

    static List<String> parse(InputStream source) throws IOException {
        Set<String> names = new LinkedHashSet<>();
        try (JsonReader reader = new JsonReader(new InputStreamReader(source,StandardCharsets.UTF_8))) {
            reader.beginArray();
            while (reader.hasNext()) {
                reader.beginObject();
                while (reader.hasNext()) {
                    if (!reader.nextName().equals("name")) { reader.skipValue(); continue; }
                    String name = reader.nextString().toLowerCase(Locale.ROOT);
                    if (name.matches("[a-z0-9-]{1,63}\\.api\\.radio-browser\\.info")) names.add(name);
                }
                reader.endObject();
            }
        }
        return new ArrayList<>(names);
    }

    private static synchronized List<String> servers() {
        long now = System.nanoTime();
        if (servers.isEmpty() || now >= expires) {
            try {
                servers = request("all.api.radio-browser.info","servers",4000,RadioMirrors::parse);
            } catch (IOException | RuntimeException unavailable) {
                servers = Collections.emptyList();
            }
            boolean fallback = servers.isEmpty();
            if (fallback) servers = Arrays.asList("de1.api.radio-browser.info","fi1.api.radio-browser.info","at1.api.radio-browser.info");
            expires = now + (fallback ? 60L : 3600L)*1_000_000_000L;
        }
        List<String> choices = new ArrayList<>(servers);
        Collections.shuffle(choices);
        return choices;
    }

    private static final class Rejected extends IOException {}

    static <T> T get(String path,int timeout,Decode<T> decode) throws IOException {
        IOException last = null;
        for (String host : servers()) {
            try {
                return request(host,path,timeout,decode);
            } catch (Rejected rejected) {
                throw rejected;
            } catch (IOException error) {
                last = error;
            }
        }
        throw new IOException("Radio Browser unavailable",last);
    }

    private static <T> T request(String host,String path,int timeout,Decode<T> decode) throws IOException {
        URL url = new URL("https://" + host + "/json/" + path);
        HttpURLConnection connection = (HttpURLConnection)url.openConnection();
        MediaUsage.enterRadio();
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(Math.min(timeout,6000));
            connection.setReadTimeout(timeout);
            connection.setRequestProperty("User-Agent","LibreTale/" + BuildConfig.VERSION_NAME);
            int code = connection.getResponseCode();
            if (code >= 400 && code < 500 && code != 408) throw new Rejected();
            if (code != 200) throw new IOException("HTTP " + code);
            try (InputStream input = connection.getInputStream()) {
                return decode.read(input);
            } catch (IllegalStateException | NumberFormatException malformed) {
                throw new IOException(malformed);
            }
        } finally {
            connection.disconnect();
            MediaUsage.leaveRadio();
        }
    }
}
