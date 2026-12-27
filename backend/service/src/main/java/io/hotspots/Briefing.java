package io.hotspots;

import io.hotspots.Catalog.Story;

import java.time.Instant;
import java.util.*;

/** 日报只展示公共榜单的标题、来源和指标。 */
record Briefing(List<Item> latest, List<Item> rising) {
    static final int LIMIT = 3;

    record Item(String id, String title, String source, String sourceName, Instant observedAt,
                String metric, long value, Long delta) {}

    static Briefing from(List<Story> rising, List<Story> latest) {
        var seen = new HashSet<String>();
        var changes = take(rising, seen);
        return new Briefing(take(latest, seen), changes);
    }

    private static List<Item> take(List<Story> stories, Set<String> seen) {
        var items = new ArrayList<Item>(LIMIT);
        for (var story : stories) {
            // 两榜可能选中不同平台的代表条目，不能只按平台内 ID 去重。
            var keys = List.of("id:" + story.id(), "title:" + Catalog.titleKey(story.title()), "url:" + story.url());
            if (!Collections.disjoint(keys, seen)) continue;
            seen.addAll(keys);
            items.add(new Item(story.id(), story.title(), story.source(), story.sourceName(), story.observedAt(),
                    story.metric(), story.value(), story.delta()));
            if (items.size() == LIMIT) break;
        }
        return List.copyOf(items);
    }
}
