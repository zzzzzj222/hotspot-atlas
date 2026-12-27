package io.hotspots;

import io.hotspots.SignatureFilter.Actor;
import io.hotspots.source.Feed;
import io.hotspots.source.FeedRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import java.time.*;
import java.util.*;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class CatalogRetentionTest {
    // 上海时间 02:30。毫秒边界故意不对齐分钟，防止排行时间取整泄漏过期记录。
    private static final Instant NOW = Instant.parse("2026-12-25T18:30:12.005Z");
    private static final Instant EDGE = NOW.minus(Duration.ofDays(5));
    private static final Instant OLD = EDGE.minusMillis(1);
    private static final String MODE = ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
    private final String url = "jdbc:h2:mem:catalog"+UUID.randomUUID();
    private final FeedRegistry registry = mock(FeedRegistry.class);
    private final Feed media = mock(Feed.class);
    private JdbcTemplate db;
    private CatalogRetention retention;

    @BeforeEach void setup() {
        var data = new DriverManagerDataSource(url+MODE,"sa","");
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V1__catalog.sql")).execute(data);
        db = new JdbcTemplate(data);
        retention = new CatalogRetention(db);
        when(media.id()).thenReturn("gdelt");
        when(media.name()).thenReturn("测试来源");
        when(media.metric()).thenReturn("coverage");
        when(media.interval()).thenReturn(Duration.ofMinutes(15));
        when(registry.feeds()).thenReturn(List.of(media));
    }

    private Catalog at(Instant time) {
        return new Catalog(db,registry,Clock.fixed(time,ZoneOffset.UTC));
    }

    private Feed.Item report(String title,String publisher) {
        return new Feed.Item(title,"https://"+publisher+"/"+title,publisher,"科技",1);
    }

    @Test void expiresAtFiveDaysAndKeepsTheRecentCurveOfAnOlderStory() {
        var event = report("储能进展","example.org");
        var stale = report("上周旧闻","baidu.com");
        at(OLD).ingest(media,new Feed.Batch(OLD,List.of(stale,event)),false);
        String oldId = at(OLD).find("","旧闻","","",120,"latest",1,10,"").records().getFirst().id();
        var current = at(NOW);
        current.ingest(media,new Feed.Batch(EDGE,List.of(event)),false);
        var later = NOW.minusSeconds(900);
        current.ingest(media,new Feed.Batch(later,List.of(event)),false);
        current.ingest(media,new Feed.Batch(NOW,List.of(event,report("储能进展","example.com"))),true);
        // 低峰清理前，旧记录即已退出榜单、单条详情、趋势与频道。
        assertThat(current.find("","","","",120,"latest",1,10,oldId).records()).isEmpty();
        assertThatThrownBy(() -> current.history(oldId)).isInstanceOf(Missing.class);
        assertThat(PublisherChannels.available(db,"gdelt",NOW)).isEmpty();
        var before = current.find("","","","",120,"hot",1,10,"");
        assertThat(before.total()).isOne();
        var id = before.records().getFirst().id();
        assertThat(current.history(id)).extracting(Catalog.Point::at).containsExactly(EDGE,later,NOW);
        assertThat(retention.afterDelivery(NOW.plus(Duration.ofHours(3)))).isZero();
        assertThat(retention.afterDelivery(NOW)).isEqualTo(6);
        assertThat(retention.clean(NOW)).isZero();
        assertThat(current.find("","","","",120,"hot",1,10,"")).isEqualTo(before);
        assertThat(current.history(id)).extracting(Catalog.Point::at).containsExactly(EDGE,later,NOW);
        assertThat(current.find("","","","",120,"surge",1,10,"").total()).isOne();
        assertThat(current.state("gdelt").observed()).isEqualTo(NOW);
        assertThat(retention.clean(NOW.plusMillis(1))).isEqualTo(3);
        assertThat(at(NOW.plusMillis(1)).history(id)).extracting(Catalog.Point::at).containsExactly(later,NOW);
    }

    @Test void inactiveFeedsCannotReimportExpiredPointsAndPendingDeliveryHasAnHour() {
        var old = new Feed.Batch(OLD,List.of(report("延迟入库","sina.com.cn")));
        var current = at(NOW);
        current.ingest(media,old,false);
        assertThat(current.state("gdelt").observed()).isNull();
        at(OLD).ingest(media,old,false);
        db.update("update hot_batch set notify=true,accepted_at=?", NOW.toEpochMilli()-Inbox.DELIVERY_WINDOW);
        assertThat(retention.clean(NOW)).isZero();
        assertThat(retention.clean(NOW.plusMillis(1))).isEqualTo(4);
        assertThat(current.gaps(media)).isEmpty();
        current.backfill(media,List.of(old));
        assertThat(db.queryForObject("select count(*) from hot_batch",Integer.class)).isZero();
    }

    @Test void aRestartContinuesBoundedBatchesAndLeavesNoDanglingRows() {
        int n = CatalogRetention.BATCH_SIZE + 5;
        at(OLD).ingest(media,new Feed.Batch(OLD,IntStream.range(0,n)
                .mapToObj(i -> report("样本"+i,"example.org")).toList()),false);
        assertThat(retention.clean(NOW)).isEqualTo(2*CatalogRetention.BATCH_SIZE);
        assertThat(db.queryForObject("select count(*) from hot_story",Integer.class)).isEqualTo(n);
        assertThat(db.queryForObject("select count(*) from hot_batch",Integer.class)).isOne();
        var resumed = new CatalogRetention(db);
        int total = resumed.afterDelivery(NOW);
        // 慢机器可能触发轮次的时间预算，剩余记录在下一轮继续。
        total += resumed.afterDelivery(NOW);
        assertThat(total).isEqualTo(n+11);
        assertThat(retention.clean(NOW)).isZero();
    }

    @Test void scheduledPassKeepsTenantAlertsSubscriptionsAndCursors() {
        try (var stores = new TenantStores(db,url+MODE,url+"_{tenant}"+MODE,"sa","","test")) {
            var owner = new Actor("19","7");
            var other = new Actor("20","7");
            var old = at(OLD);
            var first = OLD.minusSeconds(900);
            var inbox = new Inbox(stores,old,db,Clock.fixed(first,ZoneOffset.UTC));
            inbox.save(owner,null,new Inbox.Rule("储能","","gdelt","new","","",true));
            old.ingest(media,new Feed.Batch(first,List.of(report("基线","a.test"))),false);
            old.ingest(media,new Feed.Batch(OLD,List.of(report("储能更新","b.test"))),true);
            inbox.deliver(owner.tenant(),media);
            assertThat(inbox.alerts(owner,1,10,Long.MAX_VALUE).records().getFirst().accessible()).isTrue();
            var clock = Clock.fixed(NOW,ZoneOffset.UTC);
            var current = new Inbox(stores,at(NOW),db,clock);
            var noFeeds = mock(Catalog.class);
            when(noFeeds.feeds()).thenReturn(Map.of());
            new Collector(noFeeds,current,stores,db,clock).tick();
            assertThat(db.queryForObject("select count(*) from hot_story",Integer.class)).isZero();
            assertThat(current.subscriptions(owner)).hasSize(1);
            assertThat(current.alerts(other,1,10,Long.MAX_VALUE).total()).isZero();
            var alerts = current.alerts(owner,1,10,Long.MAX_VALUE);
            assertThat(alerts.unread()).isOne();
            assertThat(alerts.records().getFirst().accessible()).isFalse();
            current.read(owner,alerts.records().getFirst().id());
            assertThat(current.alerts(owner,1,10,Long.MAX_VALUE).unread()).isZero();
            assertThat(stores.get("19").jdbc().queryForObject("select cursor_at from hot_delivery",Long.class))
                    .isEqualTo(OLD.toEpochMilli());
        }
    }
}
