package org.libretale.reader;

import android.content.Context;
import android.net.http.*;
import java.net.URL;
import java.nio.ByteBuffer;
import java.util.Map;
import java.util.concurrent.*;

/** Shared Android HTTP stack. A request does not occupy a Java thread while waiting. */
@android.annotation.TargetApi(34)
final class RadioHttp implements RadioCheck.Transport {
    private static RadioHttp instance;
    private final HttpEngine engine;
    private final ScheduledThreadPoolExecutor callbacks = new ScheduledThreadPoolExecutor(2);

    static synchronized RadioHttp get(Context app) {
        if (instance == null) instance = new RadioHttp(app);
        return instance;
    }

    private RadioHttp(Context app) {
        engine = new HttpEngine.Builder(app).setUserAgent("LibreTale/" + BuildConfig.VERSION_NAME).build();
        callbacks.setRemoveOnCancelPolicy(true);
    }

    @Override public Future<Boolean> submit(String url,BlockingQueue<Future<Boolean>> queue) {
        Check check = new Check();
        UrlRequest request = engine.newUrlRequestBuilder(url,callbacks,check)
                .setCacheDisabled(true).setPriority(UrlRequest.REQUEST_PRIORITY_LOWEST).build();
        ScheduledFuture<?> deadline = callbacks.schedule(() -> check.result.complete(false),15,TimeUnit.SECONDS);
        check.result.whenComplete((ok,error) -> {
            deadline.cancel(false);
            try { request.cancel(); }
            finally { queue.add(check.result); }
        });
        try { request.start(); }
        catch (RuntimeException failure) { check.result.completeExceptionally(failure); }
        return check.result;
    }

    private static final class Check implements UrlRequest.Callback {
        final CompletableFuture<Boolean> result = new CompletableFuture<>();
        String type;
        int redirects;

        @Override public void onRedirectReceived(UrlRequest request,UrlResponseInfo info,String next) throws Exception {
            URL url = new URL(next);
            if (++redirects > 5 || !"https".equals(url.getProtocol()) || url.getUserInfo() != null)
                result.complete(false);
            else request.followRedirect();
        }

        @Override public void onResponseStarted(UrlRequest request,UrlResponseInfo info) {
            int code = info.getHttpStatusCode();
            if (code < 200 || code >= 300) { result.complete(false); return; }
            for (Map.Entry<String,String> header : info.getHeaders().getAsList())
                if ("content-type".equalsIgnoreCase(header.getKey())) type = header.getValue();
            request.read(ByteBuffer.allocateDirect(512));
        }

        @Override public void onReadCompleted(UrlRequest request,UrlResponseInfo info,ByteBuffer data) {
            data.flip();
            byte[] bytes = new byte[data.remaining()];
            data.get(bytes);
            result.complete(RadioCheck.validResponse(type,bytes,bytes.length));
        }

        @Override public void onSucceeded(UrlRequest request,UrlResponseInfo info) { result.complete(false); }
        @Override public void onFailed(UrlRequest request,UrlResponseInfo info,HttpException error) { result.complete(false); }
        @Override public void onCanceled(UrlRequest request,UrlResponseInfo info) { result.complete(false); }
    }
}
