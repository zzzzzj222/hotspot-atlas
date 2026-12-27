package io.hotspots;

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

import java.net.http.HttpConnectTimeoutException;
import java.time.*;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class TrendWindowsTest {
    private static final Instant NOW = Instant.parse("2026-12-25T08:00:00Z");
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final Feed media = mock(Feed.class), wiki = mock(Feed.class);
    private Catalog catalog;
    private JdbcTemplate db;

    @BeforeEach void setup() {
        var data = new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+
                ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1","sa","");
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V1__catalog.sql")).execute(data);
        db = new JdbcTemplate(data);
        when(media.id()).thenReturn("gdelt");
        when(media.name()).thenReturn("媒体");
        when(media.metric()).thenReturn("coverage");
        when(media.interval()).thenReturn(Duration.ofMinutes(15));
        when(wiki.id()).thenReturn("wikipedia");
        when(wiki.name()).thenReturn("百科");
        when(wiki.metric()).thenReturn("views");
        when(wiki.interval()).thenReturn(Duration.ofHours(1));
        var registry = mock(FeedRegistry.class);
        when(registry.feeds()).thenReturn(List.of(media,wiki));
        catalog = new Catalog(db,registry,clock);
    }

    private static Item item(String title,String host,long views) {
        return new Item(title,"https://"+host+".example/"+title,host,"科技",views);
    }

    private static Batch batch(int ticksAgo,Item... items) {
        return new Batch(NOW.minusSeconds(ticksAgo*900L),List.of(items));
    }

    private Catalog.Page list(String sort) {
        return catalog.find("","","","",72,sort,1,20,"");
    }

    @Test void lateMediaRepairsHistoryWithoutReplacingNewerValuesOrSendingAlerts() {
        var one=item("上海科技","a",1);
        var two=item("上海科技","b",1);
        catalog.ingest(media,batch(2,one),false);
        catalog.ingest(media,batch(0,two,one),true);
        assertThat(list("rising").total()).isZero();
        assertThat(list("surge").total()).isZero();
        var missing=batch(1,one,item("广州会展","b",1));
        catalog.backfill(media,List.of(missing,missing,batch(0,one),batch(-1,one)));
        catalog.backfill(media,List.of(missing));
        var story=list("rising").records().getFirst();
        assertThat(story.observedAt()).isEqualTo(NOW);
        assertThat(story.publisher()).isEqualTo("b");
        assertThat(story.comparisonMinutes()).isEqualTo(15);
        assertThat(story.delta()).isOne();
        assertThat(catalog.history(story.id())).extracting(Catalog.Point::value).containsExactly(1L,1L,2L);
        assertThat(catalog.state("gdelt").observed()).isEqualTo(NOW);
        assertThat(db.queryForObject("select count(*) from hot_batch",Long.class)).isEqualTo(3);
        assertThat(db.queryForObject("select notify from hot_batch where observed_at=?",Boolean.class,
                missing.observedAt().toEpochMilli())).isFalse();
        assertThat(catalog.sources().getFirst().continuousBatches()).isEqualTo(3);
        assertThat(catalog.sources().getFirst().missingBatches()).isEqualTo(5);
        assertThat(list("new").records()).extracting(Catalog.Story::title).containsExactly("广州会展");
        assertThat(list("coverage").total()).isOne();
        assertThat(list("surge").records()).containsExactly(story);
    }

    @Test void shortGrowthAndCoverageDoNotFabricateRegularGrowth() {
        for(int i=7;i>=0;i--) {
            var rows=new ArrayList<Item>();
            rows.add(item("上海科技","a",1));
            if (i>=4 || i==0) rows.add(item("上海科技","b",1));
            if (i>=4) rows.add(item("上海科技","c",1));
            if (i==0) {
                rows.add(item("新消息","x",1));
                rows.add(item("新消息","y",1));
            }
            catalog.ingest(media,batch(i,rows.toArray(Item[]::new)),true);
        }
        assertThat(list("rising").total()).isZero();
        assertThat(list("new").total()).isOne();
        assertThat(list("coverage").total()).isEqualTo(2);
        var result=catalog.find("gdelt","上海","","科技",24,"surge",1,1,"","cn-shanghai");
        assertThat(result.total()).isOne();
        var surge=result.records().getFirst();
        assertThat(surge.value()).isEqualTo(2);
        assertThat(surge.delta()).isOne();
        assertThat(surge.comparisonMinutes()).isEqualTo(15);
        assertThat(list("surge").records()).containsExactly(surge);
        assertThat(catalog.locations("","","",24,"surge")).isNotEmpty();
        assertThat(catalog.find("","","","",72,"surge",2,1,"").records()).isEmpty();
        assertThat(catalog.find("wikipedia","","","",72,"surge",1,1,"").total()).isZero();
    }

    @Test void delayedDailyBaselineChangesOnlyMatchingRowsAndPreservesTheLatestEdition() {
        catalog.ingest(wiki,batch(0,item("热读","a",80),item("首次入榜","b",10)),false);
        assertThat(list("rising").total()).isZero();
        catalog.backfill(wiki,List.of(batch(96,item("热读","a",50),item("已跌出","c",5))));
        var row=list("rising").records().getFirst();
        assertThat(row.delta()).isEqualTo(30);
        assertThat(row.comparisonMinutes()).isEqualTo(1440);
        assertThat(row.value()).isEqualTo(80);
        assertThat(list("hot").total()).isEqualTo(2);
        assertThat(list("new").records()).extracting(Catalog.Story::title).containsExactly("首次入榜");
        assertThat(catalog.gaps(wiki)).isEmpty();
        assertThat(catalog.history(row.id())).extracting(Catalog.Point::value).containsExactly(50L,80L);
    }

    @Test void delayedDailyBaselineUsesAnExistingPriorDayAndDoesNotRefetchOnArrival() throws Exception {
        catalog.ingest(wiki,batch(192,item("热读","a",30)),false);
        db.update("update hot_source set checked_at=? where feed_id='wikipedia'",NOW.minusSeconds(3600).toEpochMilli());
        when(wiki.fetch(any(),any())).thenReturn(List.of(batch(0,item("热读","a",80))));
        new Collector(catalog,null,null,db,clock).collect(wiki);
        verify(wiki,never()).backfill(anyList());
        assertThat(list("rising").total()).isZero();
        catalog.backfill(wiki,List.of(batch(96,item("热读","a",50))));
        assertThat(db.queryForList("select delta from hot_point order by observed_at",Long.class))
                .containsExactly(null,20L,30L);
    }

    @Test void failedLegacyRestoreDoesNotBlockFreshData() throws Exception {
        var one = item("广州科技","a",1);
        catalog.ingest(media,batch(1,one),false);
        var failing = spy(catalog);
        doThrow(new IllegalStateException()).when(failing).restoreShortTrends(media);
        when(media.fetch(any(),any())).thenReturn(List.of(batch(0,one,item("广州科技","b",1))));
        var collector=new Collector(failing,null,null,db,clock);
        collector.collect(media);
        collector.collect(media);
        verify(failing,times(1)).restoreShortTrends(media);
        assertThat(catalog.state("gdelt").observed()).isEqualTo(NOW);
        assertThat(list("rising").total()).isOne();
    }

    @Test void restartRestoresExistingShortWindowsWithoutWaitingForNewArchives() throws Exception {
        var one = item("广州科技","a",1);
        catalog.ingest(media,batch(6,one),false);
        catalog.ingest(media,batch(5,one,item("广州科技","b",1)),false);
        catalog.ingest(media,batch(0,item("昆明科技","c",1)),false);
        db.update("update hot_point set delta=null");
        db.update("update hot_story set delta=null");
        assertThat(list("rising").total()).isZero();
        var collector=new Collector(catalog,null,null,db,clock);
        collector.collect(media);
        collector.collect(media);
        verify(media,times(1)).fetch(any(),any());
        var story = list("rising").records().getFirst();
        assertThat(story.delta()).isOne();
        assertThat(story.comparisonMinutes()).isEqualTo(15);
        assertThat(db.queryForObject("select delta from hot_point where story_id=? and observed_at=?",Long.class,
                story.id(),story.observedAt().toEpochMilli())).isOne();
        assertThat(db.queryForObject("select count(*) from hot_batch where notify=true",Long.class)).isZero();
    }

    @Test void repairEvenWhenLatestIndexTimesOutAndExposeOnlyTheReason() throws Exception {
        var item=item("上海科技","a",1);
        catalog.ingest(media,batch(0,item,item("上海科技","b",1)),false);
        db.update("update hot_source set checked_at=? where feed_id='gdelt'",NOW.minusSeconds(900).toEpochMilli());
        when(media.fetch(any(),any())).thenThrow(new HttpConnectTimeoutException("internal details"));
        when(media.backfill(anyList())).thenAnswer(call -> {
            List<Instant> missing=call.getArgument(0);
            assertThat(missing).hasSize(4).startsWith(NOW.minusSeconds(900));
            return List.of(batch(1,item));
        });
        var collector=new Collector(catalog,null,null,db,clock);
        collector.collect(media);
        assertThat(catalog.sources().getFirst().failureReason()).isEqualTo("timeout");
        assertThat(list("rising").total()).isOne();
        assertThat(catalog.sources().getFirst().collecting()).isFalse();
        collector.collect(media);
        verify(media,times(1)).backfill(anyList());
    }
}
