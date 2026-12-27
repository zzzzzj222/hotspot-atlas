package io.hotspots;

import io.hotspots.Catalog.Story;
import io.hotspots.source.Feed;
import io.hotspots.source.Feed.Batch;
import io.hotspots.source.Feed.Item;
import io.hotspots.source.FeedRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import java.time.*;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class HeatRankingTest {
    private static final Instant NOW = Instant.parse("2026-12-25T00:00:00Z");
    private record Source(String id, String metric) implements Feed {
        public String name() { return id; }
        public Duration interval() { return Duration.ofMinutes(15); }
        public List<Batch> fetch(Instant now, Instant last) { throw new AssertionError("仅使用本地测试数据"); }
    }
    private final Feed media = new Source("gdelt", "coverage");
    private final Feed wiki = new Source("wikipedia", "views");
    private final Feed news = new Source("hk-news", "recent");
    private final Feed platform = new Source("example", "rank");
    private Catalog catalog;
    private JdbcTemplate jdbc;
    private FeedRegistry registry;

    @BeforeEach void setup() {
        var db = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() +
                ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V1__catalog.sql")).execute(db);
        registry = mock(FeedRegistry.class);
        when(registry.feeds()).thenReturn(List.of(media, wiki, news, platform));
        jdbc = new JdbcTemplate(db);
        catalog = at(NOW);
    }

    private Catalog at(Instant now) {
        return new Catalog(jdbc,registry,Clock.fixed(now, ZoneOffset.UTC));
    }

    private static Item item(String title, String path, long value) {
        return new Item(title, "https://example.test/" + path, "example.test", "科技", value);
    }

    private static Item report(String title, String publisher) {
        return new Item(title, "https://" + publisher + ".test/" + title, publisher + ".test", "科技", 1);
    }

    private void ingest(Feed feed, long secondsAgo, Item... items) {
        catalog.ingest(feed, new Batch(NOW.minusSeconds(secondsAgo), List.of(items)), true);
    }

    private List<Story> hot() {
        return catalog.find("", "", "", "", 72, "hot", 1, 100, "").records();
    }

    private static void verifyScore(Story story) {
        var h = story.heat();
        assertThat(h).isNotNull();
        assertThat(h.reach()).isBetween(0d, 30d);
        assertThat(h.growth()).isBetween(0d, 25d);
        assertThat(h.spread()).isBetween(0d, 20d);
        assertThat(h.freshness()).isBetween(0d, 15d);
        assertThat(h.persistence()).isBetween(0d, 10d);
        assertThat(h.score()).isBetween(0d, 100d)
                .isCloseTo(h.reach() + h.growth() + h.spread() + h.freshness() + h.persistence(), within(1e-8))
                .isCloseTo(Math.round(h.score() * 10) / 10d, within(1e-8));
    }

    @Test void allCandidatesCompeteBeforePaginationAndEqualScoresHaveStableOrder() {
        ingest(news, 1, item("早一秒", "earlier", 1));
        ingest(news, 0, item("快讯甲", "a", 1), item("快讯乙", "b", 1), item("快讯丙", "c", 1));
        ingest(platform, 60, item("平台冠军", "first", 1), item("平台亚军", "second", 2));
        var rows = hot();
        assertThat(rows).hasSize(6).allSatisfy(HeatRankingTest::verifyScore);
        assertThat(rows).extracting(s -> s.heat().score()).isSortedAccordingTo(Comparator.reverseOrder());
        // 同一来源的前两名可以同时胜过另一来源的第一名。
        assertThat(rows.subList(0, 2)).extracting(Story::source).containsExactly("example", "example");
        assertThat(rows.subList(2, 5)).extracting(Story::id).isSorted();
        assertThat(rows.getLast().title()).isEqualTo("早一秒");
        var paged = new ArrayList<Story>();
        for (int page = 1; page <= 4; page++) {
            var result = catalog.find("", "", "", "", 72, "hot", page, 2, "");
            assertThat(result.total()).isEqualTo(6);
            paged.addAll(result.records());
        }
        assertThat(paged).containsExactlyElementsOf(rows);
    }

    @Test void coverageCountsPublishersOnceAndFreshnessDecaysAtEqualReach() {
        ingest(media, 36 * 3600, report("旧报道", "x"));
        ingest(media, 0, report("新报道", "y"), report("多家报道", "x"), report("多家报道", "y"),
                report("多家报道", "y"), report("多家报道", "z"));
        var rows = hot();
        assertThat(rows).extracting(Story::title).containsExactly("多家报道", "新报道", "旧报道");
        assertThat(rows.getFirst().value()).isEqualTo(3);
        assertThat(rows.getFirst().heat().reach()).isGreaterThan(rows.get(1).heat().reach());
        assertThat(rows.get(1).heat().freshness()).isGreaterThan(rows.getLast().heat().freshness());
        for (var story : rows) {
            assertThat(story.heat().sourceCount()).isOne();
            assertThat(story.heat().spread()).isZero();
            assertThat(story.heat().growth()).isZero();
            assertThat(story.heat().trend()).isIn("new", "unknown");
        }
    }

    @Test void backfillChangesGrowthAndPersistenceOnlyWithRealPreviousObservations() {
        var anchor = report("广州产业展", "x");
        ingest(media, 0, anchor, report("广州产业展", "y"), report("广州产业展", "z"));
        var before = hot().getFirst();
        assertThat(before.heat().growth()).isZero();
        var previous = new Batch(NOW.minusSeconds(900), List.of(anchor));
        catalog.backfill(media, List.of(previous));
        var after = hot().getFirst();
        assertThat(after.id()).isEqualTo(before.id());
        assertThat(after.heat().growth()).isPositive();
        assertThat(after.heat().persistence()).isGreaterThan(before.heat().persistence());
        assertThat(after.heat().trend()).isIn("rising", "surging");
        assertThat(after.heat().score()).isGreaterThan(before.heat().score());
        catalog.backfill(media, List.of(previous));
        assertThat(hot()).containsExactly(after);
    }

    @Test void timeFilterMapAndScoreUseOneMinuteBoundaryForAnUnchangedCatalog() {
        ingest(platform,3580,item("昆明活动","event",1));
        ingest(news,0,item("广州新闻","news",1));
        var start = at(NOW.plusSeconds(10));
        var end = at(NOW.plusSeconds(59));
        assertThat(start.find("","","","",1,"hot",1,1,"").records().getFirst().title()).isEqualTo("昆明活动");
        assertThat(end.find("","","","",1,"hot",2,1,"").records().getFirst().title()).isEqualTo("广州新闻");
        assertThat(end.locations("","","",1,"hot")).isEqualTo(start.locations("","","",1,"hot"));
        var next = at(NOW.plusSeconds(60));
        assertThat(next.find("","","","",1,"hot",1,1,"").total()).isOne();
        assertThat(next.locations("","","",1,"hot")).extracting(c -> c.place().id()).doesNotContain("cn-5301");
    }

    @Test void repeatedTimeOnlyBulletinsDoNotRefreshTheEventOrMapWindow() {
        var old = item("昆明公告","old",1);
        ingest(news,48*3600,old);
        ingest(news,0,old,item("广州公告","new",1));
        var rows = hot();
        assertThat(rows).extracting(Story::title).containsExactly("广州公告","昆明公告");
        assertThat(rows.getLast().heat().freshness()).isLessThan(1);
        assertThat(rows.getLast().heat().persistence()).isZero();
        assertThat(catalog.find("","","","",24,"hot",1,10,"").total()).isOne();
        assertThat(catalog.locations("","","",24,"hot")).extracting(c -> c.place().id())
                .contains("cn-guangzhou").doesNotContain("cn-5301");
        assertThat(catalog.find("hk-news","","","",24,"hot",1,10,"").total()).isEqualTo(2);
    }

    @Test void mergedEventUsesEachSourceOnceAndKeepsMatchingGeographicAlias() {
        ingest(platform, 0, item("广州 ＡＩ 发布 - 平台", "rank", 4));
        var single = hot().getFirst().heat();
        ingest(wiki, 0, item("广州AI发布", "shared", 1000));
        var pair = hot().getFirst().heat();
        assertThat(pair.spread()).isGreaterThan(single.spread());
        ingest(news, 0, item("昆明科技展", "shared", 1), item("昆明科技展", "shared", 1));
        var rows = hot();
        assertThat(rows).singleElement().satisfies(HeatRankingTest::verifyScore);
        var merged = rows.getFirst().heat();
        assertThat(merged.sourceCount()).isEqualTo(3);
        assertThat(merged.spread()).isGreaterThan(pair.spread());
        assertThat(merged.reach()).isEqualTo(single.reach());
        var city = catalog.find("", "", "", "", 72, "hot", 1, 10, "", "cn-5301");
        assertThat(city.total()).isOne();
        assertThat(city.records().getFirst().title()).isEqualTo("昆明科技展");
        assertThat(city.records().getFirst().heat()).isEqualTo(merged);
        var filtered = catalog.find("", "昆明", "", "", 72, "hot", 1, 10, "").records().getFirst();
        assertThat(filtered.heat().sourceCount()).isOne();
        assertThat(filtered.heat().spread()).isZero();
    }

    @Test void strongSignalsCanReachTheCeilingButExtraSourcesCannotExceedIt() {
        String title = "行业峰会";
        for (int age : List.of(2700, 1800, 900)) ingest(media, age, report(title, "original"));
        var outlets = new ArrayList<Item>();
        for (int i = 0; i < 20; i++) outlets.add(report(title, "outlet" + i));
        ingest(media, 0, outlets.toArray(Item[]::new));
        ingest(platform, 0, item(title, "top", 1));
        ingest(wiki, 0, item(title, "views", 1000000));
        ingest(news, 0, item(title, "news", 1));
        var rows = hot();
        assertThat(rows).singleElement().satisfies(HeatRankingTest::verifyScore);
        var heat = rows.getFirst().heat();
        assertThat(heat.sourceCount()).isEqualTo(4);
        assertThat(heat.score()).isEqualTo(100d);
        assertThat(heat.trend()).isEqualTo("surging");
    }

    @Test void latestSnapshotControlsEligibilityAndNativeRankingsKeepTheirMetrics() {
        ingest(wiki, 86400, item("已下榜", "gone", 900000), item("增长", "up", 1000),
                item("回落", "down", 80000), item("持平", "same", 4000));
        ingest(wiki, 0, item("增长", "up", 5000), item("回落", "down", 20000), item("持平", "same", 4000));
        var rows = hot();
        assertThat(rows).extracting(Story::title).containsExactlyInAnyOrder("增长", "回落", "持平");
        for (var story : rows) {
            verifyScore(story);
            if (story.title().equals("增长")) {
                assertThat(story.heat().growth()).isPositive();
                assertThat(story.heat().trend()).isIn("surging", "rising");
            } else {
                assertThat(story.heat().growth()).isZero();
                assertThat(story.heat().trend()).isEqualTo(story.title().equals("回落") ? "falling" : "steady");
            }
        }
        var original = catalog.find("wikipedia", "", "", "", 72, "hot", 1, 10, "").records();
        assertThat(original).extracting(Story::value).containsExactly(20000L, 5000L, 4000L);
        assertThat(original).extracting(Story::heat).containsOnlyNulls();
        assertThat(catalog.find("", "", "", "", 72, "hot", 1, 10, original.getFirst().id()).records())
                .containsExactly(original.getFirst());
        var latest = catalog.find("", "", "", "", 72, "latest", 1, 10, "").records();
        assertThat(latest).hasSize(4).extracting(Story::heat).containsOnlyNulls();
        var rising = catalog.find("", "", "", "", 72, "rising", 1, 10, "").records();
        assertThat(rising).containsExactly(original.get(1));
    }
}
