package io.hotspots;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

/** 只由 tools/verify_mysql.py --retention 在专用临时容器中运行。 */
@EnabledIfEnvironmentVariable(named = "HOTSPOTS_TEST_MYSQL_PORT", matches = "[0-9]{1,5}")
class CatalogRetentionMySqlIT {
    private static final String PROJECT = "hotspot-test";
    private static final Instant NOW = Instant.parse("2026-12-25T18:00:00Z"); // 上海时间 02:00
    private static final long EDGE = NOW.minus(Duration.ofDays(5)).toEpochMilli();
    private static final List<String> RAW = List.of("hot_batch", "hot_story", "hot_point", "hot_mention");

    @Test
    void cleanAndRestoreIntoFreshDatabases(@TempDir Path backup) {
        String port = System.getenv("HOTSPOTS_TEST_MYSQL_PORT");
        String password = System.getenv("HOTSPOTS_TEST_MYSQL_PASSWORD");
        assertTrue(password.matches("[0-9a-f]{48}"));
        String base = "jdbc:mysql://127.0.0.1:" + port + "/";
        String options = "?sslMode=REQUIRED&connectionTimeZone=UTC";
        String url = base + "hot_catalog" + options;
        String tenants = base + "hot_tenant_{tenant}" + options;
        var source = new DriverManagerDataSource(url, "hot_test", password);
        var db = new JdbcTemplate(source);
        assertEquals(System.getenv("HOTSPOTS_TEST_MYSQL_UUID"), db.queryForObject("select @@server_uuid", String.class));
        assertEquals(0, db.queryForObject("""
                select count(*) from information_schema.tables where table_schema in
                ('hot_catalog','hot_tenant_1','hot_tenant_2','copy_hot_catalog','copy_hot_tenant_1','copy_hot_tenant_2')
                """, Integer.class));
        Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();
        seed(db, url, tenants, password);
        var original = snapshot(db, "");
        var mysql = endpoint(url, tenants, "hot_test", password);
        var h2 = endpoint("jdbc:h2:file:" + backup.resolve("catalog"),
                "jdbc:h2:file:" + backup.resolve("tenant_{tenant}"), "sa", "");
        transfer(mysql, h2);

        var retention = new CatalogRetention(db);
        assertEquals(0, retention.afterDelivery(NOW.minusSeconds(1)));
        int deleted = 0;
        for (int round = 0; round < 4; round++) {
            int count = retention.clean(NOW);
            if (count == 0) break;
            assertTrue(count > 0 && count <= 4000);
            deleted += count;
            for (String table : List.of("hot_point", "hot_mention")) {
                assertEquals(0, db.queryForObject("select count(*) from " + table +
                        " c left join hot_story s on c.story_id=s.id where s.id is null", Integer.class));
                if (round == 0) assertEquals(5, db.queryForObject("select count(*) from " + table, Integer.class));
            }
            assertEquals(0, db.queryForObject("""
                    select count(*) from hot_story s left join hot_batch b
                    on s.feed_id=b.feed_id and s.observed_at=b.observed_at where b.feed_id is null
                    """, Integer.class));
            if (round == 0) {
                for (String table : List.of("hot_story", "hot_batch")) {
                    assertTrue(db.queryForObject("select count(*) from " + table, Integer.class) >= 4);
                }
            }
        }
        assertEquals(1001 * 4 + 2, deleted);
        assertEquals(0, retention.clean(NOW));
        // 时间刚好 5 天、延迟入库刚满 1 小时、首次出现已过期但最近仍上榜的热点均保留。
        for (String table : RAW) {
            assertEquals(List.of(EDGE - 1, EDGE, NOW.toEpochMilli()),
                    db.queryForList("select observed_at from " + table + " order by observed_at", Long.class));
        }
        assertEquals(8, retention.afterDelivery(NOW.plusMillis(1)));
        for (String table : RAW) {
            assertEquals(List.of(NOW.toEpochMilli()), db.queryForList("select observed_at from " + table, Long.class));
        }
        var cleaned = snapshot(db, "");
        original.forEach((table, rows) -> {
            if (!RAW.contains(table)) assertEquals(rows, cleaned.get(table), table);
        });

        transfer(h2, endpoint(base + "copy_hot_catalog" + options, base + "copy_hot_tenant_{tenant}" + options,
                "hot_test", password));
        assertTrue(original.equals(snapshot(db, "copy_")), "恢复后应与清理前逐字段一致");
        assertTrue(cleaned.equals(snapshot(db, "")), "恢复不应覆盖清理后的源库");
    }

    private static void seed(JdbcTemplate db, String url, String tenants, String password) {
        db.update("insert into hot_source values ('test',?,?,false)", NOW.toEpochMilli(), NOW.toEpochMilli());
        db.batchUpdate("insert into hot_batch values ('test',?,?,false)",
                IntStream.range(0, 1001).mapToObj(i -> new Object[]{EDGE - 2 - i, EDGE - 2 - i}).toList());
        db.update("insert into hot_batch values ('test',?,?,true),('test',?,?,false),('test',?,?,false)",
                EDGE - 1, NOW.minus(Duration.ofHours(1)).toEpochMilli(), EDGE, EDGE, NOW.toEpochMilli(), NOW.toEpochMilli());
        db.update("""
                insert into hot_story select sha2(observed_at,256), feed_id, '热榜', 'https://example.org/',
                sha2(observed_at,256), '测试', '新闻', observed_at, observed_at, 2, null from hot_batch
                """);
        db.update("update hot_story set first_at=? where observed_at=?", EDGE - 2, NOW.toEpochMilli());
        db.update("insert into hot_point select id,observed_at,amount,delta from hot_story");
        db.update("insert into hot_point select id,first_at,1,null from hot_story where first_at<observed_at");
        db.update("insert into hot_mention select story_id,observed_at,'测试' from hot_point");
        try (var stores = new TenantStores(db, url, tenants, "hot_test", password, PROJECT)) {
            for (String tenant : List.of("1", "2")) {
                var inbox = stores.get(tenant).jdbc();
                inbox.update("insert into hot_subscription values ('sub','7',?,'','test','new','','',true,?)",
                        "关键词" + tenant, EDGE - 2);
                inbox.update("insert into hot_alert values ('alert','7',sha2(?,256),?,'test',?,'正文',?,?)",
                        EDGE - 2, EDGE - 2, "提醒" + tenant, EDGE - 2, tenant.equals("1") ? null : EDGE);
                inbox.update("insert into hot_delivery values ('test',?)", EDGE - 2);
            }
        }
    }

    private static Map<String, Set<Map<String, Object>>> snapshot(JdbcTemplate db, String prefix) {
        var rows = new HashMap<String, Set<Map<String, Object>>>();
        for (String table : List.of("hot_source", "hot_tenant", "hot_scope", "hot_batch", "hot_story", "hot_point", "hot_mention")) {
            rows.put(table, new HashSet<>(db.queryForList("select * from " + prefix + "hot_catalog." + table)));
        }
        for (String tenant : List.of("hot_tenant_1.", "hot_tenant_2.")) {
            for (String table : List.of("hot_subscription", "hot_alert", "hot_delivery", "hot_scope")) {
                rows.put(tenant + table, new HashSet<>(db.queryForList("select * from " + prefix + tenant + table)));
            }
        }
        return rows;
    }

    private static Map<String, String> endpoint(String catalog, String tenants, String user, String password) {
        return Map.of("JDBC", catalog, "TENANT_JDBC", tenants, "DB_USER", user, "DB_PASSWORD", password);
    }

    private static void transfer(Map<String, String> from, Map<String, String> to) {
        var options = new HashMap<String, String>();
        options.put("HOTSPOTS_COPY_PROJECT", PROJECT);
        from.forEach((key, value) -> options.put("HOTSPOTS_FROM_" + key, value));
        to.forEach((key, value) -> options.put("HOTSPOTS_TO_" + key, value));
        assertEquals(0, DataTransfer.execute(options, System.out));
    }
}
