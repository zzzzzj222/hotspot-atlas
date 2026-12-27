package io.hotspots;

import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;

/** 仅清理公开目录。由单实例采集器在写入、回补与提醒投递结束后串行调用。 */
final class CatalogRetention {
    static final int HOURS = 5 * 24;
    static final int BATCH_SIZE = 1000;
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private final JdbcTemplate db;

    CatalogRetention(JdbcTemplate db) { this.db = db; }

    static long cutoff(Instant now) {
        return now.minus(Duration.ofHours(HOURS)).toEpochMilli();
    }

    int afterDelivery(Instant now) {
        int hour = now.atZone(ZONE).getHour();
        if (hour < 2 || hour >= 5) return 0;
        // 每分钟只做有限工作，堆积时下轮续清。各 DELETE 独立提交，不跨批持有锁。
        long start = System.nanoTime();
        int total = 0;
        for (int i = 0; i < 8; i++) {
            int count = clean(now);
            total += count;
            if (count < BATCH_SIZE || System.nanoTime() - start >= 1_000_000_000L) break;
        }
        return total;
    }

    int clean(Instant now) {
        long before = cutoff(now);
        // 延迟入库的批次可能仍在通知窗口内，不能只看观测时间。无需打开任何租户库。
        Long pending = db.queryForObject("""
                select min(observed_at) from hot_batch where accepted_at>=? and notify=true
                """, Long.class, now.toEpochMilli() - Inbox.DELIVERY_WINDOW);
        if (pending != null) before = Math.min(before, pending);
        int mentions = db.update("delete from hot_mention where observed_at<? limit ?", before, BATCH_SIZE);
        int points = db.update("delete from hot_point where observed_at<? limit ?", before, BATCH_SIZE);
        // 子表尚未清完时，父表只推进到最早剩余观测之前。中断或重启后可安全重试。
        if (mentions == BATCH_SIZE) before = earlier(before, "select min(observed_at) from hot_mention");
        if (points == BATCH_SIZE) before = earlier(before, "select min(observed_at) from hot_point");
        int stories = db.update("delete from hot_story where observed_at<? limit ?", before, BATCH_SIZE);
        if (stories == BATCH_SIZE) before = earlier(before, "select min(observed_at) from hot_story");
        // 复用 (feed_id, observed_at) 主键，涵盖已停用的来源，保留 hot_source 采集水位。
        int batches = 0;
        for (String feed : db.queryForList("select distinct feed_id from hot_batch", String.class)) {
            batches += db.update("delete from hot_batch where feed_id=? and observed_at<? limit ?",
                    feed, before, BATCH_SIZE - batches);
            if (batches == BATCH_SIZE) break;
        }
        return mentions + points + stories + batches;
    }

    private long earlier(long cutoff, String query) {
        Long oldest = db.queryForObject(query, Long.class);
        return oldest == null ? cutoff : Math.min(cutoff, oldest);
    }
}
