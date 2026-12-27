package io.hotspots.source;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;

@Component
public class FeedRegistry implements AutoCloseable {
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    private final List<Feed> feeds;

    public FeedRegistry(Environment env, ObjectMapper json) {
        var http = FeedHttp.create(client, env.getProperty("HOTSPOTS_USER_AGENT", "Hotspots/1.0 (Wikimedia pageviews reader)"));
        var sources = new ArrayList<Feed>();
        sources.add(new GdeltFeed(http));
        sources.add(new WikipediaFeed(http, json));
        sources.add(new HongKongNewsFeed(http));

        var platforms = split(env.getProperty("HOTSPOTS_TRENDRADAR_PLATFORMS", ""));
        if (!platforms.isEmpty()) {
            URI endpoint = endpoint(env.getProperty("HOTSPOTS_TRENDRADAR_URL", ""), true);
            String token = env.getProperty("HOTSPOTS_TRENDRADAR_TOKEN", "").trim();
            if (token.isBlank()) throw new IllegalArgumentException("TrendRadar 连接必须配置服务端令牌");
            ZoneId zone = ZoneId.of(env.getProperty("HOTSPOTS_TRENDRADAR_ZONE", "Asia/Shanghai"));
            for (String pair : platforms) {
                String[] source = pair.split("=", 2);
                if (source.length != 2) throw new IllegalArgumentException("TrendRadar 平台需配置为 id=名称");
                sources.add(new TrendRadarFeed(id(source[0].trim()), name(source[1].trim()), endpoint, token, zone, http, json));
            }
        }

        try {
            var rss = json.readTree(env.getProperty("HOTSPOTS_RSS_FEEDS", "[]"));
            if (!rss.isArray()) throw new IllegalArgumentException();
            for (var feed : rss) {
                sources.add(new RssFeed("rss-" + id(feed.path("id").asText("")), name(feed.path("name").asText("")),
                        endpoint(feed.path("url").asText(""), false), http));
            }
        } catch (Exception invalid) {
            throw new IllegalArgumentException("HOTSPOTS_RSS_FEEDS 需要包含 id、name 和 HTTPS 地址的 JSON 数组");
        }

        var seen = new HashSet<String>();
        for (Feed feed : sources) {
            if (!seen.add(feed.id())) throw new IllegalArgumentException("热点来源 ID 重复");
        }
        var disabled = split(env.getProperty("HOTSPOTS_DISABLED_SOURCES", ""));
        feeds = sources.stream().filter(f -> !disabled.contains(f.id())).toList();
    }

    public List<Feed> feeds() { return feeds; }

    @Override
    public void close() { client.close(); }

    private static List<String> split(String text) {
        return Arrays.stream(text.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }

    private static String id(String id) {
        if (!id.matches("[a-z0-9][a-z0-9_-]{0,25}")) throw new IllegalArgumentException("热点来源 ID 无效");
        return id;
    }

    private static String name(String name) {
        if (name.isBlank() || name.length() > 50) throw new IllegalArgumentException("热点来源名称长度无效");
        return name;
    }

    private static URI endpoint(String value, boolean internal) {
        try {
            URI uri = URI.create(value);
            if (uri.getHost() != null && uri.getUserInfo() == null && uri.getFragment() == null
                    && ("https".equalsIgnoreCase(uri.getScheme()) || internal && "http".equalsIgnoreCase(uri.getScheme()))) {
                return uri;
            }
        } catch (IllegalArgumentException ignored) {
            // 不将配置地址或凭据写入错误消息。
        }
        throw new IllegalArgumentException("热点来源服务地址配置无效");
    }
}
