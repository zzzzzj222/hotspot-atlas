package io.hotspots;

import io.hotspots.SignatureFilter.Actor;
import io.hotspots.source.Feed;
import jakarta.validation.constraints.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.*;
import java.util.*;

@Service
class Inbox {
    static final long DELIVERY_WINDOW = Duration.ofHours(1).toMillis();
    record Rule(@NotBlank @Size(max=60) String keyword,@Size(max=60) String exclude,
                @Size(max=48) String source,@NotNull @Pattern(regexp="new|rising") String trigger,
                String quietStart,String quietEnd,@NotNull Boolean enabled) {
        Rule {
            keyword = clean(keyword);
            exclude = clean(exclude);
            source = clean(source);
            quietStart = clean(quietStart);
            quietEnd = clean(quietEnd);
        }
        private static String clean(String s) { return s==null ? "" : s.strip(); }
        boolean matches(String title, boolean isNew, Long delta, long now) {
            String text = title.toLowerCase(Locale.ROOT);
            if (!text.contains(keyword.toLowerCase(Locale.ROOT)) ||
                    !exclude.isBlank() && text.contains(exclude.toLowerCase(Locale.ROOT))) return false;
            if (trigger.equals("new") ? !isNew : delta==null || delta<=0) return false;
            if (quietStart.isEmpty()) return true;
            LocalTime time = Instant.ofEpochMilli(now).atZone(ZoneId.of("Asia/Shanghai")).toLocalTime();
            LocalTime start = LocalTime.parse(quietStart), end = LocalTime.parse(quietEnd);
            return start.isBefore(end) ? time.isBefore(start) || !time.isBefore(end)
                    : time.isBefore(start) && !time.isBefore(end);
        }
    }
    record Subscription(String id,@com.fasterxml.jackson.annotation.JsonUnwrapped Rule rule) {}
    record Alert(String id,String title,String content,String targetId,Instant createdAt,Instant readAt,
                 String targetType,boolean accessible) {}
    record Alerts(List<Alert> records,long total,long unread,boolean enabled) {}
    private record Candidate(String id,String title,boolean isNew,String publisher,Long delta) {}
    private record Recipient(String owner,Rule rule,long changedAt) {}
    private record Batch(long observed,long accepted,boolean notifyUsers) {}

    private static final RowMapper<Rule> RULE = (rs,i) -> new Rule(rs.getString("keyword_text"),rs.getString("exclude_text"),
            rs.getString("feed_id"),rs.getString("rule_type"),rs.getString("quiet_start"),
            rs.getString("quiet_end"),rs.getBoolean("enabled"));
    private final TenantStores stores;
    private final Catalog catalog;
    private final JdbcTemplate shared;
    private final Clock clock;

    Inbox(TenantStores stores,Catalog catalog,JdbcTemplate shared,Clock clock) {
        this.stores=stores; this.catalog=catalog; this.shared=shared; this.clock=clock;
    }

    void validate(Rule r) {
        String feed = PublisherChannels.get(r.source) == null ? r.source : "gdelt";
        if (!feed.isEmpty() && !catalog.feeds().containsKey(feed)) throw new IllegalArgumentException("未知来源");
        if (r.quietStart.isEmpty() && r.quietEnd.isEmpty()) return;
        String format = "(?:[01][0-9]|2[0-3]):[0-5][0-9]";
        if (!r.quietStart.matches(format) || !r.quietEnd.matches(format) || r.quietStart.equals(r.quietEnd))
            throw new IllegalArgumentException("请检查免打扰时间");
    }

    List<Subscription> subscriptions(Actor a) {
        return stores.get(a.tenant()).jdbc().query("select * from hot_subscription where owner_id=? order by changed_at desc,id",
            (rs,i)->new Subscription(rs.getString("id"),RULE.mapRow(rs,i)),a.user());
    }

    Subscription save(Actor a, String id, Rule r) {
        validate(r);
        JdbcTemplate db = stores.get(a.tenant()).jdbc();
        if (id == null) {
            id = UUID.randomUUID().toString();
            db.update("""
                insert into hot_subscription(id,owner_id,keyword_text,exclude_text,feed_id,rule_type,quiet_start,quiet_end,enabled,changed_at)
                values(?,?,?,?,?,?,?,?,?,?)
                """,id,a.user(),r.keyword,r.exclude,r.source,r.trigger,r.quietStart,r.quietEnd,r.enabled,clock.millis());
        } else {
            int changed = db.update("""
                update hot_subscription set keyword_text=?,exclude_text=?,feed_id=?,rule_type=?,quiet_start=?,quiet_end=?,
                enabled=?,changed_at=? where id=? and owner_id=?
                """,r.keyword,r.exclude,r.source,r.trigger,r.quietStart,r.quietEnd,r.enabled,clock.millis(),id,a.user());
            if (changed==0) throw new Missing();
        }
        return new Subscription(id,r);
    }

    void remove(Actor a,String id) {
        if (stores.get(a.tenant()).jdbc().update("delete from hot_subscription where id=? and owner_id=?",id,a.user())==0)
            throw new Missing();
    }

    void deliver(String tenant,Feed feed) {
        TenantStores.Store store = stores.get(tenant);
        JdbcTemplate db = store.jdbc();
        store.tx().executeWithoutResult(tx -> {
            db.update("insert into hot_delivery(feed_id,cursor_at) values(?,0) on duplicate key update feed_id=values(feed_id)",feed.id());
            long cursor = db.queryForObject("select cursor_at from hot_delivery where feed_id=? for update",Long.class,feed.id());
            List<Batch> pending = shared.query("""
                select observed_at,accepted_at,notify from hot_batch where feed_id=? and observed_at>? order by observed_at
                """,(rs,i)->new Batch(rs.getLong(1),rs.getLong(2),rs.getBoolean(3)),feed.id(),cursor);
            if (pending.isEmpty()) return;
            List<Recipient> rules = db.query("""
                select * from hot_subscription where enabled=true and (feed_id='' or feed_id=?
                    or (?='gdelt' and feed_id like 'gdelt-%'))
                """,(rs,i)->new Recipient(rs.getString("owner_id"),RULE.mapRow(rs,i),rs.getLong("changed_at")),
                    feed.id(), feed.id());
            for (Batch b : pending) {
                if (!b.notifyUsers || rules.isEmpty() || clock.millis()-b.accepted > DELIVERY_WINDOW) continue;
                List<Candidate> events = shared.query("""
                    select s.id,s.title,s.first_at,s.publisher,p.delta from hot_point p join hot_story s on s.id=p.story_id
                    where p.observed_at=? and s.feed_id=? and s.observed_at=p.observed_at
                    """,(rs,i)->new Candidate(rs.getString(1),rs.getString(2),rs.getLong(3)==b.observed,
                        rs.getString(4),rs.getObject(5,Long.class)),b.observed,feed.id());
                // 仅合并全来源的新上榜提醒。用户显式订阅特定平台或某来源的升温时，保留该信号。
                var recent = recentHeadlines(db,rules,feed.id(),b.accepted);
                for (Candidate item : events) {
                    Set<String> sent = new HashSet<>();
                    var channel = PublisherChannels.match(feed.id(),item.publisher);
                    String label = PublisherChannels.label(feed.id(),item.publisher,feed.name());
                    for (Recipient sub : rules) {
                        String source = sub.rule.source;
                        if (!source.isEmpty() && !source.equals(feed.id())
                                && (channel == null || !channel.id().equals(source))) continue;
                        if (source.isEmpty() && item.isNew && recent.getOrDefault(sub.owner, Set.of())
                                .contains(Catalog.titleKey(item.title))) continue;
                        if (sub.changedAt >= b.accepted || !sub.rule.matches(item.title,item.isNew,item.delta,b.accepted)
                                || !sent.add(sub.owner)) continue;
                        String body = label+" · "+(item.isNew ? "新上榜" : "上升 "+item.delta);
                        db.update("""
                            insert into hot_alert(id,owner_id,story_id,event_at,feed_id,title,body,created_at)
                            values(?,?,?,?,?,?,?,?)
                            """,UUID.randomUUID().toString(),sub.owner,item.id,b.observed,feed.id(),item.title,body,b.accepted);
                    }
                }
            }
            db.update("update hot_delivery set cursor_at=? where feed_id=?",pending.getLast().observed,feed.id());
        });
    }

    private Map<String,Set<String>> recentHeadlines(JdbcTemplate db,List<Recipient> rules,String feed,long accepted) {
        Map<String,Set<String>> seen = new HashMap<>();
        var owners = rules.stream().filter(r -> r.rule.source.isEmpty() && r.rule.trigger.equals("new"))
                .map(Recipient::owner).distinct().toList();
        if (owners.isEmpty()) return seen;
        new NamedParameterJdbcTemplate(db).query("""
                select owner_id,title from hot_alert where owner_id in (:owners)
                and feed_id<>:feed and created_at>=:since and body like '% · 新上榜'
                """,Map.of("owners",owners,"feed",feed,"since",accepted-Duration.ofHours(1).toMillis()),rs -> {
            seen.computeIfAbsent(rs.getString(1),k->new HashSet<>()).add(Catalog.titleKey(rs.getString(2)));
        });
        return seen;
    }

    Alerts alerts(Actor a,int page,int size,long before) {
        if (catalog.feeds().isEmpty()) return new Alerts(List.of(),0,0,true);
        var jdbc = new NamedParameterJdbcTemplate(stores.get(a.tenant()).jdbc());
        var params = Map.of("owner",a.user(),"feeds",catalog.feeds().keySet(),"before",before,
                "limit",size,"offset",(long)(page-1)*size);
        String where = " from hot_alert where owner_id=:owner and feed_id in (:feeds)";
        long unread = jdbc.queryForObject("select count(*)"+where+" and read_at is null",params,Long.class);
        where += " and created_at<:before";
        long total = jdbc.queryForObject("select count(*)"+where,params,Long.class);
        List<Alert> data = jdbc.query("select *"+where+" order by created_at desc,id limit :limit offset :offset",params,(rs,i)->{
            Long read = rs.getObject("read_at",Long.class);
            return new Alert(rs.getString("id"),rs.getString("title"),rs.getString("body"),rs.getString("story_id"),
                    Instant.ofEpochMilli(rs.getLong("created_at")),read==null?null:Instant.ofEpochMilli(read),"HOTSPOT",true);
        });
        // 私有提醒保留标题、正文与已读状态。仅批量核对当前页的目标，过期后不再跳转。
        if (!data.isEmpty()) {
            var ids = data.stream().map(Alert::targetId).distinct().toList();
            var visible = new HashSet<>(new NamedParameterJdbcTemplate(shared).queryForList("""
                    select id from hot_story where id in (:ids) and observed_at>=:cutoff
                    """,Map.of("ids",ids,"cutoff",CatalogRetention.cutoff(clock.instant())),String.class));
            data = data.stream().map(alert -> visible.contains(alert.targetId) ? alert :
                    new Alert(alert.id,alert.title,alert.content,alert.targetId,alert.createdAt,
                            alert.readAt,alert.targetType,false)).toList();
        }
        return new Alerts(data,total,unread,true);
    }

    void read(Actor a,String id) {
        JdbcTemplate db = stores.get(a.tenant()).jdbc();
        if (id == null) db.update("update hot_alert set read_at=? where owner_id=? and read_at is null",clock.millis(),a.user());
        else if (db.update("update hot_alert set read_at=coalesce(read_at,?) where id=? and owner_id=?",
                    clock.millis(),id,a.user())==0 &&
                db.queryForObject("select count(*) from hot_alert where id=? and owner_id=?",Integer.class,id,a.user())==0)
            throw new Missing();
    }
}
