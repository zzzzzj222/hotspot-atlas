package io.hotspots;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class DataTransferTest {
    @TempDir Path dir;
    private final Map<String,String> env = new HashMap<>();
    private final ByteArrayOutputStream output = new ByteArrayOutputStream();

    private String url(String name) {
        return "jdbc:h2:file:" + dir.resolve(name) + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE";
    }

    private Connection open(String name) throws Exception {
        return DriverManager.getConnection(url(name) + ";IFEXISTS=TRUE", "sa", "");
    }

    private void setup(String... tenants) throws Exception {
        env.put("HOTSPOTS_COPY_PROJECT","test");
        for (String side : new String[]{"FROM","TO"}) {
            String prefix = "HOTSPOTS_" + side + "_";
            String name = side.equals("FROM") ? "old" : "new";
            env.put(prefix+"JDBC",url(name+"_catalog"));
            env.put(prefix+"TENANT_JDBC",url(name+"_{tenant}"));
            env.put(prefix+"DB_USER","sa");
            env.put(prefix+"DB_PASSWORD","");
        }
        init("old_catalog","catalog");
        try (var db = open("old_catalog"); var s = db.createStatement()) {
            for (String tenant : tenants) {
                s.execute("INSERT INTO hot_tenant VALUES('" + tenant + "')");
                init("old_" + tenant,"tenant/" + tenant);
            }
        }
    }

    private void init(String name, String scope) throws Exception {
        Flyway.configure().dataSource(url(name),"sa","")
                .locations(scope.equals("catalog") ? "classpath:db/migration" : "classpath:db/private")
                .load().migrate();
        try (var db = open(name); var s = db.prepareStatement("INSERT INTO hot_scope VALUES(1,?)")) {
            s.setString(1,"test/" + scope);
            s.executeUpdate();
        }
    }

    private int run() {
        output.reset();
        return DataTransfer.execute(env,new PrintStream(output));
    }

    private void assertValue(String database, String query, String expected) throws Exception {
        try (var db = open(database); var s = db.createStatement(); var r = s.executeQuery(query)) {
            assertTrue(r.next());
            assertEquals(expected, r.getString(1));
            assertFalse(r.next());
        }
    }

    @Test void transfersTwoTenantsWithHistoryReceiptsAndNullsAndRejectsSecondRun() throws Exception {
        setup("0","org_2");
        try (var db = open("old_catalog"); var s = db.createStatement()) {
            s.execute("INSERT INTO hot_source VALUES('src', 3, NULL, FALSE)");
            s.execute("INSERT INTO hot_batch VALUES('src', 4, 5, TRUE)");
            s.execute("INSERT INTO hot_nonce VALUES('discard', 123)");
            s.execute("INSERT INTO hot_story VALUES(REPEAT('a',64),'src','中文 · 🧪','https://example.org',"
                    + "REPEAT('b',64),'测试','其他',1,4,99,NULL)");
            s.execute("INSERT INTO hot_point SELECT REPEAT('a',64), x, x*3, 0 FROM SYSTEM_RANGE(1,519) AS r(x)");
            s.execute("INSERT INTO hot_mention VALUES(REPEAT('a',64),4,'报道方'),(REPEAT('a',64),4,'第二家')");
        }
        for (String name : new String[]{"0","org_2"}) {
            try (var db = open("old_" + name); var s = db.createStatement()) {
                s.execute("INSERT INTO hot_subscription VALUES(RANDOM_UUID(),'owner','关键词"+name+"','','src','new','23:00','05:00',TRUE,75)");
                s.execute("INSERT INTO hot_delivery VALUES('src',77)");
                s.execute("INSERT INTO hot_alert VALUES(RANDOM_UUID(),'owner',REPEAT('a',64),4,'src','标题','提醒',10,12),"
                        + "(RANDOM_UUID(),'other',REPEAT('a',64),4,'src','标题','提醒',10,NULL)");
            }
        }
        assertEquals(0,run(),output::toString);
        assertValue("old_catalog","SELECT count(*) FROM hot_nonce","1");
        assertValue("new_catalog","SELECT count(*) FROM hot_nonce","0");
        assertValue("new_catalog","SELECT title FROM hot_story WHERE delta IS NULL","中文 · 🧪");
        assertValue("new_catalog","SELECT count(*) FROM hot_point","519");
        assertValue("new_catalog","SELECT count(*) FROM hot_tenant","2");
        for (String name : new String[]{"0","org_2"}) {
            assertValue("new_"+name,"SELECT scope_name FROM hot_scope","test/tenant/"+name);
            assertValue("new_"+name,"SELECT keyword_text FROM hot_subscription WHERE owner_id='owner' AND enabled","关键词"+name);
            assertValue("new_"+name,"SELECT read_at FROM hot_alert WHERE owner_id='owner'","12");
            assertValue("new_"+name,"SELECT owner_id FROM hot_alert WHERE read_at IS NULL","other");
            assertValue("new_"+name,"SELECT cursor_at FROM hot_delivery","77");
        }
        assertNotEquals(0,run());
        assertValue("new_catalog","SELECT count(*) FROM hot_point","519");
    }

    @Test void wrongScopeAndMissingTenantNeverCreateDatabases() throws Exception {
        setup("a","b");
        env.put("HOTSPOTS_COPY_PROJECT","another");
        assertNotEquals(0,run());
        env.put("HOTSPOTS_COPY_PROJECT","test");
        try (var db = open("old_b"); var s = db.createStatement()) {
            s.execute("UPDATE hot_scope SET scope_name='test/tenant/a'");
        }
        assertNotEquals(0,run());
        assertFalse(Files.exists(dir.resolve("new_a.mv.db")));
        env.put("HOTSPOTS_FROM_TENANT_JDBC",url("absent_{tenant}"));
        assertNotEquals(0,run());
        assertFalse(Files.exists(dir.resolve("absent_a.mv.db")));
        assertFalse(Files.exists(dir.resolve("new_catalog.mv.db")));
    }

    @Test void preflightsEveryTargetAndRejectsAliasesOrAdditionalOptions() throws Exception {
        setup("a","b");
        init("new_b","tenant/b");
        assertNotEquals(0,run());
        assertFalse(Files.exists(dir.resolve("new_a.mv.db")));
        env.put("HOTSPOTS_TO_TENANT_JDBC",url("another_{tenant}"));
        env.put("HOTSPOTS_TO_JDBC",url("another_a"));
        assertNotEquals(0,run());
        assertFalse(Files.exists(dir.resolve("another_a.mv.db")));
        env.put("HOTSPOTS_TO_JDBC","jdbc:mysql://localhost/newdb?password=private-value");
        env.put("HOTSPOTS_TO_TENANT_JDBC","jdbc:mysql://localhost/client_{tenant}");
        assertNotEquals(0,run());
        assertFalse(output.toString().contains("private-value"));
        env.remove("HOTSPOTS_FROM_DB_PASSWORD");
        assertNotEquals(0,run());
    }

    @Test void preservesCatalogWithoutRegisteredTenants() throws Exception {
        setup();
        assertEquals(0,run(),output::toString);
        assertValue("new_catalog","SELECT scope_name FROM hot_scope","test/catalog");
        assertFalse(Files.exists(dir.resolve("new_0.mv.db")));
    }
}
