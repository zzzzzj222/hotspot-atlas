package io.hotspots.source;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

public interface Feed {
    String id();
    String name();
    String metric();
    Duration interval();

    /** 按数据时间正序返回新批次。lastSuccess 为上次已入库的 observedAt，首次为空。 */
    List<Batch> fetch(Instant now, Instant lastSuccess) throws Exception;

    /** 按调用方给出的优先级补采缺失时间点，结果按观测时间正序返回。 */
    default List<Batch> backfill(List<Instant> missing) throws Exception {
        return List.of();
    }

    record Batch(Instant observedAt, List<Item> items) {
        public Batch {
            items = List.copyOf(items);
            if (items.isEmpty()) throw new IllegalArgumentException("没有有效的热点条目");
        }
    }

    record Item(String title, String url, String publisher, String category, long value) {}
}
