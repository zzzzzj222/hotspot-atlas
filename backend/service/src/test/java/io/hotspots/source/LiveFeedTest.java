package io.hotspots.source;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.mock.env.MockEnvironment;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

/** 本地显式启用，只读测试内置免密公开数据源。 */
@EnabledIfEnvironmentVariable(named = "HOTSPOTS_LIVE_SOURCES", matches = "true")
class LiveFeedTest {
    @Test
    void loadPublicFeeds() {
        try (FeedRegistry registry = new FeedRegistry(new MockEnvironment(), new ObjectMapper())) {
            assertAll(registry.feeds().stream().map(source -> () -> {
                Instant now = Instant.now();
                var batches = source.fetch(now, null);
                var batch = batches.getLast();
                assertFalse(batch.items().isEmpty());
                assertFalse(batch.observedAt().isAfter(now));
                System.out.printf("%s %s %d 条%n", source.id(), batch.observedAt(), batch.items().size());
                if (source.id().equals("wikipedia") && batches.size() == 2) {
                    var previous = batches.getFirst();
                    assertEquals(previous.observedAt().plusSeconds(86400), batch.observedAt());
                    var rising = batch.items().stream().filter(item -> previous.items().stream().anyMatch(
                            old -> old.url().equals(item.url()) && item.value() > old.value())).count();
                    System.out.printf("维基基线 %s 上升 %d 条%n", previous.observedAt(), rising);
                }
            }));
        }
    }
}
