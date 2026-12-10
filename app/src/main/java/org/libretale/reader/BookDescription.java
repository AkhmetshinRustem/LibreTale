package org.libretale.reader;

import static org.libretale.reader.AppLanguage.tr;

import org.json.JSONArray;
import org.json.JSONObject;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.Arrays;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class BookDescription {
    private static final String WIKI = "https://ru.wikipedia.org";
    private static final String OPEN_LIBRARY = "https://openlibrary.org";
    private static final String FANTLAB_API = "https://api.fantlab.ru";
    private static final Pattern FANTLAB_ANNOTATION = Pattern.compile(
            "(?is)\\bid=\"annotation-unit\"[^>]*>(?:(?!\\bid=\"[^\"]+-unit\").){0,4096}?"
                    + "<span\\b[^>]*\\bitemprop=\"description\"[^>]*>(.*?)</span>");

    final String text;
    final String source;
    final String url;
    final boolean wikipedia;

    private BookDescription(String text, String source, String url, boolean wikipedia) {
        this.text = text;
        this.source = source;
        this.url = url;
        this.wikipedia = wikipedia;
    }

    enum Source {
        CATALOG, LIBRARY_CARD, FANTLAB, WIKIPEDIA, OPEN_LIBRARY
    }

    static BookDescription find(Source source, Daisy library, String id, String title, String author,
                                String bookSite, String login, String password) throws Exception {
        if (source == Source.CATALOG) return catalog(library, id, bookSite);
        if (source == Source.LIBRARY_CARD) {
            if (!LogosReviews.supports(bookSite)) return null;
            String description = new LogosReviews().readDescription(bookSite, login, password);
            return description.isEmpty() ? null : new BookDescription(description, tr(R.string.ui_library_book_page), bookSite, false);
        }

        int separator = title.indexOf(" - ");
        if (author.isEmpty() && separator > 0 && hasReaderSuffix(title)) author = title.substring(0, separator);
        String work = workTitle(title, author);
        if (work.isEmpty() || author.trim().isEmpty()) return null;
        switch (source) {
            case FANTLAB: return fantlab(work, author);
            case WIKIPEDIA: return wikipedia(work, author);
            case OPEN_LIBRARY: return openLibrary(work, author);
            default: throw new AssertionError(source);
        }
    }

    private static BookDescription catalog(Daisy library, String id, String bookSite) throws Exception {
        if (library == null) return null;
        Document metadata = library.metadata(id);
        for (String field : new String[]{"description", "abstract", "annotation", "summary"}) {
            for (Element element : Daisy.elements(metadata, field)) {
                String value = Daisy.value(element);
                String description = value.matches("(?s).*<[/a-zA-Z][^>]*>.*")
                        ? htmlDescription(value) : descriptionText(value);
                if (!description.isEmpty()) return new BookDescription(description, tr(R.string.ui_library_catalog),
                        LogosReviews.supports(bookSite) ? bookSite : "", false);
            }
        }
        return null;
    }

    private static BookDescription fantlab(String title, String author) throws Exception {
        JSONArray matches = getJson(FANTLAB_API + "/search-works?q=" + encode(title)).optJSONArray("matches");
        if (matches == null) return null;
        String key = normalized(title);
        int alternative = 0;
        int exact = 0;
        for (int i = 0; i < matches.length(); i++) {
            JSONObject match = matches.optJSONObject(i);
            if (match == null || !sameAuthor(author, match.optString("all_autor_rusname"))) continue;
            int id = match.optInt("work_id");
            if (id <= 0) continue;
            if (key.equals(normalized(match.optString("rusname"))) || key.equals(normalized(match.optString("name")))) {
                // Multiple exact records may represent different kinds of works with the same title.
                if (exact != 0 && exact != id) return null;
                exact = id;
            } else if (alternative == 0 && key.equals(normalized(match.optString("altname")))) {
                alternative = id;
            }
        }
        int id = exact != 0 ? exact : alternative;
        if (id == 0 || Thread.currentThread().isInterrupted()) return null;
        String url = "https://fantlab.ru/work" + id;
        try {
            String annotation = fantlabAnnotation(getBody(url));
            if (!annotation.isEmpty()) {
                String description = htmlDescription(annotation);
                if (!description.isEmpty()) return new BookDescription(description, "ФантЛаб", url, false);
            }
        } catch (IOException ignored) { }
        if (Thread.currentThread().isInterrupted()) return null;
        JSONObject work = getJson(FANTLAB_API + "/work/" + id);
        if (work.optInt("work_id") != id || work.isNull("work_description")) return null;
        String description = htmlDescription(work.optString("work_description"));
        if (description.isEmpty()) return null;
        String credit = work.isNull("work_description_author") ? "" : htmlDescription(
                work.optString("work_description_author").replaceAll("(?i)\\[/?(?:user|url)(?:=[^\\]]+)?\\]", ""));
        String source = credit.isEmpty() ? "ФантЛаб" : "ФантЛаб · " + credit;
        return new BookDescription(description, source, url, false);
    }

    static String fantlabAnnotation(String page) {
        Matcher annotation = FANTLAB_ANNOTATION.matcher(page);
        return annotation.find() ? annotation.group(1) : "";
    }

    private static BookDescription wikipedia(String title, String author) throws Exception {
        String request = WIKI + "/w/api.php?action=query&format=json&formatversion=2"
                + "&redirects=1&prop=extracts%7Cinfo&inprop=url&exintro=1&explaintext=1&exlimit=7";
        String titles = title + "|" + title + " (роман)|" + title + " (книга)|" + title + " (повесть)|"
                + title + " (рассказ)|" + title + " (сборник)|" + title + " (пьеса)";
        BookDescription exact = wikipediaResult(getJson(request + "&titles=" + encode(titles)), title, author);
        if (exact != null || Thread.currentThread().isInterrupted()) return exact;
        String search = "\"" + title.replace('"', ' ') + "\" " + String.join(" ", authorWords(author));
        return wikipediaResult(getJson(request + "&generator=search&gsrnamespace=0&gsrlimit=5&gsrsearch="
                + encode(search)), title, author);
    }

    private static BookDescription wikipediaResult(JSONObject response, String title, String author) {
        JSONObject query = response.optJSONObject("query");
        JSONArray pages = query == null ? null : query.optJSONArray("pages");
        for (int i = 0; pages != null && i < pages.length(); i++) {
            JSONObject page = pages.optJSONObject(i);
            if (page == null || page.has("missing")) continue;
            String pageTitle = page.optString("title");
            String name = normalized(pageTitle.replaceFirst(
                    "(?iu)\\s*\\((?:роман|книга|повесть|рассказ|сборник|пьеса|поэма)(?:[ ,][^()]*)?\\)$", ""));
            String description = descriptionText(page.optString("extract"));
            String url = page.optString("fullurl");
            boolean sameTitle = normalized(pageTitle).equals(normalized(title)) || name.equals(normalized(title));
            String introduction = normalized(description);
            boolean literary = (" " + introduction + " ").matches(".* (?:роман|книг|повест|рассказ|сборник|пьес|произведени|поэм)\\p{L}* .*");
            if (sameTitle && literary && authorMatches(author, description, true)
                    && url.startsWith(WIKI + "/wiki/")) {
                return new BookDescription(description, tr(R.string.ui_wikipedia_introduction), url, true);
            }
        }
        return null;
    }

    private static BookDescription openLibrary(String title, String author) throws Exception {
        JSONObject result = getJson(OPEN_LIBRARY + "/search.json?title=" + encode(title)
                + "&fields=key,title,author_name,editions,editions.key,editions.title&limit=8&lang=ru");
        JSONArray docs = result.optJSONArray("docs");
        for (int i = 0; docs != null && i < docs.length(); i++) {
            JSONObject book = docs.optJSONObject(i);
            if (Thread.currentThread().isInterrupted()) return null;
            if (book == null) continue;
            JSONObject editions = book.optJSONObject("editions");
            JSONArray editionDocs = editions == null ? null : editions.optJSONArray("docs");
            JSONObject edition = editionDocs == null ? null : editionDocs.optJSONObject(0);
            boolean editionMatches = edition != null && normalized(title).equals(normalized(edition.optString("title")));
            if (!normalized(title).equals(normalized(book.optString("title"))) && !editionMatches) continue;
            JSONArray authors = book.optJSONArray("author_name");
            if (!matchesAnyAuthor(author, authors)) continue;
            String path = book.optString("key");
            if (!path.matches("/works/OL[0-9]+W")) continue;
            if (editionMatches) {
                String editionPath = edition.optString("key");
                if (editionPath.matches("/books/OL[0-9]+M")) {
                    try {
                        BookDescription description = openLibraryDescription(editionPath);
                        if (description != null) return description;
                    } catch (IOException ignored) { }
                }
            }
            BookDescription description = openLibraryDescription(path);
            if (description != null) return description;
        }
        return null;
    }

    private static BookDescription openLibraryDescription(String path) throws Exception {
        Object raw = getJson(OPEN_LIBRARY + path + ".json").opt("description");
        if (raw instanceof JSONObject) raw = ((JSONObject) raw).opt("value");
        String description = raw instanceof String ? descriptionText((String) raw) : "";
        return description.isEmpty() ? null : new BookDescription(description, "Open Library", OPEN_LIBRARY + path, false);
    }

    private static boolean matchesAnyAuthor(String expected, JSONArray candidates) {
        for (int i = 0; candidates != null && i < candidates.length(); i++) {
            if (sameAuthor(expected, candidates.optString(i))) return true;
        }
        return false;
    }

    private static boolean sameAuthor(String expected, String candidate) {
        String[] expectedWords = authorWords(expected);
        String[] candidateWords = authorWords(candidate);
        int required = Math.min(2, Math.min(expectedWords.length, candidateWords.length));
        return required > 0 && Arrays.stream(expectedWords).distinct()
                .filter(word -> Arrays.asList(candidateWords).contains(word)).count() >= required;
    }

    private static boolean authorMatches(String author, String text, boolean inflected) {
        String haystack = " " + normalized(text) + " ";
        for (String part : authorWords(author)) {
            if (haystack.contains(" " + part + " ")) return true;
            if (inflected && haystack.matches("(?s).* " + part + "(?:а|у|ом|ем|е|ой|ы|и)? .*")) return true;
        }
        return false;
    }

    private static String[] authorWords(String author) {
        String[] words = normalized(author).split(" ");
        return Arrays.stream(words)
                .filter(word -> word.length() >= 3 && !word.matches(".*(?:ович|евич|овна|евна)$"))
                .toArray(String[]::new);
    }

    private static boolean hasReaderSuffix(String title) {
        int parenthesis = title.lastIndexOf('(');
        if (parenthesis <= 0 || !title.endsWith(")")) return false;
        String suffix = title.substring(parenthesis + 1, title.length() - 1).trim();
        return suffix.matches("(?iu)(?:читает|диктор|чтец)(?:\\s+|:\\s*).+")
                || suffix.matches("\\p{Lu}[\\p{L}-]+(?:\\s+\\p{Lu}\\.?){1,2}")
                || suffix.matches("(?:\\p{Lu}\\.\\s*){1,2}\\p{Lu}[\\p{L}-]+");
    }

    static String workTitle(String title, String author) {
        String[] parts = title.split("\\s+[-–—]\\s+", 2);
        if (parts.length == 2 && !author.isEmpty() && authorMatches(author, parts[0], false)) title = parts[1];
        title = title.trim();
        if (hasReaderSuffix(title)) title = title.substring(0, title.lastIndexOf('('));
        return title.replaceFirst("^\\s*\\d+\\.\\s+(?=\\S)", "").replace('|', ' ').trim();
    }

    private static String normalized(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFC).toLowerCase(Locale.ROOT).replace('ё', 'е')
                .replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
    }

    static String descriptionText(String value) {
        return value.replace("\r\n", "\n").replace('\r', '\n').trim();
    }

    static String htmlDescription(String value) {
        return descriptionText(android.text.Html.fromHtml(value, android.text.Html.FROM_HTML_MODE_LEGACY)
                .toString().replace('\u00a0', ' '));
    }

    private static String encode(String value) throws IOException {
        return URLEncoder.encode(value, "UTF-8");
    }

    private static JSONObject getJson(String address) throws Exception {
        return new JSONObject(getBody(address));
    }

    private static String getBody(String address) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(address).openConnection();
        try {
            connection.setConnectTimeout(5_000);
            connection.setReadTimeout(address.startsWith(FANTLAB_API + "/") ? 12_000 : 5_000);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("User-Agent", "LibreTale/0.8 (Android audiobook reader)");
            if (connection.getResponseCode() != 200) throw new IOException("Description source unavailable");
            try (InputStream input = connection.getInputStream(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[4096];
                for (int count; (count = input.read(buffer)) >= 0; ) {
                    if (Thread.currentThread().isInterrupted() || output.size() + count > 1_048_576) {
                        throw new IOException("Description request stopped");
                    }
                    output.write(buffer, 0, count);
                }
                return new String(output.toByteArray(), StandardCharsets.UTF_8);
            }
        } finally {
            connection.disconnect();
        }
    }
}
