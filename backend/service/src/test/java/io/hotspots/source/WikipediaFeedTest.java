package io.hotspots.source;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.http.HttpConnectTimeoutException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicInteger;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class WikipediaFeedTest {
    private static final Instant TODAY = Instant.parse("2026-12-25T00:00:00Z");
    private static final Instant PREVIOUS = TODAY.minusSeconds(86400);
    private final ObjectMapper json = new ObjectMapper();

    private static String data(int day) {
        return """
                {"items":[{"project":"zh.wikipedia","access":"all-access","year":"2026","month":"12",
                 "day":"%d","articles":[{"article":"国际_新闻","views":%d,"rank":1}]}]}
                """.formatted(day, day * 10);
    }

    @Test void retriesTransientFailuresOnceAndFillsOnlyTheAdjacentDay() throws Exception {
        var paths = new ArrayList<String>();
        var feed = new WikipediaFeed((request, max) -> {
            assertEquals("https", request.uri().getScheme());
            assertEquals("wikimedia.org", request.uri().getHost());
            assertEquals(2 * FeedHttp.MB, max);
            String path = request.uri().getPath();
            paths.add(path.substring(path.lastIndexOf('/') + 1));
            if (paths.size() == 1) throw new ExecutionException(new HttpConnectTimeoutException("timeout"));
            if (paths.size() == 3) return new FeedHttp.Reply(503, "", new byte[0]);
            return new FeedHttp.Reply(200, "", data(path.endsWith("/24") ? 24 : 23).getBytes(UTF_8));
        }, json);
        var batches = feed.fetch(TODAY, TODAY.minusSeconds(4 * 86400));
        assertEquals(List.of("24", "24", "23", "23"), paths);
        assertEquals(List.of(PREVIOUS, TODAY), batches.stream().map(Feed.Batch::observedAt).toList());
    }

    @Test void doesNotLoopOnTimeoutRateLimitOrInterrupt() {
        for (int status : List.of(403, 429, 504)) {
            var calls = new AtomicInteger();
            var feed = new WikipediaFeed((req, max) -> {
                calls.incrementAndGet();
                return new FeedHttp.Reply(status, "", new byte[0]);
            }, json);
            assertThrows(IOException.class, () -> feed.fetch(TODAY, null));
            assertEquals(status == 504 ? 2 : 1, calls.get());
        }
        var interrupted = new WikipediaFeed((req, max) -> { throw new InterruptedException(); }, json);
        assertThrows(InterruptedException.class, () -> interrupted.fetch(TODAY, null));
    }

    @Test void aLateBaselineCanArriveAfterTheLatestDay() throws Exception {
        var calls = new AtomicInteger();
        var feed = new WikipediaFeed((req, max) -> {
            assertTrue(req.uri().getPath().endsWith("/2026/12/23"));
            if (calls.incrementAndGet() == 1) return new FeedHttp.Reply(404, "", new byte[0]);
            return new FeedHttp.Reply(200, "", data(23).getBytes(UTF_8));
        }, json);
        assertTrue(feed.backfill(List.of(PREVIOUS)).isEmpty());
        var result = feed.backfill(List.of(PREVIOUS.minusSeconds(86400), PREVIOUS, PREVIOUS.plusSeconds(1)));
        assertEquals(1, result.size());
        assertEquals(PREVIOUS, result.getFirst().observedAt());
        assertEquals(2, calls.get());
    }

    @Test void rejectsWrongDayProjectOrMetric() {
        for (String invalid : List.of(data(23), data(24).replace("zh.wikipedia", "en.wikipedia"),
                data(24).replace("all-access", "desktop"), data(24).replace("240", "-1"),
                data(24).replace("240", "2.5"), data(24) + "{}", "{}", "")) {
            var feed = new WikipediaFeed((req, max) -> new FeedHttp.Reply(200, "", invalid.getBytes(UTF_8)), json);
            assertThrows(IOException.class, () -> feed.fetch(TODAY, null));
        }
    }
}
