package org.libretale.reader;

import static org.libretale.reader.AppLanguage.tr;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.StringReader;
import java.net.CookieManager;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.xml.parsers.DocumentBuilderFactory;

final class Daisy {
    static final class RequestFailure extends IOException {
        final int messageResource;
        final boolean retryable;

        RequestFailure(int messageResource, boolean retryable) {
            super(tr(messageResource));
            this.messageResource = messageResource;
            this.retryable = retryable;
        }
    }

    private static final String NS = "http://www.daisy.org/ns/daisy-online/";
    private final URL endpoint;
    private final CookieManager cookies = new CookieManager();
    private boolean browse;
    private boolean search;
    private boolean back;
    private boolean newBooks;

    Daisy(String address) throws Exception {
        String entered = address.trim();
        if (entered.matches("(?i)(https?://)?(www\\.)?av3715\\.ru/?")) {
            entered = "https://do.av3715.ru";
        }
        try {
            endpoint = new URL(entered.contains("://") ? entered : "https://" + entered);
        } catch (java.net.MalformedURLException error) {
            throw new IOException(tr(R.string.ui_check_the_server_address_for_logos_use_https));
        }
        if (!"https".equals(endpoint.getProtocol()) || endpoint.getHost().isEmpty()
                || endpoint.getUserInfo() != null || endpoint.getRef() != null) {
            throw new IOException(tr(R.string.ui_enter_the_full_https_address_of_the_library));
        }
    }

    private volatile long lastContact;
    private volatile int connectionError;
    private volatile int session;
    private long nextRenewal;
    private SavedLogin logins;
    private String server,username;

    void enableRecovery(SavedLogin saved,String address,String user) {
        server=address;
        username=user;
        lastContact=android.os.SystemClock.elapsedRealtime();
        logins=saved;
    }

    int connectionError() { return connectionError; }

    long untilIdle(long millis) {
        return Math.max(0L,millis-(android.os.SystemClock.elapsedRealtime()-lastContact));
    }

    void checkSession() throws Exception {
        call("getServiceAttributes","");
    }

    void login(String name, String password) throws Exception {
        Document response = send("logOn", tag("username", name) + tag("password", password));
        if (!confirmed(response, "logOn")) {
            throw new IOException(tr(R.string.ui_the_server_rejected_the_sign_in_check_your));
        }
        Document service = send("getServiceAttributes", "");
        List<Element> methods = elements(first(service, "supportedContentSelectionMethods"), "method");
        browse = methods.isEmpty() || methods.stream().anyMatch(method -> "BROWSE".equals(value(method)));
        newBooks = methods.isEmpty() || methods.stream().anyMatch(method -> "OUT_OF_BAND".equals(value(method)));
        search = truth(value(first(service, "supportsSearch")));
        back = truth(value(first(service, "supportsServerSideBack")));
        send("setReadingSystemAttributes", "<d:readingSystemAttributes><d:manufacturer>LibreTale</d:manufacturer>"
                + "<d:model>Android</d:model><d:version>" + BuildConfig.VERSION_NAME + "</d:version><d:config>"
                + "<d:supportsMultipleSelections>false</d:supportsMultipleSelections>"
                + "<d:preferredUILanguage>" + xml(AppLanguage.locale().getLanguage()) + "</d:preferredUILanguage>"
                + "<d:supportedContentFormats><d:contentFormat>audio/mpeg</d:contentFormat></d:supportedContentFormats>"
                + "<d:supportedContentProtectionFormats/><d:supportedMimeTypes><d:mimeType type='audio/mpeg'/></d:supportedMimeTypes>"
                + "<d:supportedInputTypes><d:input type='TEXT_ALPHANUMERIC'/><d:input type='TEXT_NUMERIC'/></d:supportedInputTypes>"
                + "<d:requiresAudioLabels>false</d:requiresAudioLabels></d:config></d:readingSystemAttributes>");
    }

    boolean canBrowse() { return browse; }
    boolean canSearch() { return search; }
    boolean canGoBack() { return back; }
    boolean hasNewBooks() { return newBooks; }
    boolean isLogos() { return endpoint.getHost().equalsIgnoreCase("do.av3715.ru"); }

    private static boolean confirmed(Document response, String operation) {
        Element result = first(response, operation + "Result");
        return truth(value(result != null ? result : first(response, operation + "Response")));
    }

    private static boolean truth(String result) {
        return "true".equals(result) || "1".equals(result);
    }

    private long questionsVersion;

    long questionsVersion() { return questionsVersion; }

    Document questions(String id, String answer) throws Exception {
        questionsVersion++;
        return call("getQuestions", "<d:userResponses><d:userResponse questionID='"
                + xml(id) + "'" + (answer.isEmpty() ? "" : " value='" + xml(answer) + "'")
                + "/></d:userResponses>");
    }

    void logout() throws Exception {
        call("logOff", "");
    }

    String positionKey(String bookId) {
        return "position/" + endpoint.toExternalForm() + "/" + bookId;
    }

    Document list(String id, int offset) throws Exception {
        return list(id, offset, 30);
    }

    private Document list(String id, int offset, int count) throws Exception {
        return call("getContentList", tag("id", id) + tag("firstItem", String.valueOf(offset))
                + tag("lastItem", String.valueOf(offset + count - 1)));
    }

    static final class BookEntry {
        final String id;
        final String title;
        final BookFacts facts;

        BookEntry(String id, String title) {
            this(id, title, BookFacts.UNKNOWN);
        }

        BookEntry(String id, String title, BookFacts facts) {
            this.id = id;
            this.title = title;
            this.facts = facts;
        }

        static BookEntry from(Element item) {
            return new BookEntry(item.getAttribute("id"), label(item, tr(R.string.ui_untitled_book)), BookFacts.fromDaisy(item));
        }
    }

    static String listReference(Document document) {
        Element reference = first(document, "contentListRef");
        if (reference == null) return "";
        String id = reference.getAttribute("id");
        return id.isEmpty() ? value(reference).trim() : id;
    }

    static ArrayList<BookEntry> inlineBooks(Document document) {
        ArrayList<BookEntry> books = new ArrayList<>();
        for (Element item : elements(first(document, "contentList"), "contentItem")) {
            if (!item.getAttribute("id").isEmpty()) books.add(BookEntry.from(item));
        }
        return books;
    }

    List<BookEntry> allBooks(String id) throws Exception {
        List<BookEntry> books = new ArrayList<>();
        java.util.Set<String> ids = new java.util.HashSet<>();
        int offset = 0;
        for (;;) {
            if (Thread.currentThread().isInterrupted()) throw new IOException(tr(R.string.ui_list_loading_was_interrupted));
            Element page = first(list(id, offset, 100), "contentList");
            if (page == null) throw new IOException(tr(R.string.ui_the_library_did_not_return_a_book_list));
            List<Element> entries = elements(page, "contentItem");
            int before = books.size();
            for (Element item : entries) {
                String contentId = item.getAttribute("id");
                if (!contentId.isEmpty() && ids.add(contentId)) {
                    books.add(BookEntry.from(item));
                }
            }
            offset += entries.size();
            if (entries.isEmpty() || books.size() == before) return books;
            try {
                if (offset >= Integer.parseInt(page.getAttribute("totalItems"))) return books;
            } catch (NumberFormatException ignored) { }
        }
    }

    Document resources(String id, boolean borrow) throws Exception {
        String content = tag("contentID", id);
        if (borrow) {
            if (!confirmed(call("issueContent", content), "issueContent")) {
                throw new IOException(tr(R.string.ui_the_library_did_not_issue_the_book));
            }
        }
        return call("getContentResources", content);
    }

    Document metadata(String id) throws Exception {
        return call("getContentMetadata", tag("contentID", id));
    }

    void returnBook(String id) throws Exception {
        if (!confirmed(call("returnContent", tag("contentID", id)), "returnContent")) {
            throw new IOException(tr(R.string.ui_the_server_did_not_remove_the_book_from));
        }
    }

    void saveAudio(URL url, boolean lkf, OutputStream destination) throws Exception {
        if (lkf) {
            downloadLkf(url, destination);
            return;
        }
        HttpURLConnection connection = audioConnection(url);
        try (InputStream input = MediaUsage.book(connection.getInputStream())) {
            byte[] bytes = new byte[32768];
            int count;
            long total = 0;
            while ((count = input.read(bytes)) != -1) {
                if (Thread.currentThread().isInterrupted()) throw new IOException(tr(R.string.ui_download_interrupted));
                total += count;
                if (total > 128L * 1024 * 1024) throw new IOException(tr(R.string.ui_the_track_exceeds_128_mb));
                destination.write(bytes, 0, count);
            }
            if (total == 0) throw new IOException(tr(R.string.ui_the_server_returned_an_empty_track));
        } finally {
            connection.disconnect();
        }
    }

    URL resource(String uri) throws Exception {
        URL url = new URL(endpoint, uri);
        if (!"https".equals(url.getProtocol()) || url.getUserInfo() != null) {
            throw new IOException(tr(R.string.ui_the_library_did_not_provide_a_secure_audio));
        }
        return url;
    }

    Map<String, List<String>> headers(URL url) throws Exception {
        return cookies.get(url.toURI(), java.util.Collections.emptyMap());
    }

    void downloadLkf(URL url, OutputStream output) throws Exception {
        try (InputStream input = openLkf(url)) {
            LkfDecoder.decode(input, output);
        }
    }

    private InputStream openLkf(URL url) throws Exception {
        HttpURLConnection connection = audioConnection(url, "bytes=0-262143");
        if (connection.getResponseCode() == 200) {
            try {
                return new java.io.FilterInputStream(MediaUsage.book(connection.getInputStream())) {
                    @Override public void close() throws IOException {
                        try { super.close(); }
                        finally { connection.disconnect(); }
                    }
                };
            } catch (IOException error) {
                connection.disconnect();
                throw error;
            }
        }
        return new LkfDownload(this, url, connection);
    }

    private HttpURLConnection audioConnection(URL url) throws Exception {
        return audioConnection(url, null);
    }

    HttpURLConnection audioConnection(URL url, String range) throws Exception {
        return resourceConnection(url, range, true);
    }

    PlaylistDurations playlist(Document resources) {
        for (Element entry : elements(resources, "resource")) {
            String local = entry.getAttribute("localURI").toLowerCase(java.util.Locale.ROOT);
            String uri = entry.getAttribute("uri");
            String mime = entry.getAttribute("mimeType");
            if (mime.isEmpty()) mime = entry.getAttribute("type");
            if (uri.isEmpty() || !(local.endsWith(".m3u") || local.endsWith(".m3u8")
                    || uri.toLowerCase(java.util.Locale.ROOT).matches(".*\\.m3u8?([?#].*)?")
                    || mime.toLowerCase(java.util.Locale.ROOT).contains("mpegurl"))) continue;
            try {
                HttpURLConnection connection = resourceConnection(resource(uri), null, false);
                try (InputStream input = MediaUsage.book(connection.getInputStream())) {
                    byte[] bytes = new byte[524289];
                    int length = 0;
                    while (length < bytes.length) {
                        int count = input.read(bytes, length, bytes.length - length);
                        if (count < 0) break;
                        length += count;
                    }
                    if (length == bytes.length) continue;
                    String text = new String(bytes, 0, length, StandardCharsets.UTF_8);
                    if (text.indexOf('\uFFFD') >= 0) {
                        text = new String(bytes, 0, length, java.nio.charset.Charset.forName("windows-1251"));
                    }
                    return PlaylistDurations.parse(text);
                } finally {
                    connection.disconnect();
                }
            } catch (Exception ignored) { }
        }
        return PlaylistDurations.parse("");
    }

    private HttpURLConnection resourceConnection(URL url, String range, boolean audioOnly) throws Exception {
        for (int hop = 0; hop < 6; hop++) {
            HttpURLConnection connection = (HttpURLConnection) url.openConnection();
            boolean handedOff = false;
            try (LibraryCookies scope = new LibraryCookies()) {
                connection.setInstanceFollowRedirects(false);
                connection.setConnectTimeout(12000);
                connection.setReadTimeout(12000);
                if (range != null) connection.setRequestProperty("Range", range);
                connection.setRequestProperty("Accept-Encoding", "identity");
                for (Map.Entry<String, List<String>> header : headers(url).entrySet()) {
                    for (String item : header.getValue()) connection.addRequestProperty(header.getKey(), item);
                }
                int code = connection.getResponseCode();
                cookies.put(url.toURI(), connection.getHeaderFields());
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String location = connection.getHeaderField("Location");
                    if (location == null) throw new IOException(tr(R.string.ui_the_server_did_not_specify_the_audio_track));
                    url = new URL(url, location);
                    if (!"https".equals(url.getProtocol()) || url.getUserInfo() != null) {
                        throw new IOException(tr(R.string.ui_the_server_redirected_audio_to_an_unsupported_address));
                    }
                    continue;
                }
                if (code == 401 || code == 403) {
                    throw new IOException(tr(R.string.ui_the_server_restricted_access_to_audio_sign_in));
                }
                if (code != 200 && !(range != null && code == 206)) {
                    throw new IOException(tr(R.string.ui_the_audio_server_returned_http) + code + ".");
                }
                String type = connection.getContentType();
                if (audioOnly && type != null) {
                    String mime = type.toLowerCase(java.util.Locale.ROOT);
                    if (mime.startsWith("text/") || mime.contains("xml") || mime.contains("json")) {
                        throw new IOException(tr(R.string.ui_the_server_returned_text_instead_of_an_audio));
                    }
                }
                handedOff = true;
                return connection;
            } finally {
                if (!handedOff) connection.disconnect();
            }
        }
        throw new IOException(tr(R.string.ui_the_server_redirected_the_audio_too_many_times));
    }

    private synchronized void renew(int previous,RequestFailure expired) throws Exception {
        if (previous!=session)return;
        long now=android.os.SystemClock.elapsedRealtime();
        if (logins==null || now<nextRenewal)throw expired;
        nextRenewal=now+60000;
        for (SavedLogin.Account account:logins.accounts()) {
            if (!server.equals(account.address) || !username.equals(account.name) || !logins.active(account))continue;
            String secret;
            try { secret=logins.password(account); }
            catch(Exception unavailable) { throw expired; }
            if (secret.isEmpty() || !logins.active(account))throw expired;
            cookies.getCookieStore().removeAll();
            login(username,secret);
            session++;
            return;
        }
        throw expired;
    }

    private Document call(String operation, String arguments) throws Exception {
        int previous=session;
        try {
            Document result;
            try {
                result=send(operation,arguments);
            } catch(RequestFailure expired) {
                if (expired.messageResource!=R.string.ui_the_session_expired_sign_in_again
                        || !operation.startsWith("get"))throw expired;
                renew(previous,expired);
                result=send(operation,arguments);
            }
            connectionError=0;
            return result;
        } catch(RequestFailure error) {
            if(error.retryable || error.messageResource==R.string.ui_the_session_expired_sign_in_again
                    || error.messageResource==R.string.ui_the_server_rejected_the_sign_in_check_your)
                connectionError=error.messageResource;
            throw error;
        } catch(java.net.SocketTimeoutException error) {
            connectionError=R.string.ui_the_library_did_not_respond_in_time;
            throw error;
        } catch(java.net.UnknownHostException error) {
            connectionError=R.string.ui_the_library_address_could_not_be_found;
            throw error;
        } catch(javax.net.ssl.SSLException error) {
            connectionError=R.string.ui_secure_connection_error;
            throw error;
        } finally {
            lastContact=android.os.SystemClock.elapsedRealtime();
        }
    }

    private Document send(String operation, String arguments) throws Exception {
        String soap = "<s:Envelope xmlns:s='http://schemas.xmlsoap.org/soap/envelope/' xmlns:d='"
                + NS + "'><s:Body><d:" + operation + ">" + arguments + "</d:" + operation + "></s:Body></s:Envelope>";
        byte[] body = soap.getBytes(StandardCharsets.UTF_8);
        HttpURLConnection connection = (HttpURLConnection) endpoint.openConnection();
        try (LibraryCookies scope = new LibraryCookies()) {
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(20000);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestMethod("POST");
            connection.setRequestProperty("Content-Type", "text/xml; charset=utf-8");
            connection.setRequestProperty("SOAPAction", "\"" + NS + operation + "\"");
            for (Map.Entry<String, List<String>> header : headers(endpoint).entrySet()) {
                for (String item : header.getValue()) connection.addRequestProperty(header.getKey(), item);
            }
            connection.setDoOutput(true);
            connection.setFixedLengthStreamingMode(body.length);
            try (OutputStream output = connection.getOutputStream()) { output.write(body); }
            int status = connection.getResponseCode();
            cookies.put(endpoint.toURI(), connection.getHeaderFields());
            if (status >= 300 && status < 400) {
                throw new RequestFailure(R.string.ui_the_server_redirected_the_request_enter_the_final, false);
            }
            try (InputStream input = status >= 400 ? connection.getErrorStream() : MediaUsage.book(connection.getInputStream())) {
                if (input == null) throw responseFailure(operation, status);
                DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
                factory.setNamespaceAware(true);
                javax.xml.parsers.DocumentBuilder builder = factory.newDocumentBuilder();
                builder.setEntityResolver((publicId, systemId) -> new InputSource(new StringReader("")));
                java.io.ByteArrayOutputStream data = new java.io.ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (data.size() + count > 4 * 1024 * 1024) {
                        throw new RequestFailure(R.string.ui_the_library_response_is_too_large, false);
                    }
                    data.write(buffer, 0, count);
                }
                byte[] payload = data.toByteArray();
                String xml = new String(payload, StandardCharsets.UTF_8);
                if (xml.indexOf('\0') >= 0 || xml.contains("<!DOCTYPE")) throw responseFailure(operation, status);
                Document document;
                try {
                    document = builder.parse(new InputSource(new StringReader(xml)));
                } catch (org.xml.sax.SAXException error) {
                    throw responseFailure(operation, status);
                }
                Element fault = first(document, "Fault");
                if (fault != null || status >= 400) {
                    String faultCode = faultCode(first(fault, "faultcode"));
                    String faultSubcode = faultCode(first(first(fault, "Subcode"), "Value"));
                    if (!"logOn".equals(operation) && (first(document, "noActiveSession") != null
                            || "noActiveSession".equals(faultCode) || "noActiveSession".equals(faultSubcode))) {
                        throw new RequestFailure(R.string.ui_the_session_expired_sign_in_again, false);
                    }
                    if (fault != null && (status < 400 || (status == 500 && "Client".equals(faultCode)))) {
                        throw new RequestFailure(R.string.library_request_rejected, false);
                    }
                    throw responseFailure(operation, status);
                }
                if (first(document, operation + "Response") == null) {
                    throw new RequestFailure(R.string.ui_the_library_returned_an_unexpected_response, false);
                }
                return document;
            }
        } catch (RequestFailure | java.net.SocketTimeoutException | java.net.UnknownHostException
                 | javax.net.ssl.SSLException error) {
            throw error;
        } catch (IOException error) {
            throw new RequestFailure(R.string.library_connection_interrupted, true);
        } finally {
            connection.disconnect();
        }
    }

    private static String faultCode(Element node) {
        String value = value(node).trim();
        return value.substring(value.lastIndexOf(':') + 1);
    }

    private static RequestFailure responseFailure(String operation, int status) {
        if (status == 401) {
            return new RequestFailure("logOn".equals(operation)
                    ? R.string.ui_the_server_rejected_the_sign_in_check_your
                    : R.string.ui_the_session_expired_sign_in_again, false);
        }
        if (status == 403) return new RequestFailure(R.string.library_access_denied, false);
        if (status == 404) return new RequestFailure(R.string.library_resource_missing, false);
        if (status == 408) return new RequestFailure(R.string.ui_the_library_did_not_respond_in_time, true);
        if (status == 429) return new RequestFailure(R.string.library_too_many_requests, true);
        if (status >= 500) return new RequestFailure(R.string.library_server_error, true);
        return new RequestFailure(status >= 400 ? R.string.library_request_rejected
                : R.string.ui_the_library_returned_an_unexpected_response, false);
    }

    static List<Element> elements(Node node, String name) {
        List<Element> result = new ArrayList<>();
        if (node == null) return result;
        NodeList nodes = node instanceof Document ? ((Document) node).getElementsByTagNameNS("*", name)
                : ((Element) node).getElementsByTagNameNS("*", name);
        for (int i = 0; i < nodes.getLength(); i++) result.add((Element) nodes.item(i));
        return result;
    }

    static Element first(Node node, String name) {
        List<Element> found = elements(node, name);
        return found.isEmpty() ? null : found.get(0);
    }

    static String value(Node node) {
        return node == null ? "" : node.getTextContent().trim();
    }

    static String label(Element element, String fallback) {
        String text = value(first(first(element, "label"), "text"));
        return text.isEmpty() ? fallback : text;
    }

    private static String tag(String name, String value) { return "<d:" + name + ">" + xml(value) + "</d:" + name + ">"; }

    private static String xml(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("'", "&apos;").replace("\"", "&quot;");
    }
}
