package io.hotspots;

import java.util.*;

/** 仅索引本次筛选命中的记录。来源内的 ID、数值和时间序列始终独立。 */
final class CrossFeedIndex {
    record Member(String id, String feed, String name) {}

    private final Map<String,Member> titles = new HashMap<>();
    private final Map<String,Member> links = new HashMap<>();
    private final Map<String,Set<Member>> groups = new HashMap<>();

    void accept(Member item, String title, String link, boolean index) {
        if (!title.isBlank()) join(item,index ? titles.putIfAbsent(title,item) : titles.get(title));
        join(item,index ? links.putIfAbsent(link,item) : links.get(link));
    }

    // A 与 B 同标题、B 与 C 同链接时，三者共享一组。不能据此合并同一来源的两个条目。
    private void join(Member item, Member other) {
        if (other == null || item.feed.equals(other.feed)) return;
        var left = groups.getOrDefault(item.id,Set.of(item));
        var right = groups.getOrDefault(other.id,Set.of(other));
        if (left == right) return;
        for (Member a : left) for (Member b : right) if (a.feed.equals(b.feed)) return;
        var group = new LinkedHashSet<>(left);
        group.addAll(right);
        for (Member member : group) groups.put(member.id,group);
    }

    Map<String,Set<Member>> matches() {
        return groups;
    }
}
