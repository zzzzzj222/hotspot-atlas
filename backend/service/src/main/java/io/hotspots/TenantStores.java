package io.hotspots;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Private subscriptions and receipts never live in the shared catalog. */
@Component
final class TenantStores implements AutoCloseable {
    record Store(JdbcTemplate jdbc,TransactionTemplate tx,HikariDataSource pool) {}
    private final JdbcTemplate catalog;
    private final Map<String,Store> stores = new ConcurrentHashMap<>();
    private final String template, username, password, project;

    TenantStores(JdbcTemplate catalog, @Value("${spring.datasource.url}") String url,
                 @Value("${HOTSPOTS_TENANT_JDBC:}") String template,
                 @Value("${spring.datasource.username}") String username,
                 @Value("${spring.datasource.password:}") String password,
                 @Value("${HOTSPOTS_PROJECT}") String project) {
        this.catalog=catalog;
        this.project=project;
        this.username=username;
        this.password=password;
        if (template.isBlank() && url.startsWith("jdbc:h2:"))
            template = url.replaceFirst("(?<=[:/])catalog(?=;|$)", "tenant_{tenant}");
        if (!template.contains("{tenant}") || !template.split(";",2)[0].split("\\?",2)[0].contains("{tenant}"))
            throw new IllegalArgumentException("HOTSPOTS_TENANT_JDBC must include {tenant} in the database name");
        this.template=template;
        bind(catalog,"catalog");
    }

    private void bind(JdbcTemplate jdbc,String scope) {
        String actual = jdbc.query("select scope_name from hot_scope where slot=1",
                (rs,i)->rs.getString(1)).stream().findFirst().orElse(null);
        String expected = project+"/"+scope;
        if (actual == null) jdbc.update("insert into hot_scope(slot,scope_name) values(1,?)",expected);
        else if (!expected.equals(actual)) throw new IllegalStateException("Incorrect project or database mapping");
    }

    List<String> registered() {
        return catalog.query("select tenant_id from hot_tenant",(rs,i)->rs.getString(1));
    }

    Store get(String tenant) {
        if (!tenant.matches("[a-z0-9][a-z0-9_-]{0,47}")) throw new IllegalArgumentException();
        return stores.computeIfAbsent(tenant,this::create);
    }

    private Store create(String tenant) {
        HikariConfig c = new HikariConfig();
        c.setJdbcUrl(template.replace("{tenant}",tenant));
        c.setUsername(username);
        c.setPassword(password);
        c.setMaximumPoolSize(2);
        c.setMinimumIdle(0);
        c.setConnectionTimeout(5000);
        c.setIdleTimeout(60000);
        HikariDataSource pool = new HikariDataSource(c);
        try {
            Flyway.configure().dataSource(pool).locations("classpath:db/private")
                    .cleanDisabled(true).validateMigrationNaming(true).load().migrate();
            JdbcTemplate jdbc = new JdbcTemplate(pool);
            bind(jdbc,"tenant/"+tenant);
            catalog.update("insert into hot_tenant(tenant_id) values(?) on duplicate key update tenant_id=values(tenant_id)",tenant);
            return new Store(jdbc, new TransactionTemplate(new DataSourceTransactionManager(pool)),pool);
        } catch (RuntimeException failure) {
            pool.close();
            throw failure;
        }
    }

    @Override public void close() { stores.values().forEach(store->store.pool.close()); }
}
