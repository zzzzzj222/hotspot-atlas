package io.hotspots;

import java.util.Comparator;
import java.util.List;

/** 全来源榜的五项得分。固定刻度，不以当前页或搜索结果的最大值作分母。 */
record HeatIndex(double score, double reach, double growth, double spread, double freshness,
                 double persistence, int sourceCount, String trend) {
    private static final double HALF_LIFE_HOURS = 12;
    // 日榜低基数翻倍不应直接算作爆发。增长分满分至少需要净增 5000 次浏览。
    private static final double DAILY_VIEW_FLOOR = 5000;
    // 只要有真实对照，就不能因另一个来源首次收录而把整个事件标为新出现。
    private static final List<String> TRENDS = List.of("new","unknown","falling","steady","rising","surging");

    // 每个分项以十分之一分计算，总分与用户看到的分项相加一致。
    private static double tenth(double points) {
        return Math.round(points * 10) / 10.0;
    }

    private static double scale(double value, double cap) {
        return Math.min(1, Math.log1p(Math.max(0, value)) / Math.log1p(cap));
    }

    static HeatIndex single(String metric, long value, Long delta, int minutes, int prior,
                            boolean first, long ageMillis) {
        double ageHours = Math.max(0L, ageMillis) / 3600000.0;
        double freshness = tenth(15 * Math.pow(0.5, ageHours / HALF_LIFE_HOURS));
        // 超过半天后，旧的覆盖和涨幅也逐步失效，避免历史峰值一直压住新事件。
        double decay = decay(ageHours);
        double reach = switch (metric) {
            case "coverage" -> scale(value, 10);
            case "views" -> scale(value / 1000.0, 100);
            case "rank" -> 1 / Math.sqrt(Math.max(1, value));
            default -> 0;
        };
        boolean timedOnly = "recent".equals(metric);
        boolean comparable = !timedOnly && delta != null && (!"coverage".equals(metric) || minutes > 0);
        double growth = 0;
        if (comparable && delta > 0) {
            growth = Math.min(1, switch (metric) {
                case "coverage" -> delta * 60.0 / minutes / 8;
                case "views" -> delta / Math.max(DAILY_VIEW_FLOOR, (double)value - delta);
                case "rank" -> delta / ((double)value + delta);
                default -> 0;
            });
        }
        double gain = tenth(25 * growth * decay);
        String trend = !comparable ? (first ? "new" : "unknown")
                : delta < 0 ? "falling" : delta == 0 ? "steady" : gain >= 20 ? "surging" : "rising";
        double persistence = timedOnly ? 0 : tenth(10 * decay * Math.min(3, prior) / 3);
        return of(tenth(30 * reach * decay), gain, 0, freshness, persistence, 1, trend);
    }

    private static double decay(double ageHours) {
        return Math.pow(0.5, Math.max(0, ageHours / HALF_LIFE_HOURS - 1));
    }

    record Evidence(long observed, HeatIndex heat) {}

    /** 不同来源只取各项的最高贡献。额外来源独立衰减，避免一条新消息让旧报道重新获得满分。 */
    static HeatIndex combined(List<Evidence> members, long now) {
        double reach = 0, growth = 0, freshness = 0, persistence = 0, spread = 0;
        var recent = members.stream().sorted(Comparator.comparingLong(Evidence::observed).reversed()).toList();
        int sources = 0, trend = 0;
        for (Evidence evidence : recent) {
            HeatIndex member = evidence.heat;
            sources++;
            trend = Math.max(trend,TRENDS.indexOf(member.trend));
            if (sources == 2 || sources == 3) spread += 10 * decay((now - evidence.observed) / 3600000.0);
            reach = Math.max(reach, member.reach);
            growth = Math.max(growth, member.growth);
            freshness = Math.max(freshness, member.freshness);
            persistence = Math.max(persistence, member.persistence);
        }
        return of(reach, growth, tenth(spread), freshness, persistence, sources, TRENDS.get(trend));
    }

    private static HeatIndex of(double reach, double growth, double spread, double freshness,
                                double persistence, int count, String trend) {
        return new HeatIndex(tenth(reach + growth + spread + freshness + persistence),
                reach, growth, spread, freshness, persistence, count, trend);
    }
}
