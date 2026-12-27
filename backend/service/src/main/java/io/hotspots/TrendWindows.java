package io.hotspots;

import io.hotspots.source.Feed;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.*;

/** 每个窗口只接受连续的真实批次。回补最近一天内的断档，冷启动只追溯计算基线所需的批次。 */
final class TrendWindows {
    static final long STEP = Duration.ofMinutes(15).toMillis();
    static final long DAY = Duration.ofDays(1).toMillis();
    private final JdbcTemplate db;

    TrendWindows(JdbcTemplate db) { this.db = db; }

    record Progress(int continuous, int missing) {}

    Progress progress(Feed feed, Instant latest) {
        boolean daily = "views".equals(feed.metric());
        int size = daily ? 2 : "coverage".equals(feed.metric()) ? 8 : 0;
        if (latest == null || size == 0) return new Progress(0,size);
        long step = daily ? DAY : STEP;
        long end = latest.toEpochMilli();
        var ticks = ticks(feed.id(),end - (size-1)*step,end);
        int continuous = 0, missing = 0;
        for (int i=0;i<size;i++) {
            if (!ticks.contains(end-i*step)) missing++;
            else if (missing == 0) continuous++;
        }
        return new Progress(continuous,missing);
    }

    List<Instant> gaps(Feed feed, Instant latest) {
        if (latest == null) return List.of();
        boolean daily = "views".equals(feed.metric());
        if (!daily && !"coverage".equals(feed.metric())) return List.of();
        long end = latest.toEpochMilli();
        long step = daily ? DAY : STEP;
        var ticks = ticks(feed.id(),end-DAY,end);
        if (ticks.isEmpty()) return List.of();
        long first = daily ? end-DAY : Math.min(end-7*STEP,Collections.min(ticks));
        var result = new ArrayList<Instant>();
        for (long at=end-step;at>=first;at-=step) {
            if (!ticks.contains(at)) result.add(Instant.ofEpochMilli(at));
        }
        return result;
    }

    Set<Long> ticks(String feed, long start, long end) {
        return new HashSet<>(db.queryForList("""
                select observed_at from hot_batch where feed_id=? and observed_at between ? and ?
                """,Long.class,feed,start,end));
    }

    static int minutes(Set<Long> ticks,long at) {
        int consecutive=0;
        while (consecutive<8 && ticks.contains(at-consecutive*STEP)) consecutive++;
        return consecutive>=8 ? 60 : consecutive>=4 ? 30 : consecutive>=2 ? 15 : 0;
    }

    record Measurement(long amount, Long delta) {}

    Map<String,Measurement> coverage(String feed,long at) {
        long hour=4*STEP;
        int minutes=minutes(ticks(feed,at-7*STEP,at),at);
        long period=Duration.ofMinutes(minutes).toMillis();
        Map<String,Measurement> counts=new HashMap<>();
        // 热榜保持最近一小时的媒体家数。增长只比较长度相同且相邻的两个完整窗口。
        db.query("""
            select story_id,
                   count(distinct case when observed_at>? then publisher end),
                   count(distinct case when observed_at>? then publisher end),
                   count(distinct case when observed_at<=? and observed_at>? then publisher end)
            from hot_mention where observed_at>? and observed_at<=?
            group by story_id having max(observed_at)=?
            """,rs -> {
                long previous = rs.getLong(4);
                counts.put(rs.getString(1),new Measurement(rs.getLong(2),
                        previous>0 ? rs.getLong(3)-previous : null));
            },at-hour,at-period,at-period,at-2*period,at-Math.max(hour,2*period),at,at);
        return counts;
    }

    /** 旧版本只计算完整小时。启动时补齐默认榜单范围内已有可比数据的空值。 */
    void restoreShortTrends(String source,long end) {
        long start = end - 3*DAY;
        var ticks = ticks(source,start-7*STEP,end);
        var changes = new ArrayList<Object[]>();
        for (long at : ticks) {
            int minutes = minutes(ticks,at);
            if (at<start || (minutes!=15 && minutes!=30)) continue;
            coverage(source,at).forEach((id,m) -> {
                if (m.delta!=null) changes.add(new Object[]{m.delta,id,at});
            });
        }
        if (changes.isEmpty()) return;
        db.batchUpdate("update hot_point set delta=? where story_id=? and observed_at=? and delta is null",changes);
        db.batchUpdate("update hot_story set delta=? where id=? and observed_at=? and delta is null",changes);
    }

    /** 回补只影响随后七个媒体批次或下一期日榜。仅更新观测点与仍指向该点的榜单值。 */
    void recalculate(Feed feed, Set<Long> inserted, long latest) {
        boolean daily = "views".equals(feed.metric());
        long step=daily ? DAY : STEP;
        Set<Long> affected=new TreeSet<>();
        for (long at:inserted) {
            if (daily) affected.add(at);
            for (long later=at+step;later<=Math.min(latest,at+(daily ? DAY : 7*STEP));later+=step)
                affected.add(later);
        }
        if (affected.isEmpty()) return;
        affected.retainAll(ticks(feed.id(),Collections.min(affected),latest));
        for (long at:affected) {
            var changes = new ArrayList<Object[]>();
            if (daily) {
                db.query("""
                        select p.story_id,p.amount,p.amount-b.amount from hot_point p
                        join hot_story s on s.id=p.story_id
                        left join hot_point b on b.story_id=p.story_id and b.observed_at=?
                        where s.feed_id=? and p.observed_at=?
                        """,rs -> {
                    changes.add(new Object[]{rs.getLong(2),rs.getObject(3,Long.class),rs.getString(1),at});
                },at-DAY,feed.id(),at);
            } else {
                coverage(feed.id(),at).forEach((id,m)->changes.add(new Object[]{m.amount,m.delta,id,at}));
            }
            if (changes.isEmpty()) continue;
            db.batchUpdate("update hot_point set amount=?,delta=? where story_id=? and observed_at=?",changes);
            db.batchUpdate("update hot_story set amount=?,delta=? where id=? and observed_at=?",changes);
        }
    }
}
