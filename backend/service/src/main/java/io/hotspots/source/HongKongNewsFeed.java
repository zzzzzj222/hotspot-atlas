package io.hotspots.source;

import org.jsoup.Jsoup;
import org.jsoup.parser.Parser;

import javax.net.ssl.SSLHandshakeException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.TreeMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/** 香港新闻公报，授权和署名要求见 https://data.gov.hk/sc/terms-and-conditions 。 */
record HongKongNewsFeed(FeedHttp http) implements Feed {
    private static final URI RSS = URI.create("https://www.info.gov.hk/gia/rss/general_zh.xml");
    private static final Path CURL = Path.of("/usr/bin/curl");
    private static final int LIMIT = 2 * FeedHttp.MB;
    private static final Pattern ARTICLE = Pattern.compile(
            "https://www[.]info[.]gov[.]hk/gia/general/[0-9]{6}/[0-9]{2}/P[0-9]{13}[.]htm");

    public String id() { return "hk-news"; }
    public String name() { return "© 香港特区政府新闻处 · DATA.GOV.HK"; }
    public String metric() { return "recent"; }
    public Duration interval() { return Duration.ofMinutes(15); }

    public List<Batch> fetch(Instant now, Instant lastSuccess) throws Exception {
        byte[] bytes = download();
        var doc = Jsoup.parse(new ByteArrayInputStream(bytes), null, RSS.toString(), Parser.xmlParser());
        var links = new HashSet<String>();
        var byTime = new TreeMap<Instant, List<Item>>();
        for (var entry : doc.select("rss > channel > item")) {
            var title = entry.selectFirst("title");
            var link = entry.selectFirst("link");
            var date = entry.selectFirst("pubDate");
            if (title == null || link == null || date == null || !ARTICLE.matcher(link.text()).matches()) continue;
            Instant published;
            try {
                published = DateTimeFormatter.RFC_1123_DATE_TIME.parse(date.text(), Instant::from);
            } catch (DateTimeParseException invalid) {
                continue;
            }
            if (published.isAfter(now)) continue;
            var item = FeedItems.item(title.text(), link.text(), name(), 1);
            if (item == null || !links.add(item.url())) continue;
            if (lastSuccess == null || published.isAfter(lastSuccess)) {
                byTime.computeIfAbsent(published, ignored -> new ArrayList<>()).add(item);
            }
            if (links.size() >= 100) break;
        }
        if (links.isEmpty()) throw new IOException("香港新闻公报没有有效条目");
        if (byTime.isEmpty()) return List.of();

        // 首次采集和中断期间的旧稿保留发布时间。仅末批会触发订阅，同轮的新稿一起推送。
        if (lastSuccess != null) {
            var current = byTime.tailMap(now.minus(interval().multipliedBy(3)), true);
            if (current.size() > 1) {
                Instant latest = current.lastKey();
                var fresh = current.descendingMap().values().stream().flatMap(List::stream).toList();
                current.clear();
                byTime.put(latest, fresh);
            }
        }
        return byTime.entrySet().stream().map(e -> new Batch(e.getKey(), e.getValue())).toList();
    }

    private byte[] download() throws Exception {
        try {
            return http.get(RSS, LIMIT).checked();
        } catch (SSLHandshakeException | ExecutionException failure) {
            // 部分网络在 JDK 发出 ClientHello 后直接断开。仅重试这种无底层错误的断连，
            // 证书、主机名、HTTP 状态等校验失败时均不得切换信任库。
            Throwable cause = failure instanceof ExecutionException ? failure.getCause() : failure;
            if (!(cause instanceof SSLHandshakeException) || cause.getCause() != null
                    || failure.getSuppressed().length != 0 || cause.getSuppressed().length != 0
                    || !"Remote host terminated the handshake".equals(cause.getMessage())
                    || !Files.isExecutable(CURL)) throw failure;
            var command = new ProcessBuilder(CURL.toString(), "--disable", "--silent", "--fail",
                    "--proto", "=https", "--max-redirs", "0", "--connect-timeout", "8", "--max-time", "20",
                    "--max-filesize", Integer.toString(LIMIT), "--write-out", "\n%{http_code}",
                    "--user-agent", "Hotspots/1.0 (Public RSS reader)", RSS.toString());
            command.environment().clear();
            return readCurl(command.redirectError(ProcessBuilder.Redirect.DISCARD).start());
        }
    }

    static byte[] readCurl(Process process) throws Exception {
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            try {
                // 边下载边读取，防止输出管道填满。额外四字节是换行与 HTTP 状态码。
                var output = executor.submit(() -> {
                    try (var stream = process.getInputStream()) {
                        return stream.readNBytes(LIMIT + 5);
                    }
                });
                if (!process.waitFor(25, TimeUnit.SECONDS)) throw new IOException("香港新闻公报下载超时");
                if (process.exitValue() != 0) throw new IOException("香港新闻公报下载失败");
                byte[] data = output.get(2, TimeUnit.SECONDS);
                int n = data.length - 4;
                if (n <= 0 || n > LIMIT || data[n] != '\n'
                        || data[n + 1] != '2' || data[n + 2] != '0' || data[n + 3] != '0')
                    throw new IOException("香港新闻公报响应无效");
                return Arrays.copyOf(data, n);
            } finally {
                if (process.isAlive()) process.destroyForcibly();
            }
        }
    }
}
