package io.hotspots;

import com.fasterxml.jackson.databind.ObjectMapper;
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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CatalogRankingTest {
    private static final Instant NOW = Instant.parse("2026-12-12T08:00:00Z");
    private record Platform(String id, String name, String metric) implements Feed {
        public Duration interval() { return Duration.ofMinutes(5); }
        public List<Batch> fetch(Instant now, Instant last) { throw new AssertionError("离线榜单测试不调用采集"); }
    }
    private final Feed rank = new Platform("alpha", "平台甲", "rank");
    private final Feed views = new Platform("beta", "平台乙", "views");
    private final Feed recent = new Platform("gamma", "平台丙", "recent");
    private final Feed coverage = new Platform("gdelt", "媒体报道", "coverage");
    private final Feed hk = new Platform("hk-news", "© 香港特区政府新闻处 · DATA.GOV.HK", "recent");
    private Catalog catalog;

    @BeforeEach void setup() {
        var db = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() +
                ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V1__catalog.sql")).execute(db);
        var registry = mock(FeedRegistry.class);
        when(registry.feeds()).thenReturn(List.of(rank,views,recent,coverage,hk));
        catalog = new Catalog(new JdbcTemplate(db), registry, Clock.fixed(NOW,ZoneOffset.UTC));
    }

    private static Item item(String title, String path, long value) {
        return new Item(title,"https://example.test/" + path,"example.test","科技",value);
    }

    private void ingest(Feed source, long secondsAgo, Item... rows) {
        catalog.ingest(source,new Batch(NOW.minusSeconds(secondsAgo),List.of(rows)),true);
    }

    private Catalog.Page page(String source, String sort) {
        return catalog.find(source,"","","",72,sort,1,100,"");
    }

    @Test void snapshotCapsAfterDedupAndKeepsTotalAndRank() {
        var events = new ArrayList<Item>();
        for (int i = 0; i < 3001; i++) events.add(item("资讯" + i, "item-" + i, 1));
        catalog.ingest(recent, new Batch(NOW, events), false);
        ingest(hk, 0, item("资讯3000", "also-in-hk", 1));
        var snapshot = catalog.snapshot(24);
        assertThat(snapshot.total()).isEqualTo(3001);
        assertThat(snapshot.items()).hasSize(3000);
        assertThat(snapshot.items().getFirst().title()).isEqualTo("资讯3000");
        assertThat(snapshot.items().getFirst().heat().sourceCount()).isEqualTo(2);
        assertThat(snapshot.items()).extracting(Story::id).doesNotHaveDuplicates();
    }

    @Test void rankUsesActualMetricAndOnlyComparesConsecutiveAppearances() {
        ingest(rank,1200,item("初始标题","stable",9),item("初始标题","stable",4),
                item("跌落","fall",1),item("离榜","gone",8));
        assertThat(page("alpha","hot").records()).extracting(Story::value).containsExactly(1L,4L,8L);
        assertThat(page("alpha","rising").records()).isEmpty();
        var oldId = page("alpha","hot").records().getLast().id();
        ingest(rank,900,item("标题更新","stable",1),item("跌落","fall",6),item("刚上榜","fresh",2));
        var rows = page("alpha","hot").records();
        assertThat(rows).extracting(Story::value).containsExactly(1L,2L,6L);
        assertThat(rows).extracting(Story::delta).containsExactly(3L,null,-5L);
        assertThat(page("alpha","rising").records()).containsExactly(rows.getFirst());
        assertThat(catalog.history(rows.getFirst().id())).extracting(Catalog.Point::value).containsExactly(4L,1L);
        assertThat(catalog.find("","","","",1,"hot",1,10,oldId).total()).isOne();
        ingest(rank,600,item("离榜","gone",1),item("跌落","fall",6));
        assertThat(page("alpha","hot").records()).extracting(Story::delta).containsExactly(null,0L);
        ingest(rank,0,item("跌落","fall",2));
        assertThat(page("alpha","rising").records()).isEmpty();
        assertThat(page("alpha","hot").records().getFirst().delta()).isNull();
    }

    @Test void crossSourceTitleAndLinkUniteBeforePaginationButKeepOriginalMetricsAndHistory() {
        ingest(rank,300,item("广州 ＡＩ 发布 - 平台甲","rank",8));
        ingest(rank,0,item("广州 ＡＩ 发布 - 平台甲","rank",1),item("产业动态","extra",2),item("新技术","third",3));
        ingest(views,86410,item("广州AI发布","shared",7500));
        ingest(views,10,item("广州AI发布","shared",8000),item("财经预期","finance",100));
        ingest(recent,5,item("昆明产业大会","shared",1));
        var hot = page("","hot");
        assertThat(hot.total()).isEqualTo(4);
        var lead = hot.records().getFirst();
        assertThat(lead.source()).isEqualTo("alpha");
        assertThat(lead.sourceNames()).containsExactly("平台甲","平台丙","平台乙");
        assertThat(lead.value()).isOne();
        assertThat(lead.delta()).isEqualTo(7);
        assertThat(catalog.history(lead.id())).extracting(Catalog.Point::value).containsExactly(8L,1L);
        var json = new ObjectMapper().findAndRegisterModules().valueToTree(lead);
        assertThat(json.path("sourceNames").size()).isEqualTo(3);
        assertThat(json.path("sourceNames").get(0).asText()).isEqualTo(json.path("sourceName").asText());

        var paged = new ArrayList<Story>();
        for (int p=1; p<=5; p++) {
            var part = catalog.find("","","","",72,"hot",p,1,"");
            assertThat(part.total()).isEqualTo(4);
            paged.addAll(part.records());
        }
        assertThat(paged).isEqualTo(hot.records());
        var original = page("beta","hot").records().getFirst();
        assertThat(original.sourceNames()).containsExactly("平台乙");
        assertThat(original.value()).isEqualTo(8000);
        assertThat(original.delta()).isEqualTo(500);
        assertThat(catalog.find("","","","",1,"hot",1,1,original.id()).records()).containsExactly(original);
        var rising = page("","rising");
        assertThat(rising.total()).isOne();
        assertThat(rising.records().getFirst().sourceNames()).containsExactly("平台甲","平台乙");
        assertThat(rising.records().getFirst().delta()).isEqualTo(7);
        var keyword = catalog.find("","昆明","","",72,"hot",1,10,"").records().getFirst();
        assertThat(keyword.sourceNames()).containsExactly("平台丙");
    }

    @Test void geographicCountsUnionAllAliasesAndFilteredPagesPickAMatchingTitle() {
        ingest(rank,0,item("广州科技展","event",1),item("广州新动态","news",2));
        ingest(views,1,item("昆明科技展","event",125));
        ingest(recent,2,item("昆明科技展","other",1));
        var counts = catalog.locations("","","",72,"hot");
        assertThat(counts).extracting(entry -> entry.place().id())
                .contains("cn","cn-guangzhou","cn-5301","cn-yunnan");
        for (var entry : counts) {
            var region = entry.place().id();
            var result = catalog.find("","","","",72,"hot",1,10,"",region);
            assertThat(entry.count()).isEqualTo(result.total());
            if (region.equals("cn")) assertThat(result.total()).isEqualTo(2);
            if (region.equals("cn-5301")) {
                assertThat(result.total()).isOne();
                assertThat(result.records().getFirst().title()).contains("昆明");
            }
        }
        assertThat(catalog.locations("alpha","","",72,"hot")).extracting(entry -> entry.place().id())
                .doesNotContain("cn-5301");
    }

    @Test void latestAndRisingUseTheirOwnRepresentativeAndNeverCombineChanges() {
        ingest(rank,330,item("同一话题","a",1));
        ingest(rank,30,item("同一话题","a",9));
        ingest(views,86420,item("同一话题","b",11));
        ingest(views,20,item("同一话题","b",200));
        ingest(recent,0,item("同一话题","c",1));
        var latest = page("","latest");
        assertThat(latest.total()).isOne();
        assertThat(latest.records().getFirst().source()).isEqualTo("gamma");
        assertThat(latest.records().getFirst().delta()).isNull();
        assertThat(latest.records().getFirst().sourceNames()).startsWith("平台丙").hasSize(3);
        var rising = page("","rising");
        assertThat(rising.total()).isOne();
        assertThat(rising.records().getFirst().sourceNames()).containsExactly("平台乙");
        assertThat(rising.records().getFirst().delta()).isEqualTo(189);
    }

    @Test void publisherLabelsTravelWithTheMatchingSourceAndNeverChangeItsFeedId() {
        ingest(coverage,20,new Item("广州新技术","https://baidu.com/event","baidu.com","科技",1));
        ingest(rank,0,item("广州新技术","another",1));
        var merged = page("","hot").records().getFirst();
        assertThat(merged.sourceNames()).containsExactly("平台甲","百度 · GDELT");
        var channel = page("gdelt-baidu","hot");
        assertThat(channel.total()).isOne();
        var story = channel.records().getFirst();
        assertThat(story.source()).isEqualTo("gdelt");
        assertThat(story.sourceName()).isEqualTo("百度 · GDELT");
        assertThat(story.sourceNames()).containsExactly(story.sourceName());
        assertThat(catalog.sources().stream().filter(s -> s.id().equals("gdelt")).findFirst().orElseThrow().channels())
                .extracting(PublisherChannels.Channel::id).containsExactly("gdelt-baidu");
        assertThat(page("gdelt-weibo","hot").records()).isEmpty();
    }

    @Test void briefingPrioritizesRealRisesAndFillsLatestAfterTitleLinkAndIdDuplicates() {
        ingest(rank,360,item("广州 ＡＩ - 平台甲","a",9),item("科技动态","b",8),
                item("产业展","c",7),item("论坛","d",6));
        ingest(rank,60,item("广州 ＡＩ - 平台甲","a",1),item("科技动态","b",2),
                item("产业展","c",3),item("论坛","d",4));
        ingest(views,10,item("广州AI","alias",5000),item("动态更新","b",7000));
        ingest(hk,20,item("香港动态","hk",1));
        ingest(recent,100,item("行业动态","next",1));
        ingest(coverage,200,item("不进入前三","extra",1));

        var result = catalog.briefing();
        assertThat(result.rising()).extracting(Briefing.Item::title)
                .containsExactly("广州 ＡＩ - 平台甲","科技动态","产业展");
        assertThat(result.rising()).extracting(Briefing.Item::delta).containsExactly(8L,6L,4L);
        assertThat(result.rising().getFirst().value()).isOne();
        assertThat(result.rising().getFirst().metric()).isEqualTo("rank");
        assertThat(result.latest()).extracting(Briefing.Item::title).containsExactly("香港动态","论坛","行业动态");
        assertThat(result.latest().getFirst().sourceName()).isEqualTo(hk.name());
        assertThat(result.latest().getFirst().delta()).isNull();
        var json = new ObjectMapper().findAndRegisterModules().valueToTree(result);
        assertThat(json.size()).isEqualTo(2);
        for (var group : List.of("latest","rising")) {
            assertThat(json.path(group).size()).isEqualTo(3);
            for (var entry : json.path(group)) {
                var fields = new HashSet<String>();
                entry.fieldNames().forEachRemaining(fields::add);
                assertThat(fields).containsExactlyInAnyOrder("id","title","source","sourceName",
                        "observedAt","metric","value","delta");
            }
        }
    }

    @Test void briefingIncludesOnlyTheLast72HoursAndNeverInventsARise() {
        ingest(recent,72*3600+1,item("过期","expired",1));
        assertThat(catalog.briefing().latest()).isEmpty();
        ingest(recent,72*3600,item("边界","boundary",1));
        var result = catalog.briefing();
        assertThat(result.latest()).extracting(Briefing.Item::title).containsExactly("边界");
        assertThat(result.rising()).isEmpty();
    }
}
