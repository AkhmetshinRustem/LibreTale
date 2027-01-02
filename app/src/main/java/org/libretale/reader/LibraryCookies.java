package org.libretale.reader;

import java.io.IOException;
import java.net.CookieHandler;
import java.net.CookieManager;
import java.net.URI;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Android's MediaHTTPService installs a process-wide cookie jar if none exists.
 * Keep automatic cookies for streaming, but never add them to requests that
 * already manage a private account jar, or save their Set-Cookie headers.
 */
final class LibraryCookies implements AutoCloseable {
    private static final ThreadLocal<Boolean> privateRequest = new ThreadLocal<>();
    private final boolean nested;

    static void install() {
        CookieHandler.setDefault(new CookieManager() {
            @Override public Map<String,List<String>> get(URI uri,Map<String,List<String>> headers)
                    throws IOException {
                return privateRequest.get()!=null ? Collections.emptyMap() : super.get(uri,headers);
            }

            @Override public void put(URI uri,Map<String,List<String>> headers) throws IOException {
                if (privateRequest.get()==null) super.put(uri,headers);
            }
        });
    }

    LibraryCookies() {
        nested=privateRequest.get()!=null;
        privateRequest.set(Boolean.TRUE);
    }

    @Override public void close() {
        if (!nested) privateRequest.remove();
    }
}
