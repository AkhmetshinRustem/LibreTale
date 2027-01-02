package org.libretale.reader;

import android.util.JsonReader;
import android.util.JsonToken;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;

final class RadioBrowser {
    private static final Map<String,Pattern> rules = new LinkedHashMap<>();
    static {
        rules.put("News", Pattern.compile("news|новост|noticias|nachrichten|actualit|informativ"));
        rules.put("Talk", Pattern.compile("talk|speech|spoken|разговор|podcast|debate"));
        rules.put("Sports", Pattern.compile("sport|спорт|deport|futbol"));
        rules.put("Classical", Pattern.compile("classical|opera|классич|classique|klassik|clásica"));
        rules.put("Jazz", Pattern.compile("jazz|джаз|swing|bebop"));
        rules.put("Rock", Pattern.compile("rock|рок|grunge|punk|alternative|indie"));
        rules.put("Metal", Pattern.compile("metal|метал"));
        rules.put("Pop", Pattern.compile("pop|поп|top ?40|chart|hits|хиты|ch[rp]$"));
        rules.put("Electronic", Pattern.compile("electro|techno|edm|trance|house|dance|disco|транс|танц|dubstep|drum and bass"));
        rules.put("Folk", Pattern.compile("folk|traditional|народ|ethnic|world music|regional|local music"));
        rules.put("Religion", Pattern.compile("relig|christ|islam|gospel|catholic|quran|духов|православ|evangel|koran"));
        rules.put("Children", Pattern.compile("kids|child|детск|enfant|infantil"));
        rules.put("Retro", Pattern.compile("oldies|retro|ретро|[5-9]0s|nostalg|classic hits"));
        rules.put("Country", Pattern.compile("country|bluegrass|americana"));
        rules.put("Relax", Pattern.compile("chill|relax|ambient|lounge|easy listening|lofi|meditation|smooth|instrumental"));
        rules.put("Hip-hop", Pattern.compile("rap$|hip.?hop|рэп|urban|r&b|rnb"));
        rules.put("Latin", Pattern.compile("latin|salsa|cumbia|tango|reggaeton|bachata|merengue|mexican|sertanejo|brazil"));
        rules.put("Reggae", Pattern.compile("reggae|ska$|dub$"));
        rules.put("Blues", Pattern.compile("blues|soul|funk|блюз"));
        rules.put("Culture", Pattern.compile("culture|cultural|культур|education|books|literat|theatre|university|college"));
        rules.put("Schlager", Pattern.compile("schlager|шансон|chanson"));
        rules.put("Bollywood", Pattern.compile("bollywood|filmi|desi"));
    }

    static List<RadioCatalog.Station> download(RadioCatalog catalog) throws IOException {
        return fetch(catalog, "?hidebroken=true&limit=100000&order=votes&reverse=true");
    }

    static RadioCatalog.Station lookup(RadioCatalog catalog, RadioCatalog.Station station) throws IOException {
        String query = station.uuid.isEmpty() ? "/search?hidebroken=true&nameExact=true&order=votes&reverse=true&name="
                + URLEncoder.encode(station.values[0], "UTF-8") : "/byuuid/" + station.uuid;
        RadioCatalog.Station candidate = null;
        for (RadioCatalog.Station row : fetch(catalog, query)) {
            if (!station.uuid.isEmpty()) {
                if (row.uuid.equals(station.uuid)) return row;
                continue;
            }
            if (row.values[4].equals(station.values[4])) return row;
            if (candidate == null && RadioCatalog.identity(row).equals(RadioCatalog.identity(station))) candidate = row;
        }
        if (candidate == null) throw new IOException();
        return candidate;
    }

    static final long REFRESH_MS = 600_000L;
    static final String REPORT = "report_plays";
    private static final class Entry {
        final Map<String,String> data;
        final long time = System.nanoTime();
        Entry(Map<String,String> data) { this.data = data; }
    }
    private static final Map<String,Entry> cache = new LinkedHashMap<String,Entry>(64,0.75f,true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String,RadioBrowser.Entry> entry) { return size() > 128; }
    };
    private static int generation;
    static synchronized void invalidate() { generation++; cache.clear(); }

    static Map<String,String> details(RadioCatalog.Station station) throws IOException {
        return details(station.uuid,station.values[4],station.values[0]);
    }

    static Map<String,String> details(String uuid,String stream,String name) throws IOException {
        String key = uuid.isEmpty() ? stream : uuid;
        int ticket;
        synchronized (RadioBrowser.class) {
            ticket = generation;
            Entry entry = cache.get(key);
            if (entry != null && System.nanoTime() - entry.time < REFRESH_MS*1_000_000L) return entry.data;
        }
        String path = uuid.isEmpty() ? "stations/search?nameExact=true&limit=500&name="
                + URLEncoder.encode(name,"UTF-8") : "stations/byuuid/" + uuid;
        Map<String,String> result = RadioMirrors.get(path,9000,input -> readDetails(input,uuid,stream));
        synchronized (RadioBrowser.class) {
            if (ticket == generation) cache.put(key,new Entry(result));
        }
        return result;
    }

    static void reportPlay(String uuid) {
        if (uuid == null || !uuid.matches("[0-9a-f-]{36}")) return;
        try {
            RadioMirrors.get("url/" + uuid,6000,input -> input.read());
        } catch (IOException ignored) {
            // Playback does not depend on popularity reporting.
        }
    }

    static List<Map<String,String>> variants(RadioCatalog.Station station) throws IOException {
        String path = "stations/search?nameExact=true&hidebroken=true&limit=100&name="
                + URLEncoder.encode(station.values[0],"UTF-8");
        return RadioMirrors.get(path,9000,input -> {
            List<Map<String,String>> rows = new ArrayList<>();
            Set<String> urls = new HashSet<>();
            for (Map<String,String> row : readRows(input)) {
                String url = row.getOrDefault("url_resolved","");
                if (!station.values[0].equalsIgnoreCase(row.get("name")) || !station.values[1].equalsIgnoreCase(row.get("countrycode"))
                        || !url.startsWith("https://") || !urls.add(url) || url.length()>2048) continue;
                try {
                    URL parsed = new URL(url);
                    if (parsed.getUserInfo()==null && !parsed.getHost().isEmpty()) rows.add(row);
                } catch (MalformedURLException ignored) {}
            }
            return rows;
        });
    }

    static Map<String,String> readDetails(InputStream input,String uuid,String stream) throws IOException {
        for (Map<String,String> info : readRows(input))
            if (uuid.isEmpty() ? stream.equals(info.get("url_resolved")) || stream.equals(info.get("url"))
                    : uuid.equalsIgnoreCase(info.get("stationuuid"))) return info;
        return Collections.emptyMap();
    }

    private static List<Map<String,String>> readRows(InputStream input) throws IOException {
            List<Map<String,String>> rows = new ArrayList<>();
            try (JsonReader reader = new JsonReader(new InputStreamReader(input,StandardCharsets.UTF_8))) {
                reader.beginArray();
                while (reader.hasNext()) {
                    Map<String,String> info = new HashMap<>();
                    reader.beginObject();
                    while (reader.hasNext()) {
                        String key = reader.nextName();
                        JsonToken type = reader.peek();
                        if (type == JsonToken.NUMBER || type == JsonToken.STRING) {
                            String value = reader.nextString().trim();
                            if (!value.isEmpty() && value.length() <= 4096) info.put(key,value);
                        } else if (type == JsonToken.BOOLEAN) info.put(key,reader.nextBoolean() ? "1" : "0");
                        else reader.skipValue();
                    }
                    reader.endObject();
                    rows.add(info);
                }
            }
            return rows;
    }

    private static List<RadioCatalog.Station> fetch(RadioCatalog catalog, String query) throws IOException {
        return RadioMirrors.get("stations" + query,45000,input -> {
            List<RadioCatalog.Station> rows = parse(catalog,input);
            if (query.startsWith("?") && rows.isEmpty()) throw new IOException();
            return rows;
        });
    }

    static List<RadioCatalog.Station> parse(RadioCatalog catalog, InputStream input) throws IOException {
        List<RadioCatalog.Station> stations = new ArrayList<>();
        try (JsonReader reader = new JsonReader(new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8)))) {
            reader.beginArray();
            int count = 0;
            while (reader.hasNext()) {
                if (++count > 100000) throw new IOException();
                String uuid = "", name = "", country = "", tags = "", language = "", url = "", codec = "";
                boolean online = false;
                reader.beginObject();
                while (reader.hasNext()) {
                    String key = reader.nextName();
                    if (reader.peek() == JsonToken.NULL) {
                        reader.skipValue();
                        continue;
                    }
                    switch (key) {
                        case "stationuuid": uuid = reader.nextString(); break;
                        case "name": name = reader.nextString().trim(); break;
                        case "countrycode": country = reader.nextString(); break;
                        case "tags": tags = reader.nextString().trim().toLowerCase(Locale.ROOT); break;
                        case "language": language = reader.nextString().trim(); break;
                        case "url_resolved": url = reader.nextString().trim(); break;
                        case "codec": codec = reader.nextString(); break;
                        case "lastcheckok": online = reader.nextInt() == 1; break;
                        default: reader.skipValue();
                    }
                }
                reader.endObject();
                if (!online || !url.startsWith("https://") || tags.isEmpty() || tags.length() > 4096
                        || !country.matches("[A-Z]{2}") || language.isEmpty() || language.equalsIgnoreCase("unknown")
                        || !Arrays.asList("MP3","AAC","AAC+","OGG").contains(codec)
                        || url.toLowerCase(Locale.ROOT).matches(".*[?&](token|expires|signature)=.*")) continue;
                List<String> genres = new ArrayList<>();
                for (Map.Entry<String,Pattern> rule : rules.entrySet()) {
                    if (rule.getValue().matcher(tags).find()) genres.add(rule.getKey());
                    if (genres.size() == 4) break;
                }
                String genre = genres.isEmpty() ? "Variety" : String.join(", ", genres);
                try {
                    RadioCatalog.Station row = catalog.new Station(new String[]{name,country,genre,language,url},tags,uuid);
                    stations.add(row);
                } catch (IOException invalidStation) {
                    // A malformed station should not invalidate the rest of the directory.
                }
            }
            reader.endArray();
            if (reader.peek() != JsonToken.END_DOCUMENT || stations.isEmpty()) throw new IOException();
        }
        return stations;
    }
}
