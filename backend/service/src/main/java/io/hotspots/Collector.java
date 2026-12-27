package io.hotspots;

import io.hotspots.source.Feed;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.*;
import java.util.*;
import java.util.concurrent.*;

@Component
@ConditionalOnProperty(name="hotspots.collect",matchIfMissing=true)
final class Collector {
    private static final Logger LOG=LoggerFactory.getLogger(Collector.class);
    private final Catalog catalog;
    private final Inbox inbox;
    private final TenantStores stores;
    private final JdbcTemplate db;
    private final Clock clock;
    private final CatalogRetention retention;
    private final Set<String> started = ConcurrentHashMap.newKeySet();
    private final Map<String,Map<Instant,Instant>> retryAfter = new ConcurrentHashMap<>();

    Collector(Catalog catalog,Inbox inbox,TenantStores stores,JdbcTemplate db,Clock clock) {
        this.catalog=catalog;this.inbox=inbox;this.stores=stores;this.db=db;this.clock=clock;
        this.retention=new CatalogRetention(db);
    }

    @Scheduled(fixedDelay=60000)
    void tick() {
        db.update("delete from hot_nonce where expires_at<?",clock.millis());
        try (var executor = Executors.newFixedThreadPool(3,Thread.ofVirtual().factory())) {
            catalog.feeds().values().forEach(feed-> executor.execute(() -> collect(feed)));
        }
        for (String tenant : stores.registered()) {
            try {
                for (Feed feed : catalog.feeds().values()) inbox.deliver(tenant,feed);
            } catch (RuntimeException failure) {
                // A failed private store must not block the next tenant or lose its delivery cursor.
                LOG.warn("Hotspot inbox delivery deferred ({})",failure.getClass().getSimpleName());
            }
        }
        try {
            int removed = retention.afterDelivery(clock.instant());
            if (removed > 0) LOG.info("Expired public hotspot records removed: {}",removed);
        } catch (RuntimeException failure) {
            LOG.warn("Hotspot retention deferred ({})",reason(failure));
        }
    }

    void collect(Feed feed) {
        var state=catalog.state(feed.id());
        boolean first = !started.contains(feed.id());
        boolean restore = first && state.observed()!=null && "coverage".equals(feed.metric());
        if (!restore && !(first && state.failed()) && state.checked()!=null
                && state.checked().plus(feed.interval()).isAfter(clock.instant())) return;
        if (!catalog.beginCollection(feed.id())) return;
        try {
            started.add(feed.id());
            if (restore) {
                try {
                    catalog.restoreShortTrends(feed);
                } catch (RuntimeException unavailable) {
                    LOG.warn("Could not restore past trends for {} ({})",feed.id(),reason(unavailable));
                }
            }
            Exception failure = null;
            boolean baselineAttempted = false;
            try {
                List<Feed.Batch> batches = feed.fetch(clock.instant(), state.observed());
                baselineAttempted = "views".equals(feed.metric()) && !batches.isEmpty();
                for (int i=0;i<batches.size();i++) {
                    catalog.ingest(feed,batches.get(i),state.observed()!=null && i==batches.size()-1);
                }
            } catch (InterruptedException stop) {
                throw stop;
            } catch (Exception unavailable) {
                failure = unavailable;
            }
            // 正向索引暂时失效时也能补以前的空缺。补采失败不阻止最新批次入库。
            try {
                // 新日榜已在 fetch 中尝试相邻基线，缺失时留给下次检查，避免连续请求同一天。
                if (!baselineAttempted) repair(feed);
            } catch (InterruptedException stop) {
                throw stop;
            } catch (Exception missing) {
                if (failure == null) failure = missing;
            }
            if (failure == null) catalog.checked(feed.id(),false);
            else {
                String reason = reason(failure);
                catalog.failed(feed.id(),reason);
                LOG.warn("Retrying feed {} next interval ({})",feed.id(),reason);
            }
        } catch (InterruptedException stop) {
            Thread.currentThread().interrupt();
        } finally {
            catalog.endCollection(feed.id());
        }
    }

    private void repair(Feed feed) throws Exception {
        if (!Set.of("coverage","views").contains(feed.metric())) return;
        var gaps = catalog.gaps(feed);
        var deferred = retryAfter.computeIfAbsent(feed.id(),ignored -> new HashMap<>());
        Instant now = clock.instant();
        deferred.entrySet().removeIf(e -> !gaps.contains(e.getKey()) || !e.getValue().isAfter(now));
        var due = gaps.stream().filter(t -> !deferred.containsKey(t)).limit(4).toList();
        if (due.isEmpty()) return;
        // 同一个不可用批次每小时最多重试一次，避免一直挡住更早的空缺。
        for (Instant at : due) deferred.put(at,now.plus(Duration.ofHours(1)));
        var found = feed.backfill(due);
        if (!found.isEmpty()) catalog.backfill(feed,found);
    }

    static String reason(Exception failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof java.net.http.HttpTimeoutException || cause instanceof TimeoutException
                    || cause instanceof java.net.SocketTimeoutException) return "timeout";
            if (cause instanceof java.net.SocketException || cause instanceof java.net.UnknownHostException
                    || cause instanceof javax.net.ssl.SSLException) return "connection";
            if (cause instanceof org.springframework.dao.DataAccessException) return "storage";
            if (cause instanceof java.io.IOException && String.valueOf(cause.getMessage()).startsWith("数据源响应 HTTP ")) return "http";
            if (cause instanceof com.fasterxml.jackson.core.JsonProcessingException
                    || cause instanceof IllegalArgumentException || cause instanceof java.util.zip.ZipException) return "parse";
        }
        return "unavailable";
    }
}
