package org.libretale.reader;

import android.text.Html;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.CookieManager;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class LogosReviews {
    private static final String HOST = "https://www.av3715.ru";
    private static final Charset WINDOWS_1251 = Charset.forName("windows-1251");
    private static final Pattern CARD = Pattern.compile(
            "https://(?:www\\.)?av3715\\.ru/library/book\\.php\\?id=(\\d+)");
    private static final Pattern CONTENT_ID = Pattern.compile("b?(\\d+)");
    private static final String CELL = "</b>\\s*</td>\\s*<td[^>]*>\\s*(?:&nbsp;\\s*)?";
    private static final Pattern SIZE = Pattern.compile("<b>\\s*Размер\\s*" + CELL + "([\\d.,]+)\\s*(?:&nbsp;\\s*)?(?:MB|МБ)", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern DURATION = Pattern.compile("<b>\\s*Время\\s*" + CELL + "([\\d:]+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern ANNOTATION = Pattern.compile(
            "<td\\b[^>]*>\\s*<(?:b|strong)\\b[^>]*>\\s*(?:Аннотация|Описание)(?:\\s+книги)?\\s*:?\\s*</(?:b|strong)>"
                    + "\\s*:?\\s*</td>\\s*<td\\b[^>]*>(.*?)</td>",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.DOTALL);
    private static final String PRIVATE_CARD = "Карточка книги доступна только зарегистрированным читателям";
    private static final Pattern REVIEW_TABLE = Pattern.compile("Комментарии и оценки читателей\\s*</h4>\\s*<table[^>]*>(.*?)</table>", Pattern.DOTALL);
    private static final Pattern RATING = Pattern.compile("Оценка книги:\\s*<strong>(.*?)</strong>", Pattern.DOTALL);
    private static final Pattern WRITER = Pattern.compile("<b>(.*?)</b>", Pattern.DOTALL);
    private static final Pattern COMMENT = Pattern.compile("<div[^>]*font-style\\s*:\\s*italic[^>]*>(.*?)</div>", Pattern.DOTALL);
    private static final Pattern POPULAR_BOOKS = Pattern.compile(
            "<h3\\b[^>]*>\\s*Популярные\\s+книги\\s*</h3>\\s*<table\\b[^>]*>(.*?)</table>",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.DOTALL);
    private static final Pattern BOOK_ROW = Pattern.compile(
            "<tr\\b[^>]*>\\s*<td\\b[^>]*>\\s*\\d+\\s*</td>\\s*<td\\b[^>]*>\\s*"
                    + "<a\\b[^>]*\\bhref\\s*=\\s*['\"]?(?:/library/|\\./)?book\\.php\\?id=(\\d+)['\"]?(?=[\\s>])[^>]*>"
                    + "(.*?)</a>\\s*</td>\\s*<td\\b[^>]*>\\s*\\d+\\s*</td>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    private final CookieManager cookies = new CookieManager();
    private boolean authenticated;

    static boolean supports(String url) { return CARD.matcher(url).matches(); }

    static String cardFor(String contentId) {
        Matcher match = CONTENT_ID.matcher(contentId);
        return match.matches() ? HOST + "/library/book.php?id=" + match.group(1) : "";
    }

    List<Daisy.BookEntry> popularBooks() throws Exception {
        String path = "/library/stat.php";
        try {
            return parsePopularBooks(exchange(new URL(HOST + path), null, 3));
        } catch (IOException error) {
            if (Thread.currentThread().isInterrupted()) throw error;
            return parsePopularBooks(exchange(new URL("https://av3715.ru" + path), null, 3));
        }
    }

    static List<Daisy.BookEntry> parsePopularBooks(String page) throws IOException {
        Matcher table = POPULAR_BOOKS.matcher(page);
        if (!table.find()) throw new IOException("На сайте отсутствует таблица популярных книг.");
        Matcher rows = BOOK_ROW.matcher(table.group(1));
        ArrayList<Daisy.BookEntry> books = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        while (rows.find()) {
            String id = rows.group(1);
            String title = plain(rows.group(2));
            if (title.isEmpty() || !seen.add(id)) continue;
            books.add(new Daisy.BookEntry(id, title));
        }
        if (books.isEmpty()) throw new IOException("В таблице популярных книг нет записей.");
        return books;
    }

    Result read(String address, String login, String password) throws Exception {
        Matcher match = CARD.matcher(address);
        if (!match.matches()) throw new IOException("Логос не передал адрес карточки.");
        if (!authenticated) signIn(login, password);
        String card = exchange("/library/book.php?id=" + match.group(1), null);
        if (card.contains(PRIVATE_CARD)) {
            cookies.getCookieStore().removeAll();
            signIn(login, password);
            card = exchange("/library/book.php?id=" + match.group(1), null);
        }
        if (!card.contains("<b>Название</b>")) throw new IOException("Карточка книги недоступна.");
        return parse(card);
    }

    String readDescription(String address, String login, String password) throws Exception {
        Matcher match = CARD.matcher(address);
        if (!match.matches()) return "";
        String path = "/library/book.php?id=" + match.group(1);
        String card = exchange(path, null);
        if (card.contains(PRIVATE_CARD) && !login.isEmpty() && !password.isEmpty()) {
            signIn(login, password);
            card = exchange(path, null);
        }
        return parseDescription(card);
    }

    static String parseDescription(String card) {
        Matcher annotation = ANNOTATION.matcher(card);
        if (!annotation.find()) return "";
        return BookDescription.htmlDescription(annotation.group(1));
    }

    private void signIn(String login, String password) throws Exception {
        authenticated = false;
        if (login.isEmpty() || password.isEmpty()) throw new IOException("Войдите в библиотеку, чтобы получить данные книги.");
        String body = "email=" + URLEncoder.encode(login, "UTF-8") + "&pass=" + URLEncoder.encode(password, "UTF-8")
                + "&submit=" + URLEncoder.encode("Войти", "UTF-8");
        exchange("/library/reception/index/login", body);
        authenticated = true;
    }

    private String exchange(String path, String body) throws Exception {
        return exchange(new URL(HOST + path), body, 0);
    }

    private String exchange(URL address, String body, int redirects) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) address.openConnection();
        try (LibraryCookies scope = new LibraryCookies()) {
            connection.setConnectTimeout(8000);
            connection.setReadTimeout(8000);
            connection.setInstanceFollowRedirects(false);
            for (Map.Entry<String, List<String>> header : cookies.get(address.toURI(), Collections.emptyMap()).entrySet()) {
                connection.setRequestProperty(header.getKey(), String.join("; ", header.getValue()));
            }
            if (body != null) {
                byte[] form = body.getBytes(StandardCharsets.UTF_8);
                connection.setRequestMethod("POST");
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
                connection.setFixedLengthStreamingMode(form.length);
                try (java.io.OutputStream output = connection.getOutputStream()) { output.write(form); }
            }
            int code = connection.getResponseCode();
            cookies.put(address.toURI(), connection.getHeaderFields());
            if (body != null && (code == 301 || code == 302 || code == 303)) return "";
            if (redirects > 0 && (code == 301 || code == 302 || code == 303 || code == 307 || code == 308)) {
                String location = connection.getHeaderField("Location");
                if (location == null) throw new IOException("Сайт не указал адрес перенаправления.");
                URL next = new URL(address, location);
                String host = next.getHost().toLowerCase(Locale.ROOT);
                if (!"https".equals(next.getProtocol()) || next.getUserInfo() != null
                        || !(host.equals("av3715.ru") || host.equals("www.av3715.ru"))
                        || !next.getPath().startsWith("/library/")) {
                    throw new IOException("Сайт перенаправил на неподдерживаемый адрес.");
                }
                connection.disconnect();
                return exchange(next, null, redirects - 1);
            }
            if (code != 200) throw new IOException("Логос вернул HTTP " + code);
            if (body != null) return "";
            try (InputStream input = connection.getInputStream()) {
                ByteArrayOutputStream output = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                for (int count; (count = input.read(buffer)) != -1; ) {
                    if (output.size() + count > 524_288) throw new IOException("Ответ сайта слишком большой.");
                    output.write(buffer, 0, count);
                }
                byte[] bytes = output.toByteArray();
                String prefix = new String(bytes, 0, Math.min(bytes.length, 1024), StandardCharsets.US_ASCII);
                String meta = prefix.toLowerCase(Locale.ROOT);
                String header = String.valueOf(connection.getContentType()).toLowerCase(Locale.ROOT);
                boolean utf8 = meta.contains("utf-8") || (!meta.contains("windows-1251") && header.contains("utf-8"));
                return new String(bytes, utf8 ? StandardCharsets.UTF_8 : WINDOWS_1251);
            }
        } finally {
            connection.disconnect();
        }
    }

    static Result parse(String card) {
        Matcher size = SIZE.matcher(card);
        long bytes = 0;
        if (size.find()) try {
            bytes = Math.round(Double.parseDouble(size.group(1).replace(',', '.')) * 1_048_576);
        } catch (NumberFormatException ignored) { }
        Matcher duration = DURATION.matcher(card);
        long durationMillis = duration.find() ? PlaybackTime.parseMillis(duration.group(1)) : 0;
        Matcher table = REVIEW_TABLE.matcher(card);
        int votes = 0;
        int points = 0;
        List<String> comments = new ArrayList<>();
        if (table.find()) {
            for (String review : table.group(1).split("(?i)<tr\\b[^>]*>")) {
                int score = rating(extract(RATING, review));
                if (score > 0) {
                    votes++;
                    points += score;
                }
                String comment = extract(COMMENT, review);
                if (!comment.isEmpty()) {
                    String writer = extract(WRITER, review);
                    comments.add(writer.isEmpty() ? comment : writer + "\n" + comment);
                }
            }
        }
        return new Result(new BookFacts(durationMillis, bytes), points, votes, comments);
    }

    private static String extract(Pattern pattern, String html) {
        Matcher match = pattern.matcher(html);
        return match.find() ? plain(match.group(1)) : "";
    }

    private static String plain(String html) {
        return Html.fromHtml(html, Html.FROM_HTML_MODE_COMPACT).toString().trim();
    }

    private static int rating(String label) {
        switch (label) {
            case "Отлично": return 5;
            case "Хорошо": return 4;
            case "Средне": return 3;
            case "Плохо": return 2;
            case "Отвратительно": return 1;
            default: return 0;
        }
    }

    static final class Result {
        final BookFacts facts;
        final int points;
        final int votes;
        final List<String> comments;

        Result(BookFacts facts, int points, int votes, List<String> comments) {
            this.facts = facts;
            this.points = points;
            this.votes = votes;
            this.comments = comments;
        }
    }
}
