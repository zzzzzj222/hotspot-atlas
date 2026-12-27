package io.hotspots;

import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.*;

/** GDELT 已收录的媒体域名视图。只筛选同一条报道，不另建采集任务、复制内容或冒充平台榜单。 */
final class PublisherChannels {
    record Channel(String id, String name, String domain) {}
    private static Channel channel(String slug, String name, String domain) {
        return new Channel("gdelt-" + slug, name, domain);
    }

    private static final List<Channel> CHANNELS = List.of(
            channel("baidu", "百度", "baidu.com"),
            channel("weibo", "微博", "weibo.com"),
            channel("douyin", "抖音", "douyin.com"),
            channel("toutiao", "今日头条", "toutiao.com"),
            channel("kuaishou", "快手", "kuaishou.com"),
            channel("bilibili", "哔哩哔哩", "bilibili.com"),
            channel("zhihu", "知乎", "zhihu.com"),
            channel("xiaohongshu", "小红书", "xiaohongshu.com"),
            channel("36kr", "36氪", "36kr.com"),
            channel("ithome", "IT之家", "ithome.com"),
            channel("juejin", "掘金", "juejin.cn"),
            channel("cls", "财联社", "cls.cn"),
            channel("wallstreetcn", "华尔街见闻", "wallstreetcn.com"),
            channel("163", "网易", "163.com"),
            channel("sina", "新浪", "sina.com.cn"),
            channel("eastmoney", "东方财富", "eastmoney.com"),
            channel("china", "中华网", "china.com"),
            channel("news", "新华网", "news.cn"),
            channel("people", "人民网", "people.com.cn"),
            channel("qq", "腾讯", "qq.com"),
            channel("sohu", "搜狐", "sohu.com"),
            channel("thepaper", "澎湃新闻", "thepaper.cn"),
            channel("cctv", "央视网", "cctv.com"),
            channel("chinanews", "中国新闻网", "chinanews.com.cn"));

    private static final Map<String,Channel> BY_DOMAIN = new HashMap<>();
    private static final Map<String,Channel> BY_ID = new HashMap<>();
    static {
        for (var channel : CHANNELS) {
            BY_DOMAIN.put(channel.domain(), channel);
            BY_ID.put(channel.id(), channel);
        }
    }

    private PublisherChannels() {}

    static Channel get(String id) { return BY_ID.get(id); }
    static Channel match(String feed, String publisher) {
        return "gdelt".equals(feed) ? BY_DOMAIN.get(publisher) : null;
    }
    static String label(String feed, String publisher, String fallback) {
        Channel channel = match(feed, publisher);
        return channel == null ? fallback : channel.name() + " · GDELT";
    }

    static List<Channel> available(JdbcTemplate db, String feed, Instant now) {
        if (!"gdelt".equals(feed)) return List.of();
        var seen = new HashSet<>(db.queryForList("""
                SELECT DISTINCT publisher FROM hot_story WHERE feed_id=? AND observed_at>=?
                """, String.class, feed, CatalogRetention.cutoff(now)));
        return CHANNELS.stream().filter(c -> seen.contains(c.domain())).toList();
    }
}
