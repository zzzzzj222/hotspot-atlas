package io.hotspots.source;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodySubscriber;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;

/** 仅由服务端已配置的采集器构造请求，禁止跟随重定向。 */
@FunctionalInterface
interface FeedHttp {
    int MB = 1024 * 1024;
    record Reply(int status, String session, byte[] body) {
        byte[] checked() throws IOException {
            if (status != 200) throw new IOException("数据源响应 HTTP " + status);
            return body;
        }
    }

    Reply send(HttpRequest request, int maxBytes) throws Exception;

    default Reply get(URI uri, int maxBytes) throws Exception {
        return send(HttpRequest.newBuilder(uri).GET().build(), maxBytes);
    }

    static FeedHttp create(HttpClient client, String userAgent) {
        return (request, limit) -> {
            HttpRequest outbound = HttpRequest.newBuilder(request, (k, v) -> true)
                    .timeout(Duration.ofSeconds(30)).setHeader("User-Agent", userAgent).build();
            var call = client.sendAsync(outbound, info -> new LimitedBody(limit));
            try {
                // 对完整响应设置上限，包括已收到响应头但正文迟迟未结束的情况。
                var result = call.get(35, TimeUnit.SECONDS);
                return new Reply(result.statusCode(),
                        result.headers().firstValue("Mcp-Session-Id").orElse(""), result.body());
            } finally {
                if (!call.isDone()) call.cancel(true);
            }
        };
    }

    final class LimitedBody implements BodySubscriber<byte[]> {
        private final BodySubscriber<byte[]> delegate = HttpResponse.BodySubscribers.ofByteArray();
        private Flow.Subscription subscription;
        private long remaining;

        LimitedBody(int limit) { this.remaining = limit; }
        public CompletionStage<byte[]> getBody() { return delegate.getBody(); }
        public void onSubscribe(Flow.Subscription subscription) {
            this.subscription = subscription;
            delegate.onSubscribe(subscription);
        }
        public void onNext(List<ByteBuffer> buffers) {
            for (var buffer : buffers) {
                remaining -= buffer.remaining();
                if (remaining < 0) {
                    subscription.cancel();
                    delegate.onError(new IOException("数据源响应超出大小限制"));
                    return;
                }
            }
            delegate.onNext(buffers);
        }
        public void onError(Throwable error) { delegate.onError(error); }
        public void onComplete() { delegate.onComplete(); }
    }
}
