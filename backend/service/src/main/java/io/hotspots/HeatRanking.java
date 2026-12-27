package io.hotspots;

import io.hotspots.CrossFeedIndex.Member;
import io.hotspots.source.Feed;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;

/** 全量候选先按事件计分再分页。只保留跨来源组和截至本页需要的名次。 */
final class HeatRanking {
    record Entry(String id, long observed, HeatIndex heat) {}
    record Page(List<Entry> entries, long total) {}

    private static final Comparator<Entry> ORDER = Comparator
            .comparingDouble((Entry e) -> e.heat.score()).reversed()
            .thenComparing(Comparator.comparingLong(Entry::observed).reversed())
            .thenComparing(Entry::id);

    private final long now;
    private final long offset;
    private final long limit;
    private final String location;
    private final Queue<Entry> top = new PriorityQueue<>(ORDER.reversed());
    private final Map<Set<Member>,Event> events = new HashMap<>();
    private long total;

    HeatRanking(long now, long offset, int size, String location) {
        this.now = now;
        this.offset = offset;
        this.limit = offset + size;
        this.location = location;
    }

    /** 仅重复出现的话题需要查历史。利用 hot_point 主键限定同一来源近期的四个周期。 */
    static String columns(Collection<Feed> feeds, Map<String,Object> args, boolean withLocation) {
        var window = new StringBuilder("case s.feed_id");
        int i = 0;
        for (Feed feed : feeds) {
            String key = "heatFeed" + i++;
            args.put(key, feed.id());
            long period = switch (feed.metric()) {
                case "views" -> TrendWindows.DAY;
                case "coverage" -> TrendWindows.STEP;
                case "rank" -> feed.interval().toMillis();
                default -> 0;
            };
            window.append(" when :").append(key).append(" then ").append(4 * period);
        }
        window.append(" else 0 end");
        return "select s.id,s.feed_id,s.observed_at,s.first_at,s.amount,s.delta,"
                + (withLocation ? "s.title," : "") + """
                case when s.first_at=s.observed_at then 0 else (
                    select count(*) from hot_point p where p.story_id=s.id
                    and p.observed_at>=:retained and p.observed_at<s.observed_at and p.observed_at>s.observed_at-(%s)
                ) end as prior_points
                """.formatted(window);
    }

    Page read(ResultSet rows, Map<String,Feed> feeds, Set<Long> ticks,
              Map<String,Set<Member>> groups) throws SQLException {
        while (rows.next()) {
            String id = rows.getString("id");
            var group = groups.get(id);
            boolean local = location == null || GeographicIndex.grouped(rows.getString("title"))
                    .stream().anyMatch(place -> location.equals(place.id()));
            if (!local && group == null) continue;
            String metric = feeds.get(rows.getString("feed_id")).metric();
            long observed = rows.getLong("observed_at");
            long first = rows.getLong("first_at");
            // RSS 重复列出旧稿时不能刷新事件时效或跨来源传播分。
            long at = metric.equals("recent") ? first : observed;
            Long delta = rows.getObject("delta",Long.class);
            int minutes = delta != null && metric.equals("coverage") ? TrendWindows.minutes(ticks,at) : 0;
            var index = HeatIndex.single(metric, rows.getLong("amount"), delta, minutes,
                    rows.getInt("prior_points"), first==observed, now-at);
            var entry = new Entry(id,at,index);
            if (group == null) offer(entry);
            else events.computeIfAbsent(group, ignored -> new Event()).add(entry,local);
        }
        for (Event event : events.values()) {
            if (event.match != null) offer(event.entry(now));
        }
        if (offset >= total) return new Page(List.of(),total);
        var page = new ArrayList<Entry>();
        while (top.size() > offset) page.add(top.remove());
        return new Page(page.reversed(),total);
    }

    private void offer(Entry item) {
        total++;
        if (top.size() >= limit) {
            if (ORDER.compare(item,top.element()) >= 0) return;
            top.remove();
        }
        top.add(item);
    }

    private static final class Event {
        private final List<HeatIndex.Evidence> members = new ArrayList<>();
        private Entry match;
        private long latest = Long.MIN_VALUE;

        void add(Entry item,boolean local) {
            members.add(new HeatIndex.Evidence(item.observed,item.heat));
            latest = Math.max(latest,item.observed);
            if (local && (match == null || ORDER.compare(item,match) < 0)) match = item;
        }

        Entry entry(long now) {
            // 地区只限定展示哪条标题，事件得分在地图和总榜保持一致。
            return new Entry(match.id, latest, HeatIndex.combined(members,now));
        }
    }
}
