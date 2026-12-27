package io.hotspots;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import io.hotspots.CrossFeedIndex.Member;
import io.hotspots.GeographicIndex.Place;
import io.hotspots.source.Feed;
import io.hotspots.source.Feed.Batch;
import io.hotspots.source.Feed.Item;
import io.hotspots.source.FeedRegistry;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.text.Normalizer;
import java.time.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
public class Catalog {
    record Source(String id,String name,String metric,String status,Instant observedAt,Instant checkedAt,
                  long intervalMinutes,boolean collecting,Long batchCount,List<PublisherChannels.Channel> channels,
                  int continuousBatches,int missingBatches,String failureReason) {}
    record Story(String id,String title,String url,String source,String sourceName,String category,String metric,
                 long value,Long delta,Instant observedAt,String publisher,List<Place> locations,List<String> sourceNames,
                 Integer comparisonMinutes, @JsonInclude(JsonInclude.Include.NON_NULL) HeatIndex heat) {}
    record LocationCount(@JsonUnwrapped Place place,long count) {}
    record Point(Instant at,long value) {}
    record Page(List<Story> records,long total,int page,int size) {}
    record RankedSnapshot(List<Story> items,List<Source> sources,Instant generatedAt,long total,int hours,int limit) {}
    record State(Instant observed,Instant checked,boolean failed) {}
    private final JdbcTemplate db;
    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;
    private final TrendWindows windows;
    private final Map<String,String> failures = new ConcurrentHashMap<>();
    private final Map<String, Feed> feeds;
    // 一个部署只有一个采集进程。重启后不保留未完成的运行标记。
    private final Set<String> collecting = ConcurrentHashMap.newKeySet();
    Map<String,Feed> feeds() { return feeds; }
    boolean beginCollection(String id) { return collecting.add(id); }
    void endCollection(String id) { collecting.remove(id); }

    Catalog(JdbcTemplate db, FeedRegistry sources, Clock clock) {
        this.db = db;
        this.windows = new TrendWindows(db);
        this.jdbc = new NamedParameterJdbcTemplate(db);
        this.clock = clock;
        feeds = sources.feeds().stream().collect(Collectors.toUnmodifiableMap(Feed::id, Function.identity()));
    }

    State state(String id) {
        return db.query("select * from hot_source where feed_id=?", (rs,i) -> state(rs), id)
                .stream().findFirst().orElse(new State(null,null,false));
    }

    private static State state(ResultSet rs) throws SQLException {
        Long observed = rs.getObject("observed_at", Long.class);
        Long checked = rs.getObject("checked_at", Long.class);
        return new State(observed == null ? null : Instant.ofEpochMilli(observed),
                checked == null ? null : Instant.ofEpochMilli(checked), rs.getBoolean("failed"));
    }

    List<Source> sources() {
        if (feeds.isEmpty()) return List.of();
        // 用 ix_story_source 只统计每个已启用来源的最后成功批次，共享快照与条数的一次读取。
        record SourceSnapshot(State state, Long count) {}
        Map<String, SourceSnapshot> snapshots = new HashMap<>();
        jdbc.query("""
            select h.feed_id, h.observed_at, h.checked_at, h.failed,
                   (select count(*) from hot_story s
                    where s.feed_id=h.feed_id and s.observed_at=h.observed_at) as batch_count
            from hot_source h where h.feed_id in (:feeds)
            """, Map.of("feeds",feeds.keySet()), rs -> {
                State state = state(rs);
                snapshots.put(rs.getString("feed_id"),
                        new SourceSnapshot(state, state.observed == null ? null : rs.getLong("batch_count")));
            });
        SourceSnapshot pending = new SourceSnapshot(new State(null,null,false),null);
        return feeds.values().stream().sorted(Comparator.comparing(Feed::id)).map(feed -> {
            SourceSnapshot snapshot = snapshots.getOrDefault(feed.id(),pending);
            State s = snapshot.state();
            Duration allowance = feed.metric().equals("views") ? Duration.ofHours(36) : feed.interval().multipliedBy(3);
            // 公报和 RSS 没有固定发稿时间。检查成功但暂时没有新稿时保留真实发布时间。
            Instant signal = feed.metric().equals("recent") ? s.checked : s.observed;
            String status = s.failed ? "error" : s.observed == null ? "pending"
                    : signal == null || signal.plus(allowance).isBefore(clock.instant()) ? "delayed" : "ok";
            var progress = windows.progress(feed,s.observed);
            return new Source(feed.id(),feed.name(),feed.metric(),status,s.observed,s.checked,feed.interval().toMinutes(),
                    collecting.contains(feed.id()),snapshot.count(),PublisherChannels.available(db,feed.id(),clock.instant()),
                    progress.continuous(),progress.missing(),s.failed ? failures.getOrDefault(feed.id(),"unavailable") : null);
        }).toList();
    }

    void failed(String id,String reason) {
        failures.put(id,reason);
        checked(id,true);
    }

    List<Instant> gaps(Feed feed) {
        return gaps(feed,state(feed.id()).observed());
    }

    private List<Instant> gaps(Feed feed, Instant head) {
        long cutoff = CatalogRetention.cutoff(clock.instant());
        if (head == null || head.toEpochMilli() < cutoff) return List.of();
        return windows.gaps(feed,head).stream().filter(t -> t.toEpochMilli() >= cutoff).toList();
    }

    void checked(String id, boolean failed) {
        if (!failed) failures.remove(id);
        if (db.update("update hot_source set checked_at=?,failed=? where feed_id=?",clock.millis(),failed,id) == 0)
            db.update("insert into hot_source(feed_id,checked_at,failed) values(?,?,?)",id,clock.millis(),failed);
    }

    private static String digest(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    private static final Pattern PUBLISHER = Pattern.compile("\\s+[|_–—-]\\s+[^|]{2,24}$");
    private static final Pattern SPACES = Pattern.compile("\\s+");

    static String titleKey(String title) {
        // Strip common publisher suffixes. Do not merge different headlines by fuzzy similarity.
        String normalized = Normalizer.normalize(title,Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        return SPACES.matcher(PUBLISHER.matcher(normalized).replaceFirst("")).replaceAll("").strip();
    }

    private record Sample(String id,Item item,String linkKey,Set<String> publishers) {}
    private record Snapshot(Sample sample,long value,Long delta) {}

    /** Exactly one writer per project. A failed transaction never advances the source cursor. */
    @Transactional
    public void ingest(Feed feed,Batch batch, boolean latest) {
        String source = feed.id();
        long at = batch.observedAt().toEpochMilli();
        if (at < CatalogRetention.cutoff(clock.instant())) return;
        Instant previous = state(source).observed();
        if (previous != null && !batch.observedAt().isAfter(previous)) return;
        if (batch.observedAt().isAfter(clock.instant().plusSeconds(120))) throw new IllegalArgumentException("未来批次");
        long age = clock.millis()-at;
        boolean notify = previous != null && latest && age <= (feed.metric().equals("views")
                ? Duration.ofHours(36) : feed.interval().multipliedBy(3)).toMillis();
        store(feed,batch,previous,notify,false);
        checked(source,false);
        db.update("update hot_source set observed_at=? where feed_id=?",at,source);
    }

    @Transactional
    public void restoreShortTrends(Feed feed) {
        windows.restoreShortTrends(feed.id(),clock.millis()+120000);
    }

    @Transactional
    public void backfill(Feed feed,List<Batch> batches) {
        if (batches.isEmpty()) return;
        Instant head = state(feed.id()).observed();
        var gaps = new HashSet<>(gaps(feed,head));
        var inserted = new HashSet<Long>();
        for (Batch batch : batches.stream().sorted(Comparator.comparing(Batch::observedAt)).toList()) {
            if (!gaps.remove(batch.observedAt())) continue;
            store(feed,batch,null,false,true);
            inserted.add(batch.observedAt().toEpochMilli());
        }
        if (!inserted.isEmpty()) windows.recalculate(feed,inserted,head.toEpochMilli());
    }

    private void store(Feed feed,Batch batch,Instant previous,boolean notify,boolean historical) {
        String source = feed.id();
        long at = batch.observedAt().toEpochMilli();
        db.update("insert into hot_batch(feed_id,observed_at,accepted_at,notify) values(?,?,?,?)",
                source,at,clock.millis(),notify);

        Map<String,String> links = new HashMap<>();
        Map<String,Sample> groups = new LinkedHashMap<>();
        List<String> linkKeys = batch.items().stream().map(x -> digest(x.url())).toList();
        jdbc.query(
                "select id,link_key from hot_story where feed_id=:src and link_key in (:links)",
                Map.of("src",source,"links",linkKeys), rs -> { links.put(rs.getString(2),rs.getString(1)); });
        for (int i=0; i<batch.items().size(); i++) {
            Item item = batch.items().get(i);
            String key = linkKeys.get(i);
            String id = links.computeIfAbsent(key, ignored -> digest(source+"\n"+titleKey(item.title())));
            var sample = groups.computeIfAbsent(id,ignored -> new Sample(id,item,key,new LinkedHashSet<>()));
            sample.publishers.add(item.publisher().toLowerCase(Locale.ROOT));
            if (feed.metric().equals("rank") && item.value() < sample.item.value())
                groups.put(id,new Sample(id,item,key,sample.publishers));
        }

        Map<String,Long> old = new HashMap<>();
        // 平台榜跨过一个完整采集周期未见快照，不把断档后的重现算成当期升温。
        boolean rankGap = previous != null && feed.metric().equals("rank")
                && !batch.observedAt().isBefore(previous.plus(feed.interval().multipliedBy(2)));
        if (previous != null && !rankGap && ("views".equals(feed.metric()) || "rank".equals(feed.metric()))) {
            db.query("select id,amount from hot_story where feed_id=? and observed_at=?",
                    rs -> { old.put(rs.getString(1),rs.getLong(2)); },source,previous.toEpochMilli());
        }
        Map<String,TrendWindows.Measurement> coverage = Map.of();
        if (feed.metric().equals("coverage")) {
            List<Object[]> mentions = new ArrayList<>();
            for (Sample s : groups.values()) for (String publisher : s.publishers)
                mentions.add(new Object[]{s.id,at,publisher});
            db.batchUpdate("insert into hot_mention(story_id,observed_at,publisher) values(?,?,?)",mentions);
            coverage = windows.coverage(source,at);
        }
        List<Snapshot> snapshots = new ArrayList<>();
        for (Sample s : groups.values()) {
            long value = s.item.value();
            Long delta = null;
            if (feed.metric().equals("coverage")) {
                var counts = coverage.get(s.id);
                value = counts.amount();
                delta = counts.delta();
            } else if (old.containsKey(s.id) && !feed.metric().equals("recent")
                    && (!feed.metric().equals("views") || at - previous.toEpochMilli() == Duration.ofDays(1).toMillis())) {
                delta = (value - old.get(s.id)) * (feed.metric().equals("rank") ? -1 : 1);
            }
            snapshots.add(new Snapshot(s,value,delta));
        }
        // 迟到的批次可以提前首次发现时间，不能覆盖后来看到的标题、链接或榜位。
        Set<String> newer = new HashSet<>();
        if (historical) {
            var keys = Map.of("ids",groups.keySet(),"at",at);
            newer.addAll(jdbc.queryForList("select id from hot_story where id in (:ids) and observed_at>:at",keys,String.class));
            jdbc.update("update hot_story set first_at=:at where id in (:ids) and first_at>:at",keys);
        }
        var current = snapshots.stream().filter(v -> !newer.contains(v.sample.id)).map(v -> {
            Sample s = v.sample;
            return new Object[]{s.id,source,s.item.title(),s.item.url(),s.linkKey,s.item.publisher(),
                    s.item.category(),at,at,v.value,v.delta};
        }).toList();
        if (!current.isEmpty()) db.batchUpdate("""
            insert into hot_story(id,feed_id,title,link,link_key,publisher,category,first_at,observed_at,amount,delta)
            values(?,?,?,?,?,?,?,?,?,?,?) on duplicate key update title=values(title),link=values(link),
            link_key=values(link_key),publisher=values(publisher),category=values(category),
            observed_at=values(observed_at),amount=values(amount),delta=values(delta)
            """, current);
        db.batchUpdate("insert into hot_point(story_id,observed_at,amount,delta) values(?,?,?,?)",
                snapshots.stream().map(v->new Object[]{v.sample.id,at,v.value,v.delta}).toList());
    }

    private record Selection(String from,Map<String,Object> args,long now,boolean composite) {}

    private Selection select(String source,String keyword,String exclude,String category,int hours,String sort,String id) {
        boolean composite = sort.equals("hot") && source.isBlank() && id.isBlank();
        // 总榜、地图及翻页共用分钟粒度的筛选边界和计分时间。
        long now = clock.millis();
        long retained = CatalogRetention.cutoff(Instant.ofEpochMilli(now));
        if (composite) now -= Math.floorMod(now,60000L);
        // 短时增长独立比较相邻两个 15 分钟批次。同一报道至少有上一批的真实媒体记录。
        boolean surge = sort.equals("surge") && id.isBlank();
        var sql = new StringBuilder(surge ? """
                 from (
                    select t.*,
                      (select count(*) from hot_mention m where m.story_id=t.id and m.observed_at=t.observed_at) as current_media,
                      (select count(*) from hot_mention m where m.story_id=t.id and m.observed_at=t.observed_at-900000
                          and m.observed_at>=:retained) as prior_media
                    from hot_story t where t.feed_id='gdelt' and t.observed_at>=:start and t.amount>=2
                 ) s where s.prior_media>0 and s.current_media>s.prior_media and s.feed_id in (:feeds)
                """ : " from hot_story s where feed_id in (:feeds)");
        var args = new HashMap<String,Object>();
        args.put("feeds",feeds.keySet());
        args.put("retained",retained);
        sql.append(" and s.observed_at>=:start");
        if (!id.isBlank()) {
            sql.append(" and s.id=:id");
            args.put("id",id);
            args.put("start",retained);
        }
        else {
            args.put("start",Math.max(retained,now-Duration.ofHours(hours).toMillis()));
            if (!source.isBlank()) {
                var channel = PublisherChannels.get(source);
                if (channel != null) {
                    sql.append(" and s.feed_id='gdelt' and s.publisher=:publisher");
                    args.put("publisher",channel.domain());
                } else {
                    sql.append(" and s.feed_id=:source");
                    args.put("source",source);
                }
            }
            if (!category.isBlank()) { sql.append(" and category=:category"); args.put("category",category); }
            if (!keyword.isBlank()) { sql.append(" and locate(:word,lower(title))>0"); args.put("word",keyword.strip().toLowerCase(Locale.ROOT)); }
            if (!exclude.isBlank()) { sql.append(" and locate(:omit,lower(title))=0"); args.put("omit",exclude.strip().toLowerCase(Locale.ROOT)); }
            if (sort.equals("rising")) sql.append(" and s.delta>0");
            if (sort.equals("coverage")) sql.append(" and s.feed_id='gdelt' and s.amount>=2");
            if (sort.equals("new")) sql.append(" and s.first_at=s.observed_at");
            if (composite) {
                var timeOnly = feeds.values().stream().filter(f -> f.metric().equals("recent"))
                        .map(Feed::id).toList();
                if (!timeOnly.isEmpty()) {
                    sql.append(" and (s.feed_id not in (:timeOnly) or s.first_at>=:start)");
                    args.put("timeOnly",timeOnly);
                }
            }
            // Snapshot sources replace their previous leaderboard. A dropped item still has history.
            var snapshots = feeds.values().stream().filter(f->Set.of("rank","views").contains(f.metric()))
                    .map(Feed::id).toList();
            if (!sort.equals("latest") && !snapshots.isEmpty()) {
                sql.append(" and (s.feed_id not in (:snapshots) or s.observed_at=(select h.observed_at from hot_source h where h.feed_id=s.feed_id))");
                args.put("snapshots",snapshots);
            }
        }
        return new Selection(sql.toString(),args,now,composite);
    }

    private <T> T scan(String sql,Map<String,Object> args,ResultSetExtractor<T> extractor) {
        return jdbc.execute(sql,args,statement -> {
            // Connector/J 默认缓存完整结果集，逐行读取避免在内存中保留整个时间窗的标题。
            if ("MySQL".equals(statement.getConnection().getMetaData().getDatabaseProductName()))
                statement.setFetchSize(Integer.MIN_VALUE);
            try (var rows = statement.executeQuery()) {
                return extractor.extractData(rows);
            }
        });
    }

    private Map<String,Set<Member>> duplicates(Selection filter) {
        if (feeds.size() < 2 || filter.args.containsKey("source") || filter.args.containsKey("publisher")
                || filter.args.containsKey("id")) return Map.of();
        List<String> sources = jdbc.queryForList("select s.feed_id"+filter.from+
                " group by s.feed_id order by count(*) desc,s.feed_id", filter.args,String.class);
        if (sources.size() < 2) return Map.of();

        // 先索引小榜单，再逐行匹配最大的来源。无需把大批量新闻源的整周标题常驻内存。
        var index = new CrossFeedIndex();
        var args = new HashMap<>(filter.args);
        args.put("largest",sources.getFirst());
        for (boolean remember : List.of(true,false)) {
            String query = "select s.id,s.feed_id,s.title,s.link_key,s.publisher"+filter.from
                    + (remember ? " and s.feed_id<>:largest" : " and s.feed_id=:largest");
            scan(query,args,rows -> {
                while (rows.next()) {
                    var feed = feeds.get(rows.getString(2));
                    var label = PublisherChannels.label(feed.id(),rows.getString(5),feed.name());
                    index.accept(new Member(rows.getString(1),feed.id(),label),
                            titleKey(rows.getString(3)),rows.getString(4),remember);
                }
                return null;
            });
        }
        return index.matches();
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public List<LocationCount> locations(String source,String keyword,String category,int hours,String sort) {
        if (feeds.isEmpty()) return List.of();
        Selection filter = select(source,keyword,"",category,hours,sort,"");
        var groups = duplicates(filter);
        Map<Place,Long> counts = scan("select s.id,s.title"+filter.from,filter.args,rows -> {
            var totals = new HashMap<Place,Long>();
            var counted = new HashMap<Set<Member>,Set<Place>>();
            while (rows.next()) {
                var group = groups.get(rows.getString(1));
                for (Place place : GeographicIndex.grouped(rows.getString(2))) {
                    if (group == null || counted.computeIfAbsent(group,key -> new HashSet<>()).add(place))
                        totals.merge(place,1L,Long::sum);
                }
            }
            return totals;
        });
        return counts.entrySet().stream().map(e -> new LocationCount(e.getKey(),e.getValue()))
                .sorted(Comparator.comparingLong(LocationCount::count).reversed().thenComparing(c -> c.place.id()))
                .toList();
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Page find(String source,String keyword,String exclude,String category,int hours,String sort,int page,int size,String id) {
        return find(source,keyword,exclude,category,hours,sort,page,size,id,null);
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Briefing briefing() {
        // 升温优先，最新榜多取一组，用来补齐与升温榜重叠的条目。
        var rising = find("","","","",72,"rising",1,Briefing.LIMIT,"");
        var latest = find("","","","",72,"latest",1,Briefing.LIMIT*2,"");
        return Briefing.from(rising.records(),latest.records());
    }

    /** 一次事务完成同一热榜与来源的采样，避免采集任务在翻页间改变顺序或产生重复。 */
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public RankedSnapshot snapshot(int hours) {
        int limit = 3000;
        var page = find("", "", "", "", hours, "hot", 1, limit, "");
        return new RankedSnapshot(page.records(), sources(), clock.instant(), page.total(), hours, limit);
    }

    private String hotOrder(Map<String,Object> args) {
        var ranked = feeds.values().stream().filter(f -> f.metric().equals("rank")).map(Feed::id).toList();
        if (ranked.isEmpty()) return "amount desc,observed_at desc,id";
        args.put("ranked",ranked);
        return "case when feed_id in (:ranked) then -amount else amount end desc,observed_at desc,id";
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Page find(String source,String keyword,String exclude,String category,int hours,String sort,
                     int page,int size,String id,String location) {
        if (feeds.isEmpty()) return new Page(List.of(),0,page,size);
        Selection filter = select(source,keyword,exclude,category,hours,sort,id);
        var groups = duplicates(filter);
        var args = filter.args;
        boolean surge = sort.equals("surge") && id.isBlank();
        Set<Long> ticks = !surge && feeds.containsKey("gdelt")
                ? windows.ticks("gdelt",Math.max((Long)args.get("retained"),
                        filter.now-Duration.ofHours(hours+2).toMillis()),filter.now+180000)
                : Set.of();
        long offset = (long)(page-1)*size;
        if (filter.composite) {
            var ranking = new HeatRanking(filter.now,offset,size,location);
            String sql = HeatRanking.columns(feeds.values(),args,location!=null) + filter.from;
            var ranked = scan(sql,args,rows -> ranking.read(rows,feeds,ticks,groups));
            if (ranked.entries().isEmpty()) return new Page(List.of(),ranked.total(),page,size);
            // 仅回查当页的完整记录。候选和当页详情在同一个只读事务中。
            var scores = new LinkedHashMap<String,HeatIndex>();
            ranked.entries().forEach(entry -> scores.put(entry.id(),entry.heat()));
            var selected = jdbc.query("select * from hot_story where id in (:ids)",Map.of("ids",scores.keySet()),
                    (rs,row) -> story(rs,groups,ticks,false,scores.get(rs.getString("id"))))
                    .stream().collect(Collectors.toMap(Story::id,Function.identity()));
            return new Page(scores.keySet().stream().map(selected::get).toList(),ranked.total(),page,size);
        }
        String order = switch (sort) {
            case "latest", "new" -> "observed_at desc,first_at desc,id";
            case "surge" -> surge ? "current_media-prior_media desc,observed_at desc,id" : "id";
            case "rising" -> "delta desc,observed_at desc,id";
            default -> hotOrder(args);
        };
        boolean scanPage = location != null || !groups.isEmpty();
        String columns = !scanPage ? "select s.*" : location == null ? "select s.id" : "select s.id,s.title";
        String query = sort.equals("latest") || sort.equals("new") ?
                columns+filter.from+" order by "+order :
                columns+",row_number() over(partition by feed_id order by "+order+") as position_in_feed"+
                        filter.from+" order by position_in_feed,observed_at desc,feed_id";
        if (scanPage) {
            // 按原榜顺序取首条符合地区的真实记录；按组计数后再分页，避免跨页重复。
            var ids = new ArrayList<String>(size);
            long total = scan(query,args,rows -> {
                long matches = 0;
                var seen = new HashSet<Set<Member>>();
                while (rows.next()) {
                    if (location != null && GeographicIndex.grouped(rows.getString("title")).stream()
                            .noneMatch(place -> location.equals(place.id()))) continue;
                    String storyId = rows.getString("id");
                    var group = groups.get(storyId);
                    if (group != null && !seen.add(group)) continue;
                    if (matches >= offset && ids.size() < size) ids.add(storyId);
                    matches++;
                }
                return matches;
            });
            if (ids.isEmpty()) return new Page(List.of(),total,page,size);
            args.put("ids",ids);
            var stories = jdbc.query("select s.*"+filter.from+" and s.id in (:ids)",args,
                            (rs,row) -> story(rs,groups,ticks,surge,null))
                    .stream().collect(Collectors.toMap(Story::id,Function.identity()));
            return new Page(ids.stream().map(stories::get).toList(),total,page,size);
        }
        long total = jdbc.queryForObject("select count(*)"+filter.from,args,Long.class);
        args.put("limit",size);
        args.put("offset",offset);
        List<Story> stories = jdbc.query(query+" limit :limit offset :offset",args,(rs,row) -> story(rs,groups,ticks,surge,null));
        return new Page(stories,total,page,size);
    }

    private Story story(ResultSet rs,Map<String,Set<Member>> groups,Set<Long> ticks,boolean surge,HeatIndex heat) throws SQLException {
        Feed feed = feeds.get(rs.getString("feed_id"));
        String id = rs.getString("id");
        String title = rs.getString("title");
        String publisher = rs.getString("publisher");
        String label = PublisherChannels.label(feed.id(),publisher,feed.name());
        var names = new LinkedHashSet<String>();
        names.add(label);
        groups.getOrDefault(id,Set.of()).stream().map(Member::name).sorted().forEach(names::add);
        long at = rs.getLong("observed_at");
        long value = rs.getLong(surge ? "current_media" : "amount");
        Long delta = rs.getObject("delta",Long.class);
        if (surge) delta = value - rs.getLong("prior_media");
        Integer minutes = null;
        if (delta != null) {
            if (feed.metric().equals("views")) minutes = 1440;
            if (feed.metric().equals("coverage")) {
                int duration = surge ? 15 : TrendWindows.minutes(ticks,at);
                if (duration>0) minutes=duration;
            }
        }
        return new Story(id,title,rs.getString("link"),feed.id(),label,
                rs.getString("category"),feed.metric(),value,delta,
                Instant.ofEpochMilli(at),publisher,GeographicIndex.match(title),List.copyOf(names),minutes,heat);
    }

    List<Point> history(String id) {
        if (find("","","","",72,"hot",1,1,id).total()==0) throw new Missing();
        return db.query("""
            select observed_at,amount from hot_point where story_id=? and observed_at>=? order by observed_at
            """,(rs,i)->new Point(Instant.ofEpochMilli(rs.getLong(1)),rs.getLong(2)),id,CatalogRetention.cutoff(clock.instant()));
    }
}

class Missing extends RuntimeException {}
