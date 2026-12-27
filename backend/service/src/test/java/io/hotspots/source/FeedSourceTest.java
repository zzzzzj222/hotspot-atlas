package io.hotspots.source;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class FeedSourceTest {
    private final ObjectMapper json = new ObjectMapper();
    private static final Instant NOW = Instant.parse("2026-12-25T01:00:00Z");

    @Test
    void defaultAndExplicitlyAuthorizedFeeds() {
        var env = new MockEnvironment();
        try (var sources = new FeedRegistry(env, json)) {
            assertEquals(List.of("gdelt", "wikipedia", "hk-news"), sources.feeds().stream().map(Feed::id).toList());
        }
        env.setProperty("HOTSPOTS_DISABLED_SOURCES", "gdelt, wikipedia, hk-news");
        env.setProperty("HOTSPOTS_TRENDRADAR_PLATFORMS", "example=授权榜");
        env.setProperty("HOTSPOTS_TRENDRADAR_URL", "http://127.0.0.1:3333/mcp");
        assertThrows(IllegalArgumentException.class, () -> new FeedRegistry(env, json));
        env.setProperty("HOTSPOTS_TRENDRADAR_TOKEN", "fixture");
        env.setProperty("HOTSPOTS_RSS_FEEDS", """
                [{"id":"office","name":"行业资讯","url":"https://feeds.example/news"}]
                """);
        try (var sources = new FeedRegistry(env, json)) {
            assertEquals(List.of("trend-example", "rss-office"), sources.feeds().stream().map(Feed::id).toList());
        }
        env.setProperty("HOTSPOTS_RSS_FEEDS", """
                [{"id":"extra","name":"无效","url":"file:///example"}]
                """);
        assertThrows(IllegalArgumentException.class, () -> new FeedRegistry(env, json));
    }

    @Test
    void gkgFallsBackOn404AndReturnsOnlyNewBatchesInTimeOrder() throws Exception {
        List<String> paths = new ArrayList<>();
        var feed = new GdeltFeed((request, max) -> {
            assertEquals("https", request.uri().getScheme());
            assertEquals("data.gdeltproject.org", request.uri().getHost());
            String path = request.uri().getPath();
            paths.add(path);
            if (path.endsWith(".txt")) return ok("123 test http://other.example/20261225010000.translation.gkg.csv.zip\n");
            if (path.contains("20261225010000")) return new FeedHttp.Reply(404, "", new byte[0]);
            String stamp = path.substring(path.lastIndexOf('/') + 1, path.indexOf(".translation"));
            return new FeedHttp.Reply(200, "", gkg(stamp));
        });
        var batches = feed.fetch(NOW, NOW.minusSeconds(2700));
        assertEquals(List.of(NOW.minusSeconds(1800), NOW.minusSeconds(900)),
                batches.stream().map(Feed.Batch::observedAt).toList());
        assertEquals(4, paths.size());
        var items = batches.getFirst().items();
        assertEquals(List.of(new Feed.Item("科技 与 AI", "https://example.org/item", "example.org", "科技", 1)), items);
        assertTrue(feed.fetch(NOW, NOW).isEmpty());
        assertEquals(5, paths.size());
    }

    @Test
    void skippedFourUnpublishedArchivesStillFindsTheLatestDownloadableOne() throws Exception {
        var calls = new AtomicInteger();
        var feed = new GdeltFeed((request, max) -> {
            String path = request.uri().getPath();
            if (path.endsWith(".txt")) return ok("/20261225010000.translation.gkg.csv.zip\n");
            if (calls.incrementAndGet() <= 4) return new FeedHttp.Reply(404, "", new byte[0]);
            assertTrue(path.endsWith("/20261225000000.translation.gkg.csv.zip"));
            return new FeedHttp.Reply(200, "", gkg("20261225000000"));
        });
        assertEquals(NOW.minusSeconds(3600), feed.fetch(NOW,null).getFirst().observedAt());
        assertEquals(5,calls.get());
    }

    @Test
    void anEntirelyUnpublishedHourHasABoundedFallback() throws Exception {
        var calls = new AtomicInteger();
        var feed = new GdeltFeed((request, max) -> {
            String path = request.uri().getPath();
            if (path.endsWith(".txt")) return ok("/20261225010000.translation.gkg.csv.zip\n");
            if (calls.incrementAndGet()==6) return new FeedHttp.Reply(200,"",gkg("20261224234500"));
            return new FeedHttp.Reply(404,"",new byte[0]);
        });
        assertEquals(NOW.minusSeconds(4500),feed.fetch(NOW,NOW.minusSeconds(7200)).getFirst().observedAt());
        assertEquals(6,calls.get());
        assertThrows(IOException.class,()->feed.fetch(NOW,null));
        assertEquals(14,calls.get());
    }

    @Test
    void recentArchiveGapDoesNotDiscardFreshData() throws Exception {
        var feed = new GdeltFeed((request, max) -> {
            String path=request.uri().getPath();
            if (path.endsWith(".txt")) return ok("123 test http://other.example/20261225010000.translation.gkg.csv.zip\n");
            if (path.contains("20261225004500")) return new FeedHttp.Reply(404,"",new byte[0]);
            return new FeedHttp.Reply(200,"",gkg(path.substring(path.lastIndexOf('/')+1,path.indexOf(".translation"))));
        });
        var batches = feed.fetch(NOW,NOW.minusSeconds(3600));
        assertEquals(List.of(NOW.minusSeconds(2700), NOW.minusSeconds(1800), NOW),
                batches.stream().map(Feed.Batch::observedAt).toList());
    }

    @Test
    void backfillUsesOnlyFourDistinctAlignedSlotsWithoutFetchingTheIndex() throws Exception {
        var paths = new ArrayList<String>();
        var feed = new GdeltFeed((request, max) -> {
            assertEquals("https", request.uri().getScheme());
            assertEquals("data.gdeltproject.org", request.uri().getHost());
            assertEquals(40 * FeedHttp.MB, max);
            String path = request.uri().getPath();
            assertTrue(path.matches("/gdeltv2/[0-9]{14}\\.translation\\.gkg\\.csv\\.zip"));
            String stamp = path.substring(path.lastIndexOf('/') + 1, path.indexOf(".translation"));
            paths.add(stamp);
            return new FeedHttp.Reply(200, "", gkg(stamp));
        });
        var batches = feed.backfill(List.of(NOW, NOW.minusNanos(1), NOW.plusNanos(1), NOW.minusSeconds(1),
                NOW, NOW.minusSeconds(1800), NOW.minusSeconds(900), NOW.minusSeconds(2700), NOW.minusSeconds(3600)));
        assertEquals(List.of("20261225010000", "20261225003000", "20261225004500", "20261225001500"), paths);
        assertEquals(List.of(NOW.minusSeconds(2700), NOW.minusSeconds(1800), NOW.minusSeconds(900), NOW),
                batches.stream().map(Feed.Batch::observedAt).toList());
    }

    @Test
    void gapsTimeoutsAndEmptyArchivesDoNotLoseOtherBatchesOrFakeSuccess() throws Exception {
        var feed = new GdeltFeed((request, max) -> {
            String path = request.uri().getPath();
            if (path.endsWith(".txt")) return ok("/20261225010000.translation.gkg.csv.zip\n");
            if (path.contains("20261225010000")) return new FeedHttp.Reply(404, "", new byte[0]);
            if (path.contains("20261225004500")) throw new java.net.http.HttpTimeoutException("timeout");
            if (path.contains("20261225003000")) return new FeedHttp.Reply(200, "", gkg("wrong-time"));
            return new FeedHttp.Reply(200, "", gkg(path.substring(path.lastIndexOf('/') + 1, path.indexOf(".translation"))));
        });
        var latest = NOW.minusSeconds(2700);
        assertEquals(List.of(latest), feed.fetch(NOW, null).stream().map(Feed.Batch::observedAt).toList());
        assertEquals(List.of(latest), feed.backfill(List.of(NOW, NOW.minusSeconds(900), NOW.minusSeconds(1800), latest))
                .stream().map(Feed.Batch::observedAt).toList());
        assertTrue(feed.backfill(List.of(NOW)).isEmpty());
        assertThrows(IOException.class, () -> feed.fetch(NOW, NOW.minusSeconds(900)));
        assertThrows(IOException.class, () -> feed.backfill(List.of(NOW.minusSeconds(900))));
    }

    @Test
    void backfillPropagatesInterruptionEvenAfterReceivingData() {
        var feed = new GdeltFeed((request, max) -> {
            if (request.uri().getPath().contains("20261225010000")) return new FeedHttp.Reply(200, "", gkg("20261225010000"));
            throw new InterruptedException();
        });
        assertThrows(InterruptedException.class, () -> feed.backfill(List.of(NOW, NOW.minusSeconds(900))));
    }

    private static byte[] gkg(String stamp) throws IOException {
        String[] row = new String[27];
        Arrays.fill(row, "");
        row[1] = stamp;
        row[3] = "example.org";
        row[4] = "https://example.org/item";
        row[25] = "srclc:zho;eng:GT-ZHO 1.0";
        row[26] = "<PAGE_TITLE>&#x79d1;技　与  AI_科技资讯</PAGE_TITLE>";
        String zh = String.join("\t", row);
        String content = zh + "\r\n" + zh.replace("zho", "spa").replace("/item", "/foreign") + "\n"
                + zh.replace(row[4], "javascript:void(0)") + "\n" + zh;
        var out = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry("sample.csv"));
            zip.write(content.getBytes(StandardCharsets.UTF_8));
        }
        return out.toByteArray();
    }

    @Test
    void malformedIndexAndRateLimitingDoNotCreateSnapshots() {
        var malformed = new GdeltFeed((request, max) -> ok("bad index"));
        assertThrows(IOException.class, () -> malformed.fetch(NOW, null));
        var limited = new GdeltFeed((request, max) -> new FeedHttp.Reply(429, "", new byte[0]));
        assertThrows(IOException.class, () -> limited.fetch(NOW, null));
        assertThrows(IOException.class, () -> GdeltFeed.parse(NOW, new byte[0]));
    }

    @Test
    void wikipediaUsesUtcDayFallbackAndPreservesRawArticlePath() throws Exception {
        var feed = new WikipediaFeed((request, limit) -> {
            if (!request.uri().getPath().endsWith("12/23")) return new FeedHttp.Reply(404, "", new byte[0]);
            assertTrue(request.uri().getPath().endsWith("12/23"));
            return ok("""
                    {"items":[{"project":"zh.wikipedia","year":"2026","month":"12","day":"23","articles":[
                      {"article":"Special:Search","views":99},{"article":"Wikipedia:首页","views":50},
                      {"article":"测试_?","views":45},{"article":"无浏览记录","views":0}]}]}
                    """);
        }, json);
        var batch = feed.fetch(NOW, null).getFirst();
        assertEquals(Instant.parse("2026-12-24T00:00:00Z"), batch.observedAt());
        assertEquals(1, batch.items().size());
        var item = batch.items().getFirst();
        assertEquals("测试 ?", item.title());
        assertEquals(45L, item.value());
        assertTrue(item.url().endsWith("_%3F"));
        assertTrue(feed.fetch(NOW, batch.observedAt()).isEmpty());
    }

    @Test
    void wikipediaSeedsOnlyThePreviousUtcDayAndToleratesUnavailableBaseline() throws Exception {
        var requests = new ArrayList<Integer>();
        var feed = new WikipediaFeed((request, limit) -> {
            int day = Integer.parseInt(request.uri().getPath().substring(request.uri().getPath().length() - 2));
            requests.add(day);
            if (day == 23 && requests.size() > 2) throw new IOException("不可用");
            return ok("""
                    {"items":[{"project":"zh.wikipedia","year":"2026","month":"12","day":"%d","articles":[
                     {"article":"电影","views":%d}]}]}
                    """.formatted(day, day * 10));
        }, json);
        var batches = feed.fetch(NOW, null);
        assertEquals(List.of(24, 23), requests);
        assertEquals(List.of(230L, 240L), batches.stream().map(batch -> batch.items().getFirst().value()).toList());
        assertEquals(batches.getFirst().observedAt().plusSeconds(86400), batches.getLast().observedAt());
        assertEquals(List.of(batches.getLast()), feed.fetch(NOW, null));
        assertEquals(List.of(batches.getLast()), feed.fetch(NOW, batches.getFirst().observedAt()));
        assertEquals(List.of(24, 23, 24, 23, 24), requests);
    }

    @Test
    void rssAndAtomKeepOnlySafeLinksWithoutLoadingTargets() throws Exception {
        var uri = URI.create("https://feeds.example/content/");
        var rss = new RssFeed("rss-office", "公司", uri, (request, limit) -> ok("""
                <rss><channel>
                <item><title><![CDATA[春季　招聘]]></title><link>posts/1</link></item>
                <item><title>重复</title><link>posts/1</link></item>
                <item><title>无效</title><link>javascript:alert(1)</link></item>
                </channel></rss>
                """));
        assertEquals(List.of(new Feed.Item("春季 招聘", "https://feeds.example/content/posts/1", "公司", "其他", 1)),
                rss.fetch(NOW, null).getFirst().items());
        var atom = new RssFeed("rss-office", "公司", uri, (request, limit) -> ok("""
                <feed xmlns="http://www.w3.org/2005/Atom"><entry><title>联赛</title>
                <link href="https://feeds.example/info" rel="self"/>
                <link href="/league" rel="alternate"/></entry></feed>
                """));
        assertEquals("https://feeds.example/league", atom.fetch(NOW, null).getFirst().items().getFirst().url());
    }

    @Test
    void mcpInitializesSessionAndUsesOneFixedToolWithNoPersonalData() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        var feed = new TrendRadarFeed("example", "示例", URI.create("http://127.0.0.1:3333/mcp"), "fixture",
                ZoneId.of("Asia/Shanghai"), (request, limit) -> {
            assertEquals("Bearer fixture", request.headers().firstValue("Authorization").orElseThrow());
            if (calls.get() != 0) assertEquals("abc", request.headers().firstValue("Mcp-Session-Id").orElseThrow());
            switch (calls.incrementAndGet()) {
                case 1 -> {
                    assertEquals("initialize", json.readTree(body(request)).path("method").asText());
                    return new FeedHttp.Reply(200, "abc", """
                            {"id":1,"result":{"protocolVersion":"2025-06-18"}}
                            """.getBytes(StandardCharsets.UTF_8));
                }
                case 2 -> {
                    assertEquals("notifications/initialized", json.readTree(body(request)).path("method").asText());
                    return new FeedHttp.Reply(202, "", new byte[0]);
                }
                case 3 -> {
                    var params = json.readTree(body(request)).path("params");
                    assertEquals("trigger_crawl", params.path("name").asText());
                    assertEquals(json.readTree("""
                            {"platforms":["example"],"include_url":true,"save_to_local":false}
                            """), params.path("arguments"));
                    String crawl = """
                            {"success":true,"summary":{"failed_platforms":[],"crawl_time":"2026-12-25 08:59:00"},
                             "data":[{"platform_id":"other","title":"无关","url":"https://example.org/2","ranks":[3]},
                             {"platform_id":"example","title":"电影","mobile_url":"https://example.org/m","ranks":[5,8]}]}
                            """;
                    return ok("event: message\r\ndata: {\"method\":\"notifications/progress\"}\r\n\r\n"
                            + "data: " + json.writeValueAsString(Map.of("id", 2, "result", Map.of(
                            "content", List.of(Map.of("type", "text", "text", crawl))))) + "\r\n\r\n");
                }
                default -> {
                    assertEquals("DELETE", request.method());
                    return ok("");
                }
            }
        }, json);
        var batch = feed.fetch(NOW, null).getFirst();
        assertEquals(4, calls.get());
        assertEquals(NOW.minusSeconds(60), batch.observedAt());
        assertEquals(List.of(new Feed.Item("电影", "https://example.org/m", "示例", "文娱", 5)), batch.items());
    }

    private static FeedHttp.Reply ok(String value) {
        return new FeedHttp.Reply(200, "", value.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] body(HttpRequest request) {
        var bytes = new ByteArrayOutputStream();
        request.bodyPublisher().orElseThrow().subscribe(new Flow.Subscriber<>() {
            public void onSubscribe(Flow.Subscription sub) { sub.request(Long.MAX_VALUE); }
            public void onNext(ByteBuffer part) { while (part.hasRemaining()) bytes.write(part.get()); }
            public void onError(Throwable cause) { fail(cause); }
            public void onComplete() {}
        });
        return bytes.toByteArray();
    }
}
