package io.hotspots.source;

import org.junit.jupiter.api.Test;

import javax.net.ssl.SSLHandshakeException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.cert.CertificateException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class HongKongNewsFeedTest {
    private static final Instant NOW = Instant.parse("2026-12-25T05:00:00Z");
    private static final String ROOT = "https://www.info.gov.hk/gia/general/202612/25/";

    private static String article(String path, String time) {
        return """
                <item><title>科技展覽 &amp; 機器人</title><link>%s</link>
                <pubDate>Fri, 25 Dec 2026 %s +0800</pubDate>
                <description>不采集新闻正文</description></item>
                """.formatted(ROOT + path, time);
    }

    private static HongKongNewsFeed feed(String items) {
        return new HongKongNewsFeed((request, max) -> {
            assertEquals("GET", request.method());
            assertEquals("https://www.info.gov.hk/gia/rss/general_zh.xml", request.uri().toString());
            assertEquals(2 * FeedHttp.MB, max);
            var xml = "<rss><channel>" + items + "</channel></rss>";
            return new FeedHttp.Reply(200, "", xml.getBytes(StandardCharsets.UTF_8));
        });
    }

    @Test void usesOriginalPublicationTimesAndOnlyNotifiesForNewTitles() throws Exception {
        var feed = feed(article("P2026122500003.htm", "12:50:00")
                + article("P2026122500001.htm", "10:00:00")
                + article("P2026122500002.htm", "12:40:00"));
        assertEquals("hk-news", feed.id());
        assertEquals("recent", feed.metric());
        assertEquals(Duration.ofMinutes(15), feed.interval());
        var first = feed.fetch(NOW, null);
        assertEquals(List.of(NOW.minusSeconds(10800), NOW.minusSeconds(1200), NOW.minusSeconds(600)),
                first.stream().map(Feed.Batch::observedAt).toList());
        assertEquals(new Feed.Item("科技展覽 & 機器人", ROOT + "P2026122500003.htm",
                "© 香港特区政府新闻处 · DATA.GOV.HK", "科技", 1), first.getLast().items().getFirst());
        var resumed = feed.fetch(NOW, NOW.minusSeconds(14400));
        assertEquals(2, resumed.size());
        assertEquals(first.getFirst(), resumed.getFirst());
        assertEquals(first.getLast().observedAt(), resumed.getLast().observedAt());
        assertEquals(2, resumed.getLast().items().size());
        assertEquals(List.of(first.getLast()), feed.fetch(NOW, NOW.minusSeconds(1200)));
        assertTrue(feed.fetch(NOW, first.getLast().observedAt()).isEmpty());
    }

    @Test void skipsUntrustedLinksFutureDatesAndDuplicatesAndRejectsInvalidResponses() throws Exception {
        var good = article("P2026122500001.htm", "12:00:00");
        var invalid = article("P2026122500002.htm", "13:10:00")
                + article("P2026122500003.htm", "bad time")
                + good.replace("www.info.gov.hk", "www.info.gov.hk.example.org")
                + good.replace("https://", "http://")
                + good.replace("P2026122500001.htm", "../redirect");
        assertEquals(feed(good).fetch(NOW, null), feed(invalid + good + good).fetch(NOW, null));
        assertThrows(IOException.class, () -> feed(invalid).fetch(NOW, null));
        var unavailable = new HongKongNewsFeed((request, max) -> new FeedHttp.Reply(503, "", new byte[0]));
        assertThrows(IOException.class, () -> unavailable.fetch(NOW, null));
    }

    @Test void doesNotRetryCertificateHostnameOrOtherTransportFailures() {
        var handshake = new SSLHandshakeException("Remote host terminated the handshake");
        handshake.initCause(new CertificateException("untrusted"));
        var wrapped = new ExecutionException(new SSLHandshakeException("Remote host terminated the handshake"));
        wrapped.addSuppressed(new CertificateException("untrusted"));
        for (var failure : List.of(handshake, wrapped, new ExecutionException(handshake),
                new SSLHandshakeException("hostname mismatch"), new ExecutionException(new IOException("timeout")))) {
            var source = new HongKongNewsFeed((request, max) -> { throw failure; });
            assertSame(failure, assertThrows(Exception.class, () -> source.fetch(NOW, null)));
        }
    }

    @Test void fallbackRequiresSuccessAndLimitsBothTimeAndOutput() throws Exception {
        var process = mock(Process.class);
        byte[] oversized = new byte[2 * FeedHttp.MB + 5];
        System.arraycopy("\n200".getBytes(StandardCharsets.US_ASCII), 0, oversized, oversized.length - 4, 4);
        when(process.waitFor(25, TimeUnit.SECONDS)).thenReturn(true);
        when(process.getInputStream()).thenReturn(
                new ByteArrayInputStream("rss\n200".getBytes(StandardCharsets.UTF_8)),
                new ByteArrayInputStream("rss\n302".getBytes(StandardCharsets.UTF_8)),
                new ByteArrayInputStream(oversized),
                new ByteArrayInputStream("rss\n200".getBytes(StandardCharsets.UTF_8)),
                new ByteArrayInputStream(new byte[0]));
        assertArrayEquals("rss".getBytes(StandardCharsets.UTF_8), HongKongNewsFeed.readCurl(process));
        assertThrows(IOException.class, () -> HongKongNewsFeed.readCurl(process));
        assertThrows(IOException.class, () -> HongKongNewsFeed.readCurl(process));
        when(process.exitValue()).thenReturn(60);
        assertThrows(IOException.class, () -> HongKongNewsFeed.readCurl(process));
        when(process.waitFor(25, TimeUnit.SECONDS)).thenReturn(false);
        when(process.isAlive()).thenReturn(true);
        assertThrows(IOException.class, () -> HongKongNewsFeed.readCurl(process));
        verify(process).destroyForcibly();
    }
}
