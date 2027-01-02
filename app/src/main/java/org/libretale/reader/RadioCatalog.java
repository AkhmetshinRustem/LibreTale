package org.libretale.reader;

import android.content.Context;
import android.util.AtomicFile;
import android.util.JsonReader;
import android.util.JsonWriter;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;

final class RadioCatalog {
    static final ExecutorService worker = Executors.newSingleThreadExecutor();
    static final String[] keys = {"name", "country", "genre", "language", "url"};
    private static final String[] genres = {"News","Talk","Sports","Classical","Jazz","Rock","Metal","Pop",
            "Electronic","Folk","Religion","Children","Retro","Country","Relax","Hip-hop","Latin","Reggae",
            "Blues","Culture","Schlager","Bollywood","Variety"};
    private static final String[] russian = {"Новости","Разговорное","Спорт","Классика","Джаз","Рок","Метал","Поп",
            "Электронная музыка","Народная музыка","Религия","Детское","Ретро","Кантри","Релакс","Хип-хоп","Латино","Регги",
            "Блюз","Культура","Шансон","Болливуд","Разное"};
    private final AtomicFile file;
    private final Context app;
    private final Map<String,String> labels = new HashMap<>();
    private final Set<String> protectedKeys = new HashSet<>();
    private final Locale locale = AppLanguage.locale();

    RadioCatalog(Context context) {
        app = context.getApplicationContext();
        file = new AtomicFile(new File(app.getFilesDir(), "radio.json"));
        for (String code : Locale.getISOCountries()) {
            labels.put(code, new Locale("", code).getDisplayCountry(locale));
        }
        for (String code : Locale.getISOLanguages()) {
            Locale language = new Locale(code);
            labels.put(language.getDisplayLanguage(Locale.ENGLISH).toLowerCase(Locale.ROOT), language.getDisplayLanguage(locale));
        }
        if ("ru".equals(locale.getLanguage())) {
            for (int i = 0; i < genres.length; i++) labels.put(genres[i], russian[i]);
        }
    }

    final class Station {
        final String[] values;
        final String[][] filters = new String[4][];
        final String subtitle;
        final String search;

        final String tags, uuid;

        boolean matches(String word) {
            if (word.startsWith("#") && word.length() > 1) return tags.contains(word.substring(1));
            return search.contains(word) || tags.contains(word);
        }

        Station(String[] fields) throws IOException { this(fields,""); }

        Station(String[] fields,String rawTags) throws IOException { this(fields,rawTags,""); }

        Station(String[] fields,String rawTags,String id) throws IOException {
            if (!id.isEmpty()) {
                try {
                    if (!UUID.fromString(id).toString().equalsIgnoreCase(id)) throw new IOException();
                } catch (IllegalArgumentException invalid) { throw new IOException(invalid); }
            }
            uuid = id.toLowerCase(Locale.ROOT);
            if (rawTags.length() > 4096) throw new IOException();
            tags = rawTags.trim().toLowerCase(Locale.ROOT);
            Set<String> distinct = new LinkedHashSet<>();
            for (String item : tags.split(",")) {
                String tag = item.trim();
                if (!tag.isEmpty()) distinct.add(tag);
            }
            filters[3] = distinct.toArray(new String[0]);
            values = fields;
            for (int i = 0; i < fields.length; i++) {
                String value = fields[i];
                if (value == null || value.trim().isEmpty() || value.length() > (i == 4 ? 2048 : 256)
                        || value.contains("\n") || value.contains("\r")) throw new IOException();
                fields[i] = value.trim();
            }
            java.net.URL stream = new java.net.URL(fields[4]);
            if (!"https".equals(stream.getProtocol()) || stream.getHost().isEmpty()
                    || stream.getUserInfo() != null || fields[4].contains(" ")) throw new IOException();
            String[] parts = new String[3];
            for (int i = 0; i < 3; i++) {
                String[] items = i == 0 ? new String[]{fields[1]} : fields[i+1].split(",");
                if (items.length == 0) throw new IOException();
                for (int j = 0; j < items.length; j++) {
                    String item = items[j].trim();
                    if (item.isEmpty()) throw new IOException();
                    String key = i == 2 ? item.toLowerCase(Locale.ROOT) : item;
                    items[j] = labels.getOrDefault(key, item);
                }
                filters[i] = items;
                parts[i] = String.join(", ", items);
            }
            subtitle = String.join(" · ", parts);
            search = (fields[0] + " " + subtitle + " " + fields[2] + " " + fields[3]).toLowerCase(Locale.ROOT);
        }
    }

    List<Station> load() throws IOException {
        protectedKeys.clear();
        if (!file.getBaseFile().exists()) return read(app.getAssets().open("radio.txt"));
        try (JsonReader reader = new JsonReader(new BufferedReader(new InputStreamReader(file.openRead(), StandardCharsets.UTF_8)))) {
            if (reader.peek() == android.util.JsonToken.BEGIN_OBJECT) {
                reader.beginObject();
                if (!reader.nextName().equals("local")) throw new IOException();
                reader.beginArray();
                while (reader.hasNext()) protectedKeys.add(reader.nextString());
                reader.endArray();
                if (!reader.nextName().equals("stations")) throw new IOException();
                List<Station> stations = readStations(reader,true);
                reader.endObject();
                return stations;
            }
            // 0.13.0 stored a complete edited copy without change tracking.
            List<Station> legacy = readStations(reader,true);
            Map<String,Station> current = new HashMap<>();
            for (Station row : legacy) current.put(row.values[4], row);
            for (Station original : read(app.getAssets().open("radio.txt"))) {
                Station row = current.remove(original.values[4]);
                if (row == null || !Arrays.equals(original.values, row.values)) protect(protectedKeys, original);
                if (row != null && !Arrays.equals(original.values, row.values)) protect(protectedKeys, row);
            }
            for (Station added : current.values()) protect(protectedKeys, added);
            return legacy;
        }
    }

    List<Station> read(InputStream source) throws IOException {
        if (source == null) throw new IOException();
        try (JsonReader reader = new JsonReader(new BufferedReader(new InputStreamReader(source, StandardCharsets.UTF_8)))) {
            List<Station> result = readStations(reader,false);
            if (reader.peek() != android.util.JsonToken.END_DOCUMENT) throw new IOException();
            return result;
        }
    }

    // Existing installs can have a saved catalog from before tags were retained.
    private Map<String,String[]> bundledMetadata() throws IOException {
        Map<String,String[]> tags = new HashMap<>();
        try (JsonReader source = new JsonReader(new BufferedReader(new InputStreamReader(
                app.getAssets().open("radio.txt"),StandardCharsets.UTF_8)))) {
            source.beginArray();
            while (source.hasNext()) {
                source.beginObject();
                String url = "", value = "", uuid = "";
                while (source.hasNext()) {
                    switch (source.nextName()) {
                        case "url": url = source.nextString(); break;
                        case "tags": value = source.nextString(); break;
                        case "stationuuid": uuid = source.nextString(); break;
                        default: source.skipValue();
                    }
                }
                source.endObject();
                tags.put(url,new String[]{value,uuid});
            }
            source.endArray();
        }
        return tags;
    }

    private List<Station> readStations(JsonReader reader,boolean migrate) throws IOException {
            Map<String,String[]> defaults = null;
            List<Station> result = new ArrayList<>();
            reader.beginArray();
            while (reader.hasNext()) {
                if (result.size() >= 100000) throw new IOException();
                String[] fields = new String[keys.length];
                String tags = null, uuid = null;
                reader.beginObject();
                while (reader.hasNext()) {
                    String key = reader.nextName();
                    if (key.equals("stationuuid") && uuid == null && reader.peek() == android.util.JsonToken.STRING) {
                        uuid = reader.nextString();
                        continue;
                    }
                    if (key.equals("tags") && tags == null && reader.peek() == android.util.JsonToken.STRING) {
                        tags = reader.nextString();
                        continue;
                    }
                    int index = Arrays.asList(keys).indexOf(key);
                    if (index < 0 || fields[index] != null || reader.peek() != android.util.JsonToken.STRING) throw new IOException();
                    fields[index] = reader.nextString();
                }
                reader.endObject();
                if ((tags == null || uuid == null) && migrate) {
                    if (defaults == null) defaults = bundledMetadata();
                    String[] original = defaults.get(fields[4]);
                    if (original != null) {
                        if (tags == null) tags = original[0];
                        if (uuid == null) uuid = original[1];
                    }
                }
                Station station = new Station(fields,tags == null ? "" : tags,uuid == null ? "" : uuid);
                result.add(station);
            }
            reader.endArray();
        return result;
    }

    static void write(OutputStream out, Collection<Station> stations) throws IOException {
        JsonWriter writer = new JsonWriter(new BufferedWriter(new OutputStreamWriter(out, StandardCharsets.UTF_8)));
        writeStations(writer, stations);
        writer.flush();
    }

    private static void writeStations(JsonWriter writer, Collection<Station> stations) throws IOException {
        writer.beginArray();
        for (Station station : stations) {
            writer.beginObject();
            for (int i = 0; i < keys.length; i++) writer.name(keys[i]).value(station.values[i]);
            writer.name("tags").value(station.tags);
            writer.name("stationuuid").value(station.uuid);
            writer.endObject();
        }
        writer.endArray();
    }

    List<Station> update(List<Station> current, Station remove, List<Station> add) throws IOException {
        Map<String,Station> rows = new LinkedHashMap<>();
        Set<String> local = new HashSet<>(protectedKeys);
        for (Station station : current) rows.put(station.values[4], station);
        if (remove != null) {
            protect(local, remove);
            rows.remove(remove.values[4]);
        }
        for (Station station : add) {
            Station old = rows.put(station.values[4], station);
            if (old != null) protect(local, old);
            protect(local, station);
        }
        return save(rows, local);
    }

    boolean isLocal(Station station) {
        return protectedKeys.contains(station.values[4]) || protectedKeys.contains(identity(station))
                || (!station.uuid.isEmpty() && protectedKeys.contains("uuid:" + station.uuid));
    }

    static String identity(Station station) {
        return (station.values[1] + " " + station.values[0]).toLowerCase(Locale.ROOT);
    }

    private static void protect(Set<String> local, Station station) {
        if (!station.uuid.isEmpty()) local.add("uuid:" + station.uuid);
        local.add(identity(station));
        local.add(station.values[4]);
    }

    List<Station> refresh(List<Station> current) throws IOException {
        return merge(current, RadioBrowser.download(this));
    }

    List<Station> clear() throws IOException {
        // An absent file would restore the built-in directory on the next launch.
        List<Station> empty = save(Collections.emptyMap(), Collections.emptySet());
        protectedKeys.clear();
        return empty;
    }

    List<Station> refreshOne(List<Station> current, Station target) throws IOException {
        if (isLocal(target)) {
            MediaUsage.enterRadio();
            try {
                if (!RadioCheck.available(target.values[4])) throw new IOException();
            } finally { MediaUsage.leaveRadio(); }
            return current;
        }
        Station fresh = RadioBrowser.lookup(this, target);
        if (!fresh.values[4].equals(target.values[4]) && protectedKeys.contains(fresh.values[4])) throw new IOException();
        return merge(current, Collections.singletonList(fresh));
    }

    // Match streams first. A replacement URL for the same station is an edit.
    static int[] changes(List<Station> before, List<Station> after) {
        Map<String,Station> urls = new HashMap<>();
        for (Station s : before) urls.put(s.values[4],s);
        int same = 0, changed = 0, added = 0;
        List<Station> unmatched = new ArrayList<>();
        for (Station s : after) {
            Station old = urls.remove(s.values[4]);
            if (old == null) unmatched.add(s);
            else if (java.util.Arrays.equals(old.values,s.values) && old.tags.equals(s.tags)) same++;
            else changed++;
        }
        Map<String,Station> byId = new HashMap<>();
        for (Station s : urls.values()) if (!s.uuid.isEmpty()) byId.put(s.uuid,s);
        Iterator<Station> remaining = unmatched.iterator();
        while (remaining.hasNext()) {
            Station prior = byId.remove(remaining.next().uuid);
            if (prior != null) {
                urls.remove(prior.values[4]);
                remaining.remove();
                changed++;
            }
        }
        Map<String,Integer> names = new HashMap<>();
        for (Station s : urls.values()) names.merge(identity(s),1,Integer::sum);
        for (Station s : unmatched) {
            String key = identity(s);
            int n = names.getOrDefault(key,0);
            if (n == 0) added++;
            else {
                changed++;
                names.put(key,n-1);
            }
        }
        return new int[]{before.size(),added,changed,same,before.size()-same-changed,after.size()};
    }

    List<Station> merge(List<Station> current, List<Station> fresh) throws IOException {
        if (fresh.isEmpty()) throw new IOException();
        Map<String,Station> rows = new LinkedHashMap<>();
        Set<String> names = new HashSet<>(), ids = new HashSet<>();
        for (Station station : fresh) {
            if (isLocal(station)) continue;
            if (!station.uuid.isEmpty() && ids.contains(station.uuid)) continue;
            if (!rows.containsKey(station.values[4]) && names.add(identity(station))) {
                rows.put(station.values[4], station);
                if (!station.uuid.isEmpty()) ids.add(station.uuid);
            }
        }
        for (Station station : current) {
            if (!ids.contains(station.uuid) && !names.contains(identity(station))) rows.putIfAbsent(station.values[4], station);
        }
        return save(rows, protectedKeys);
    }

    private List<Station> save(Map<String,Station> rows, Set<String> local) throws IOException {
        if (rows.size() > 100000) throw new IOException();
        FileOutputStream out = file.startWrite();
        try {
            JsonWriter writer = new JsonWriter(new BufferedWriter(new OutputStreamWriter(out, StandardCharsets.UTF_8)));
            writer.beginObject().name("local").beginArray();
            for (String key : local) writer.value(key);
            writer.endArray().name("stations");
            writeStations(writer, rows.values());
            writer.endObject();
            writer.flush();
            file.finishWrite(out);
        } catch (Exception error) {
            file.failWrite(out);
            throw error;
        }
        protectedKeys.addAll(local);
        return new ArrayList<>(rows.values());
    }
}
