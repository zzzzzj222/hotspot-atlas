package io.hotspots.source;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.jsoup.parser.Parser;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;

/** 仅抓取部署时登记的 RSS / Atom 地址，不解析链接指向的网页。 */
record RssFeed(String id, String name, URI endpoint, FeedHttp http) implements Feed {
    public String metric() { return "recent"; }
    public Duration interval() { return Duration.ofMinutes(30); }

    public List<Batch> fetch(Instant now, Instant lastSuccess) throws Exception {
        byte[] bytes = http.get(endpoint, 2 * FeedHttp.MB).checked();
        var doc = Jsoup.parse(new ByteArrayInputStream(bytes), null, endpoint.toString(), Parser.xmlParser());
        if (doc.selectFirst("rss, feed, rdf|RDF") == null) throw new IOException("无法识别 RSS 或 Atom 源");
        var entries = new LinkedHashMap<String, Item>();
        for (Element entry : doc.select("channel > item, feed > entry, rdf|RDF > item")) {
            Element title = entry.selectFirst("title");
            Element link = entry.selectFirst("link:not([rel]), link[rel=alternate]");
            if (title == null || link == null) continue;
            String href = link.hasAttr("href") ? link.attr("href") : link.text();
            if (href.isBlank()) continue;
            try {
                var item = FeedItems.item(title.text(), endpoint.resolve(href.strip()).toString(), name, 1);
                if (item != null) entries.putIfAbsent(item.url(), item);
            } catch (IllegalArgumentException malformedLink) {
                // 一个地址错误不影响同一批次中其余有效条目。
            }
            if (entries.size() >= 200) break;
        }
        return List.of(new Batch(now, List.copyOf(entries.values())));
    }
}
