package org.libretale.reader;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

final class PopularRanking {
    private static final long MAX_AGE = TimeUnit.DAYS.toMillis(1);

    final List<Daisy.BookEntry> books;
    private final long timestamp;

    private PopularRanking(List<Daisy.BookEntry> books, long timestamp) {
        this.books = books;
        this.timestamp = timestamp;
    }

    boolean fresh() {
        long age = System.currentTimeMillis() - timestamp;
        return !books.isEmpty() && age >= 0 && age < MAX_AGE;
    }

    static PopularRanking load() throws Exception {
        return new PopularRanking(new LogosReviews().popularBooks(), System.currentTimeMillis());
    }

    static ArrayList<Daisy.BookEntry> readSnapshot(InputStream input) throws IOException {
        ArrayList<Daisy.BookEntry> books = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
            for (String line; (line = reader.readLine()) != null; ) {
                if (line.startsWith("#") || line.isEmpty()) continue;
                String[] fields = line.split("\t", 2);
                if (fields.length != 2 || !fields[0].matches("\\d+") || fields[1].trim().isEmpty()) {
                    throw new IOException("Invalid book in the bundled ranking");
                }
                books.add(new Daisy.BookEntry(fields[0], fields[1]));
            }
        }
        return books;
    }

    static PopularRanking restore(String encoded) {
        try {
            JSONObject cache = new JSONObject(encoded);
            JSONArray rows = cache.getJSONArray("books");
            ArrayList<Daisy.BookEntry> books = new ArrayList<>();
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.getJSONObject(i);
                books.add(new Daisy.BookEntry(row.getString("id"), row.getString("title"),
                        new BookFacts(row.optLong("duration"), 0)));
            }
            return new PopularRanking(books, cache.getLong("timestamp"));
        } catch (org.json.JSONException error) {
            return new PopularRanking(new ArrayList<>(), 0);
        }
    }

    String encode() {
        try {
            JSONArray rows = new JSONArray();
            for (Daisy.BookEntry book : books) {
                rows.put(new JSONObject().put("id", book.id).put("title", book.title).put("duration", book.facts.duration));
            }
            return new JSONObject().put("books", rows).put("timestamp", timestamp).toString();
        } catch (org.json.JSONException error) {
            throw new IllegalStateException(error);
        }
    }
}
