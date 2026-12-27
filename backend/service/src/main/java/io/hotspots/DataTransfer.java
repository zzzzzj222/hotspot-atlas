package io.hotspots;

import org.flywaydb.core.Flyway;

import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.sql.*;
import java.util.*;

/** Offline, same-project copy into fresh databases. Never starts Spring or mutates the source. */
final class DataTransfer {
    // Key columns come first in the V1 schema, except hot_scope which is copied separately.
    private static final Map<String,Integer> CATALOG = Map.of(
            "hot_source",1, "hot_batch",2, "hot_story",1, "hot_point",2, "hot_mention",3, "hot_tenant",1);
    private static final Map<String,Integer> PRIVATE = Map.of(
            "hot_subscription",1, "hot_alert",1, "hot_delivery",1);
    private static final int BATCH = 256;
    private static final String H2 = "jdbc:h2:file:";
    private static final String H2_OPTIONS = ";MODE=MySQL;DATABASE_TO_LOWER=TRUE";
    private static final String MYSQL_OPTION = "(?:characterEncoding|serverTimezone|connectionTimeZone|useUnicode"
            + "|sslMode|useSSL|allowPublicKeyRetrieval|connectTimeout|socketTimeout)=[a-zA-Z0-9_:+./-]+";

    static int run(String[] args) {
        // This process exits after the command. JDBC/Flyway diagnostics may include private URLs or values.
        PrintStream status = System.out;
        var sink = new PrintStream(OutputStream.nullOutputStream());
        System.setOut(sink);
        System.setErr(sink);
        if (!Arrays.equals(args, new String[]{"--copy-data"})) {
            status.println("仅支持 --copy-data，连接配置必须通过环境变量传入。");
            return 2;
        }
        return execute(System.getenv(), status);
    }

    private static class Refused extends RuntimeException {
        Refused(String reason) { super(reason); }
    }

    private static void check(boolean ok, String reason) {
        if (!ok) throw new Refused(reason);
    }

    private static String required(Map<String,String> env, String key) {
        String value = env.get(key);
        check(value != null && (!value.isBlank() || key.endsWith("_PASSWORD")), "请设置 " + key);
        return value;
    }

    private static final class Endpoint {
        final String catalog, tenant, user, password;

        Endpoint(Map<String,String> env, String prefix) {
            catalog = required(env, prefix + "JDBC");
            tenant = required(env, prefix + "TENANT_JDBC");
            user = required(env, prefix + "DB_USER");
            password = required(env, prefix + "DB_PASSWORD");
            String name = tenant.split("[;?]", 2)[0];
            check(name.substring(name.lastIndexOf('/') + 1).contains("{tenant}")
                    && tenant.indexOf("{tenant}") == tenant.lastIndexOf("{tenant}"),
                    "租户库名称必须包含一个 {tenant}");
            check(catalog.startsWith(H2) == tenant.startsWith(H2), "同一端必须使用同一种数据库");
            url(null);
            url("0");
        }

        String url(String id) {
            String url = id == null ? catalog : tenant.replace("{tenant}", id);
            if (url.startsWith(H2)) {
                String path = url.substring(H2.length()).split(";",2)[0];
                check(!path.isBlank() && !path.matches(".*[{}?].*") && !path.endsWith(".mv.db")
                        && (url.equals(H2 + path) || url.equalsIgnoreCase(H2 + path + H2_OPTIONS)),
                        "H2 请使用文件路径及标准 MySQL 兼容参数");
                return H2 + Path.of(path).toAbsolutePath().normalize() + H2_OPTIONS;
            }
            check(url.matches("jdbc:mysql://(?:[\\w.-]+|\\[[a-fA-F0-9:]+])(?::\\d{1,5})?/[\\w-]{1,64}"
                    + "(?:\\?" + MYSQL_OPTION + "(?:&" + MYSQL_OPTION + ")*)?"), "不支持该 JDBC 地址或参数");
            return url;
        }

        Connection open(String id, boolean source) throws SQLException {
            String url = url(id);
            if (source && url.startsWith(H2)) url += ";IFEXISTS=TRUE;ACCESS_MODE_DATA=r;TRACE_LEVEL_FILE=0";
            return DriverManager.getConnection(url, user, password);
        }

        void emptyTarget(String id, Set<String> destinations) throws Exception {
            String url = url(id);
            String location;
            if (url.startsWith(H2)) {
                Path file = Path.of(url.substring(H2.length(), url.indexOf(';')) + ".mv.db");
                check(Files.notExists(file, LinkOption.NOFOLLOW_LINKS), "目标 H2 文件已存在");
                location = file.toFile().getCanonicalPath();
            } else {
                try (var db = open(id, false); var s = db.createStatement();
                     var rows = s.executeQuery("SELECT @@server_uuid, DATABASE()")) {
                    check(rows.next() && rows.getString(2) != null, "目标库不存在");
                    location = rows.getString(1) + "/" + rows.getString(2).toLowerCase(Locale.ROOT);
                    check(tables(db).isEmpty(), "目标 MySQL 库非空");
                }
            }
            check(destinations.add(location), "多个目标映射到同一物理库");
        }
    }

    private record Job(String tenant, String scope) {
        Map<String,Integer> tablesToCopy() { return tenant == null ? CATALOG : PRIVATE; }

        void validate(Connection db) throws SQLException {
            var expected = new HashSet<>(tablesToCopy().keySet());
            expected.addAll(List.of("hot_scope","flyway_schema_history"));
            if (tenant == null) expected.add("hot_nonce");
            check(tables(db).equals(expected), "库中表与本版本不匹配");
            try (var s = db.createStatement(); var r = s.executeQuery("SELECT slot,scope_name FROM hot_scope")) {
                check(r.next() && r.getInt(1) == 1 && scope.equals(r.getString(2)) && !r.next(),
                        "项目、目录库或租户映射不符");
            }
            try (var s = db.createStatement(); var r = s.executeQuery(
                    "SELECT version,script,success FROM flyway_schema_history WHERE version IS NOT NULL")) {
                String script = tenant == null ? "V1__catalog.sql" : "V1__inbox.sql";
                check(r.next() && "1".equals(r.getString(1)) && script.equals(r.getString(2))
                        && r.getBoolean(3) && !r.next(), "迁移版本不匹配");
            }
        }
    }

    private static Set<String> tables(Connection db) throws SQLException {
        String schema = db.getMetaData().getDatabaseProductName().equals("H2") ? "CURRENT_SCHEMA" : "DATABASE()";
        Set<String> names = new HashSet<>();
        try (var s = db.createStatement(); var r = s.executeQuery(
                "SELECT table_name FROM information_schema.tables WHERE table_schema=" + schema)) {
            while (r.next()) names.add(r.getString(1));
        }
        return names;
    }

    private static List<Job> plan(Endpoint source, String project) throws SQLException {
        Job catalog = new Job(null, project + "/catalog");
        var jobs = new ArrayList<Job>();
        try (var db = source.open(null,true); var s = db.createStatement()) {
            db.setReadOnly(true);
            catalog.validate(db);
            try (var tenants = s.executeQuery("SELECT tenant_id FROM hot_tenant ORDER BY tenant_id")) {
                while (tenants.next()) {
                    String id = tenants.getString(1);
                    check(id.matches("[a-z0-9][a-z0-9_-]{0,47}"), "租户编号无效");
                    jobs.add(new Job(id,project + "/tenant/" + id));
                }
            }
        }
        for (var job : jobs) {
            try (var db = source.open(job.tenant, true)) {
                db.setReadOnly(true);
                job.validate(db);
            }
        }
        jobs.add(catalog);
        return jobs;
    }

    static int execute(Map<String,String> env, PrintStream status) {
        try {
            String project = required(env, "HOTSPOTS_COPY_PROJECT");
            check(project.matches("[A-Za-z0-9_-]{1,64}"), "项目标识无效");
            var source = new Endpoint(env, "HOTSPOTS_FROM_");
            var target = new Endpoint(env, "HOTSPOTS_TO_");
            var jobs = plan(source,project);
            var destinations = new HashSet<String>();
            for (var job : jobs) target.emptyTarget(job.tenant, destinations);
            status.println("预检通过。租户库 " + (jobs.size()-1) + " 个，目录库 1 个。");
            for (int i=0; i<jobs.size(); i++) {
                Job job = jobs.get(i);
                status.println(job.tenant == null ? "复制目录库" : "复制租户库 #" + (i+1));
                if (job.tenant == null) check(jobs.equals(plan(source,project)), "迁移期间租户清单变化");
                copy(job, source, target, status);
            }
            status.println("复制和校验完成。未复制签名防重放记录。");
            return 0;
        } catch (Refused e) {
            status.println("迁移中止。" + e.getMessage());
        } catch (Exception failure) {
            status.println("迁移中止。请核对连接权限、库结构和数据兼容性。");
        }
        return 1;
    }

    private static void copy(Job job, Endpoint from, Endpoint to, PrintStream status) throws Exception {
        try (var src = from.open(job.tenant, true)) {
            src.setReadOnly(true);
            src.setAutoCommit(false);
            job.validate(src);
            to.emptyTarget(job.tenant, new HashSet<>());
            Flyway.configure().dataSource(to.url(job.tenant), to.user, to.password)
                    .locations(job.tenant == null ? "classpath:db/migration" : "classpath:db/private")
                    .cleanDisabled(true).validateMigrationNaming(true).load().migrate();
            try (var dest = to.open(job.tenant, false)) {
                dest.setAutoCommit(false);
                try {
                    try (var bind = dest.prepareStatement("INSERT INTO hot_scope(slot,scope_name) VALUES(1,?)")) {
                        bind.setString(1,job.scope);
                        bind.executeUpdate();
                    }
                    job.validate(dest);
                    for (var table : job.tablesToCopy().entrySet()) {
                        long count = copyTable(src,dest,table.getKey(),table.getValue());
                        status.println("已核对 " + table.getKey() + " " + count + " 行");
                    }
                    dest.commit();
                } catch (Exception failure) {
                    dest.rollback();
                    throw failure;
                }
            }
        }
    }

    private static List<String> columns(ResultSet r) throws SQLException {
        var meta = r.getMetaData();
        var fields = new ArrayList<String>();
        for (int i=1; i<=meta.getColumnCount(); i++) fields.add(meta.getColumnName(i).toLowerCase(Locale.ROOT));
        return fields;
    }

    private static List<Object> row(ResultSet r, List<String> fields) throws SQLException {
        var row = new ArrayList<>();
        for (int i=1; i<=fields.size(); i++) {
            Object value = switch(fields.get(i-1)) {
                case "failed","enabled","notify" -> r.getBoolean(i);
                default -> r.getMetaData().getColumnType(i) == Types.BIGINT ? r.getLong(i) : r.getString(i);
            };
            row.add(r.wasNull() ? null : value);
        }
        return row;
    }

    private static String placeholders(int count) {
        return "(" + String.join(",",Collections.nCopies(count,"?")) + ")";
    }

    private static long copyTable(Connection src, Connection dest, String table, int keys) throws SQLException {
        String select = "SELECT * FROM " + table;
        long count = 0;
        try (var read = src.createStatement(ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY);
             var check = dest.createStatement()) {
            if (src.getMetaData().getDatabaseProductName().equals("MySQL")) read.setFetchSize(Integer.MIN_VALUE);
            try (var rows = read.executeQuery(select)) {
                var fields = columns(rows);
                try (var target = check.executeQuery(select + " WHERE 1=0")) {
                    check(fields.equals(columns(target)), "字段与目标版本不符");
                }
                String sql = "INSERT INTO " + table + " VALUES " + placeholders(fields.size());
                try (var insert = dest.prepareStatement(sql)) {
                    while (rows.next()) {
                        var batch = new ArrayList<List<Object>>();
                        do {
                            var values = row(rows,fields);
                            for (int i=0; i<values.size(); i++) insert.setObject(i+1,values.get(i));
                            insert.addBatch();
                            batch.add(values);
                        } while (batch.size()<BATCH && rows.next());
                        insert.executeBatch();
                        verify(dest, select, fields, keys, batch);
                        count += batch.size();
                    }
                }
            }
            try (var total = check.executeQuery("SELECT COUNT(*) FROM " + table)) {
                check(total.next() && total.getLong(1)==count,"迁移行数不符");
            }
        }
        return count;
    }

    // Match by the entire primary key, independent of H2/MySQL sort order and collation.
    private static void verify(Connection db, String select, List<String> fields, int keys,
                               List<List<Object>> batch) throws SQLException {
        String key = String.join(",", fields.subList(0,keys));
        String tuples = String.join(",",Collections.nCopies(batch.size(),keys == 1 ? "?" : placeholders(keys)));
        String sql = select + " WHERE (" + key + ") IN (" + tuples + ")";
        var expected = new HashSet<>(batch);
        try (var query = db.prepareStatement(sql)) {
            int param = 1;
            for (var values : batch) {
                for (int i=0; i<keys; i++) query.setObject(param++,values.get(i));
            }
            try (var r = query.executeQuery()) {
                while (r.next()) check(expected.remove(row(r,fields)), "写入值有变化");
            }
        }
        check(expected.isEmpty(), "目标库缺少迁移数据");
    }
}
