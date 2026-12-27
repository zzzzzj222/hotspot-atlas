package io.hotspots;

import io.hotspots.SignatureFilter.Actor;
import io.hotspots.source.Feed;
import io.hotspots.source.Feed.Batch;
import io.hotspots.source.Feed.Item;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.time.*;
import java.util.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.*;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties={
    "hotspots.collect=false", "HOTSPOTS_PROJECT=check", "HOTSPOTS_SECRET="+HotspotFlowTest.FIXTURE,
    "HOTSPOTS_JDBC=jdbc:h2:mem:catalog;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
    "HOTSPOTS_TENANT_JDBC=jdbc:h2:mem:private_{tenant};MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
    "HOTSPOTS_DISABLED_SOURCES=", "HOTSPOTS_TRENDRADAR_PLATFORMS=",
    "HOTSPOTS_RSS_FEEDS=[{\"id\":\"fixture\",\"name\":\"测试\",\"url\":\"https://example.org/rss\"}]"
})
@AutoConfigureMockMvc
class HotspotFlowTest {
    static final String FIXTURE = "isolated-test-signature-not-for-deployment";
    private static final Instant START=Instant.parse("2026-12-02T17:00:00Z");
    @Autowired MockMvc http;
    @Autowired Catalog catalog;
    @Autowired Inbox inbox;
    @Autowired TenantStores stores;
    @Autowired JdbcTemplate db;
    @MockBean Clock clock;

    void now(Instant instant) {
        when(clock.millis()).thenReturn(instant.toEpochMilli());
        when(clock.instant()).thenReturn(instant);
    }

    private Item article(String title,String domain,long value) {
        return new Item(title,"https://"+domain+".example/"+title,domain,"科技",value);
    }

    @Test void baselineReplayQuietTimeAndPrivateReceipts() {
        now(START);
        Feed wiki=catalog.feeds().get("wikipedia");
        var owner=new Actor("19","22");
        var stranger=new Actor("19","23");
        var other=new Actor("20","22");
        var rule=new Inbox.Rule("储能","招聘","wikipedia","new","","",true);
        inbox.save(owner,null,rule);
        inbox.save(owner,null,new Inbox.Rule("储","招聘","","new","","",true));
        inbox.save(owner,null,new Inbox.Rule("政策","","","rising","","",true));
        inbox.save(owner,null,new Inbox.Rule("时段","","","new","22:00","08:00",true));
        var first=new Batch(START,List.of(article("储能政策","a",50),article("过期榜首","x",90000)));
        catalog.ingest(wiki,first,true);
        var oldId = catalog.find("wikipedia","","","",72,"hot",1,1,"").records().getFirst().id();
        inbox.deliver(owner.tenant(),wiki);
        assertThat(inbox.alerts(owner,1,30,Long.MAX_VALUE).unread()).isZero();
        now(START.plus(Duration.ofDays(1)));
        var second=new Batch(clock.instant(),List.of(article("储能政策","a",80),article("储能预期","b",90),
                article("储能招聘","d",120),article("免打扰时段","e",40)));
        catalog.ingest(wiki,second,true);
        catalog.ingest(wiki,second,true);
        inbox.deliver(owner.tenant(),wiki);
        inbox.deliver(owner.tenant(),wiki);
        var alerts=inbox.alerts(owner,1,30,Long.MAX_VALUE);
        assertThat(alerts.unread()).isEqualTo(2);
        assertThat(alerts.records()).extracting(Inbox.Alert::title).containsExactlyInAnyOrder("储能政策","储能预期");
        assertThat(inbox.alerts(stranger,1,30,Long.MAX_VALUE).total()).isZero();
        assertThat(inbox.alerts(other,1,30,Long.MAX_VALUE).total()).isZero();
        var id=alerts.records().getFirst().id();
        assertThatThrownBy(()->inbox.read(other,id)).isInstanceOf(Missing.class);
        assertThatThrownBy(()->inbox.read(stranger,id)).isInstanceOf(Missing.class);
        inbox.read(owner,id);
        inbox.read(owner,id);
        assertThat(inbox.alerts(owner,1,30,Long.MAX_VALUE).unread()).isOne();
        inbox.read(owner,null);
        assertThat(inbox.alerts(owner,1,30,Long.MAX_VALUE).unread()).isZero();
        var result=catalog.find("wikipedia","储能","招聘","科技",72,"rising",1,10,"");
        assertThat(result.total()).isOne();
        var story=result.records().getFirst();
        assertThat(story.delta()).isEqualTo(30);
        assertThat(catalog.history(story.id())).extracting(Catalog.Point::value).containsExactly(50L,80L);
        assertThat(catalog.find("wikipedia","过期榜首","","",72,"hot",1,10,"").records()).isEmpty();
        assertThat(catalog.find("","","","",1,"hot",1,10,oldId).records()).hasSize(1);
    }

    @Test void distinctMediaAndIncompleteWindow() {
        Feed source=catalog.feeds().get("gdelt");
        for (int i=0;i<8;i++) {
            now(START.plusSeconds(i*900));
            var rows=new ArrayList<Item>();
            rows.add(article("芯片产业","sample",1));
            if (i>=4) rows.add(article("芯片产业 - 科技网","sample2",1));
            catalog.ingest(source,new Batch(clock.instant(),rows),true);
            var story = catalog.find("gdelt","芯片","","",1,"hot",1,1,"").records().getFirst();
            if (i==0) assertThat(story.delta()).isNull();
            else if (i<7) {
                assertThat(story.comparisonMinutes()).isEqualTo(i<3 ? 15 : 30);
                assertThat(story.delta()).isEqualTo(i==4 || i==5 ? 1L : 0L);
            } else {
                assertThat(story.comparisonMinutes()).isEqualTo(60);
                assertThat(story.value()).isEqualTo(2);
                assertThat(story.delta()).isOne();
            }
        }
        now(START.plusSeconds(9*900));
        catalog.ingest(source,new Batch(clock.instant(),List.of(article("芯片产业","sample3",1))),true);
        assertThat(catalog.find("gdelt","","","",1,"rising",1,30,"").records()).isEmpty();
    }

    @Test void sourceProgressAndDeduplicatedCountSurviveFailure() throws Exception {
        now(START);
        var collector = new Collector(catalog,inbox,stores,db,clock);
        var source = new Feed() {
            public String id() { return "rss-fixture"; }
            public String name() { return "测试"; }
            public String metric() { return "recent"; }
            public Duration interval() { return Duration.ofMinutes(30); }
            public List<Batch> fetch(Instant now, Instant last) throws Exception {
                assertThat(catalog.sources().stream().filter(Catalog.Source::collecting)
                        .map(Catalog.Source::id)).containsExactly(id());
                if (last != null) throw new java.io.IOException("模拟上游失败");
                return List.of(new Batch(now,List.of(article("资讯一","a",1),article("资讯一","b",1),
                        article("资讯二","a",1))));
            }
        };
        String filter="$[?(@.id=='rss-fixture')]";
        http.perform(signedGet("/v1/sources")).andExpect(status().isOk())
                .andExpect(jsonPath(filter+".collecting").value(contains(false)))
                .andExpect(jsonPath(filter+".batchCount").value(contains(nullValue())));
        collector.collect(source);
        http.perform(signedGet("/v1/sources")).andExpect(status().isOk())
                .andExpect(jsonPath(filter+".status").value(contains("ok")))
                .andExpect(jsonPath(filter+".batchCount").value(contains(2)))
                .andExpect(jsonPath(filter+".collecting").value(contains(false)));
        now(START.plus(source.interval()));
        collector.collect(source);
        http.perform(signedGet("/v1/sources")).andExpect(status().isOk())
                .andExpect(jsonPath(filter+".status").value(contains("error")))
                .andExpect(jsonPath(filter+".batchCount").value(contains(2)))
                .andExpect(jsonPath(filter+".collecting").value(contains(false)));
    }

    @Test @Transactional void mediaChannelsFilterAndNotifyOnlyMatchingAccounts() throws Exception {
        now(START.plus(Duration.ofDays(10)));
        Feed news = catalog.feeds().get("gdelt"), bulletin = catalog.feeds().get("hk-news");
        var baidu = new Actor("channel","one");
        var all = new Actor("channel","two");
        var explicit = new Actor("channel","three");
        inbox.save(baidu,null,new Inbox.Rule("发布","","gdelt-baidu","new","","",true));
        inbox.save(all,null,new Inbox.Rule("发布","","","new","","",true));
        inbox.save(explicit,null,new Inbox.Rule("发布","","","new","","",true));
        inbox.save(explicit,null,new Inbox.Rule("发布","","hk-news","new","","",true));
        assertThatThrownBy(() -> inbox.validate(new Inbox.Rule("发布","","gdelt-invalid","new","","",true)))
                .isInstanceOf(IllegalArgumentException.class);
        for (Feed f : List.of(news, bulletin))
            catalog.ingest(f,new Batch(clock.instant(),List.of(article("基准","base",1))),false);
        now(clock.instant().plusSeconds(900));
        catalog.ingest(news,new Batch(clock.instant(), List.of(
                new Item("广州发布芯片","https://baijiahao.baidu.com/s?id=1","baidu.com","科技",1),
                new Item("杭州发布芯片","https://wallstreetcn.com/test","wallstreetcn.com","科技",1))),true);
        inbox.deliver("channel",news);
        now(clock.instant().plusSeconds(1));
        catalog.ingest(bulletin,new Batch(clock.instant(),List.of(article("广州 发布芯片","demo",1))),true);
        inbox.deliver("channel",bulletin);
        var alerts = inbox.alerts(baidu,1,10,Long.MAX_VALUE);
        assertThat(alerts.total()).isOne();
        assertThat(alerts.records().getFirst().content()).contains("百度","GDELT");
        assertThat(inbox.alerts(all,1,10,Long.MAX_VALUE).total()).isEqualTo(2);
        assertThat(inbox.alerts(explicit,1,10,Long.MAX_VALUE).total()).isEqualTo(3);
        assertThat(inbox.alerts(new Actor("separate","one"),1,10,Long.MAX_VALUE).total()).isZero();
        assertThat(catalog.sources().stream().filter(s->s.id().equals("gdelt")).findFirst().orElseThrow()
                .channels()).extracting(PublisherChannels.Channel::id).contains("gdelt-baidu","gdelt-wallstreetcn");
        http.perform(signedGet("/v1/hotspots?source=gdelt-baidu&hours=1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.records[0].title").value("广州发布芯片"))
                .andExpect(jsonPath("$.records[0].source").value("gdelt"));
        http.perform(signedGet("/v1/briefing")).andExpect(status().isOk())
                .andExpect(jsonPath("$.latest").isArray()).andExpect(jsonPath("$.rising").isArray())
                .andExpect(jsonPath("$.latest[0].url").doesNotExist());
        http.perform(get("/v1/briefing")).andExpect(status().isUnauthorized());
    }

    @Test @Transactional void signedSnapshotUsesCombinedRankingWithoutPaging() throws Exception {
        now(START.plus(Duration.ofDays(50)));
        var a = catalog.feeds().get("gdelt");
        var b = catalog.feeds().get("hk-news");
        var rows = new ArrayList<Item>();
        for (int i=0; i<105; i++) rows.add(article("机器人"+i,"test",1));
        catalog.ingest(a,new Batch(clock.instant(),rows),false);
        catalog.ingest(b,new Batch(clock.instant(),List.of(article("机器人0","news",1))),false);
        http.perform(get("/v1/snapshot")).andExpect(status().isUnauthorized());
        http.perform(signedGet("/v1/snapshot?hours=121")).andExpect(status().isBadRequest());
        http.perform(signedGet("/v1/snapshot"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(105))
                .andExpect(jsonPath("$.items.length()").value(105))
                .andExpect(jsonPath("$.hours").value(24))
                .andExpect(jsonPath("$.limit").value(3000))
                .andExpect(jsonPath("$.items[0].heat.sourceCount").value(2))
                .andExpect(jsonPath("$.items[0].title").value("机器人0"))
                .andExpect(jsonPath("$.sources").isArray())
                .andExpect(jsonPath("$.generatedAt").value(clock.instant().toString()));
        now(clock.instant().plus(Duration.ofHours(7)));
        http.perform(signedGet("/v1/snapshot?hours=6"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0));
    }

    private MockHttpServletRequestBuilder signedGet(String target) throws Exception {
        String nonce=UUID.randomUUID().toString();
        String time=Long.toString(clock.instant().getEpochSecond());
        var mac=Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(FIXTURE.getBytes(UTF_8),"HmacSHA256"));
        String sig=HexFormat.of().formatHex(mac.doFinal(String.join("\n","GET",target,"check","12","3",time,nonce,"").getBytes(UTF_8)));
        return get(target).header("X-Hot-Project","check").header("X-Hot-Tenant","12").header("X-Hot-User","3")
                .header("X-Hot-Time",time).header("X-Hot-Nonce",nonce).header("X-Hot-Signature",sig);
    }

    @Test void signatureBoundToQueryUserAndBodyAndSingleUse() throws Exception {
        now(START);
        String target="/v1/hotspots?hours=1";
        var req=signedGet(target);
        http.perform(get(target)).andExpect(status().isUnauthorized());
        http.perform(req.content("tampered")).andExpect(status().isUnauthorized());
        http.perform(req.content("")).andExpect(status().isOk());
        http.perform(req).andExpect(status().isUnauthorized());
    }

    @Test @Transactional
    void locationCountsAndPagesShareFiltersAndIncludeAncestorsBeyondFirstHundred() throws Exception {
        now(START.plus(Duration.ofDays(10)));
        var rows = new ArrayList<Object[]>();
        for (int i=0;i<=106;i++) {
            String title = switch (i) {
                case 0 -> "部门内部讨论";
                case 101 -> "北京与杭州协作";
                case 102 -> "杭州西湖区";
                default -> "杭州";
            };
            long at = clock.millis() - (i==104 ? 7_200_000L : i);
            String id = "%064x".formatted(i);
            rows.add(new Object[]{id,i==106 ? "rss-fixture" : "gdelt",(i==105 ? "" : "geoCase ")+title+i,
                    "https://example.org/"+i,id,"example.org",i==103 ? "other" : "tech",at,at,200-i,i==102 ? 5 : 0});
        }
        db.batchUpdate("""
            insert into hot_story(id,feed_id,title,link,link_key,publisher,category,first_at,observed_at,amount,delta)
            values(?,?,?,?,?,?,?,?,?,?,?)
            """,rows);
        String filters = "?source=gdelt&keyword=geocase&category=tech&hours=1";
        String locations = "/v1/locations"+filters;
        String stories = "/v1/hotspots"+filters;
        http.perform(get(locations)).andExpect(status().isUnauthorized());
        http.perform(signedGet(locations+"&sort=hot")).andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id").value(contains("cn","cn-hangzhou","cn-zhejiang","cn-beijing","cn-hangzhou-xihu")))
                .andExpect(jsonPath("$[*].count").value(contains(102,102,102,1,1)))
                .andExpect(jsonPath("$[0].name").value("中国"))
                .andExpect(jsonPath("$[0].kind").value("country"))
                .andExpect(jsonPath("$[0].parentId").value(nullValue()))
                .andExpect(jsonPath("$[0].lat").isNumber())
                .andExpect(jsonPath("$[0].lon").isNumber());
        http.perform(signedGet(locations+"&sort=rising")).andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id").value(contains("cn","cn-hangzhou","cn-hangzhou-xihu","cn-zhejiang")))
                .andExpect(jsonPath("$[*].count").value(contains(1,1,1,1)));
        http.perform(signedGet(stories+"&size=1")).andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(103))
                .andExpect(jsonPath("$.records[0].locations").isEmpty());
        http.perform(signedGet(stories+"&location=cn-zhejiang&page=2&size=100")).andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(102))
                .andExpect(jsonPath("$.records[*].value").value(contains(99,98)))
                .andExpect(jsonPath("$.records[1].locations[*].id").value(contains("cn-hangzhou-xihu")))
                .andExpect(jsonPath("$.records[1].locations[0].parentId").value("cn-hangzhou"))
                .andExpect(jsonPath("$.records[1].locations[0].kind").value("district"));
        http.perform(signedGet(stories+"&location=cn-hangzhou-xihu&sort=latest")).andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.records[0].value").value(98));
        http.perform(signedGet(stories+"&location=cn&sort=rising")).andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1));
        http.perform(signedGet(stories+"&location=unknown")).andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0));
        for (String invalid : List.of("","CN","city_id","a".repeat(49))) {
            http.perform(signedGet(stories+"&location="+invalid)).andExpect(status().isBadRequest());
        }
        for (var path : List.of("/v1/locations", "/v1/hotspots")) {
            http.perform(signedGet(path+"?hours=120")).andExpect(status().isOk());
            http.perform(signedGet(path+"?hours=121")).andExpect(status().isBadRequest());
        }
        http.perform(signedGet("/v1/locations?sort=unknown")).andExpect(status().isBadRequest());
    }
}
