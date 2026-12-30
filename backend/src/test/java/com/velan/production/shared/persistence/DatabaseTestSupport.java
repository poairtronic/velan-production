package com.velan.production.shared.persistence;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.Assumptions;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.junit.jupiter.api.Assertions.fail;

/**
 * Shared database test harness for Phase 8+ tests.
 * Skips when DATABASE_URL is unset unless REQUIRE_DB_TESTS=true, in which case
 * it fails.
 */
public final class DatabaseTestSupport {

    private static final Set<String> SEED_TABLES = Set.of(
            "flyway_schema_history",
            "roles",
            "role_permissions",
            "departments",
            "users",
            "notification_policy_rules",
            "email_event_settings");
    private static final String SYSTEM_DEPARTMENT_ID = "11111111-1111-4111-8111-111111111001";
    private static final String SYSTEM_USER_ID = "00000000-0000-0000-0000-000000000000";
    private static final ConcurrentHashMap<DbKey, SharedSchema> SHARED_SCHEMAS = new ConcurrentHashMap<>();

    private record DbKey(String jdbcUrl, String username) {
    }

    private static final class SharedSchema {
        final String schemaName;
        final ReentrantLock lock = new ReentrantLock();
        final HikariDataSource dataSource;
        final String resetSql;

        SharedSchema(String schemaName, HikariDataSource dataSource, String resetSql) {
            this.schemaName = schemaName;
            this.dataSource = dataSource;
            this.resetSql = resetSql;
        }
    }

    private DatabaseTestSupport() {
    }

    public record DbConfig(String jdbcUrl, String username, String password) {
    }

    @FunctionalInterface
    public interface SchemaAction {
        void execute(Connection conn, String schema) throws Exception;
    }

    public static DbConfig requireDatabaseUrl() {
        return resolveConfig("DATABASE_URL", false);
    }

    public static DbConfig requireDirectOrPooledUrl() {
        return resolveConfig("DATABASE_DIRECT_URL", true);
    }

    static DbConfig resolveConfig(
            String primaryEnv,
            boolean fallbackToDatabaseUrl,
            java.util.function.Function<String, String> envReader,
            java.util.function.Function<String, String> propReader) {
        String rawUrl = readVar(primaryEnv, envReader, propReader);
        if ((rawUrl == null || rawUrl.isBlank()) && fallbackToDatabaseUrl) {
            rawUrl = readVar("DATABASE_URL", envReader, propReader);
        }

        boolean valid = isValidDbUrl(rawUrl);
        if (!valid) {
            String requireDb = readVar("REQUIRE_DB_TESTS", envReader, propReader);
            if ("true".equalsIgnoreCase(requireDb)) {
                fail("REQUIRE_DB_TESTS=true but " + primaryEnv + " / DATABASE_URL is not configured");
            }
            Assumptions.assumeTrue(false, primaryEnv + " is not configured; skipping database test");
        }

        String nonNullUrl = java.util.Objects.requireNonNull(rawUrl);
        String jdbcUrl = nonNullUrl.startsWith("jdbc:") ? nonNullUrl : "jdbc:" + nonNullUrl;
        if (!jdbcUrl.contains("sslmode=") && jdbcUrl.contains("neon.tech")) {
            jdbcUrl = jdbcUrl.contains("?") ? jdbcUrl + "&sslmode=require" : jdbcUrl + "?sslmode=require";
        }
        String user = readVar("DB_USER", envReader, propReader);
        String pass = readVar("DB_PASSWORD", envReader, propReader);
        return new DbConfig(jdbcUrl, user, pass != null ? pass : "");
    }

    private static DbConfig resolveConfig(String primaryEnv, boolean fallbackToDatabaseUrl) {
        return resolveConfig(primaryEnv, fallbackToDatabaseUrl, System::getenv, System::getProperty);
    }

    private static String readVar(
            String key,
            java.util.function.Function<String, String> envReader,
            java.util.function.Function<String, String> propReader) {
        String val = envReader.apply(key);
        if (val == null || val.isBlank()) {
            val = propReader.apply(key);
        }
        return val;
    }

    private static boolean isValidDbUrl(String url) {
        return url != null
                && !url.isBlank()
                && !url.contains("USER:PASSWORD")
                && !url.contains("ep-xxx")
                && !url.contains("placeholder")
                && !url.contains("HOST");
    }

    public static DataSource openDataSource(DbConfig cfg) {
        if (cfg.username() != null && !cfg.username().isBlank()) {
            return new DriverManagerDataSource(cfg.jdbcUrl(), cfg.username(), cfg.password());
        }
        return new DriverManagerDataSource(cfg.jdbcUrl());
    }

    public static JdbcTemplate openJdbcTemplate(DbConfig cfg) {
        return new JdbcTemplate(openDataSource(cfg));
    }

    public static Connection openConnection(DbConfig cfg) throws SQLException {
        if (cfg.username() != null && !cfg.username().isBlank()) {
            return DriverManager.getConnection(cfg.jdbcUrl(), cfg.username(), cfg.password());
        }
        return DriverManager.getConnection(cfg.jdbcUrl());
    }

    public static void withIsolatedSchema(DbConfig cfg, String prefix, SchemaAction action) throws Exception {
        String schema = prefix + "_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        try (Connection conn = openConnection(cfg)) {
            try (Statement st = conn.createStatement()) {
                st.execute("CREATE SCHEMA " + schema);
            }
            try {
                action.execute(conn, schema);
            } finally {
                try (Statement st = conn.createStatement()) {
                    st.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
                }
            }
        }
    }

    public static MigrateResult migrateSchema(DbConfig cfg, String schema) {
        return Flyway.configure()
                .dataSource(cfg.jdbcUrl(), cfg.username(), cfg.password())
                .schemas(schema)
                .locations("classpath:db/migration")
                .validateOnMigrate(true)
                .cleanDisabled(true)
                .baselineOnMigrate(false)
                .load()
                .migrate();
    }

    /**
     * Executes {@code action} against a JVM-shared migrated schema, resetting all
     * non-seed tables
     * before each invocation under an exclusive lock. Seed data ({@code roles},
     * {@code role_permissions},
     * the {@code SYSTEM} department row, and {@code flyway_schema_history}) is
     * preserved.
     */
    public static void withMigratedSchema(DbConfig cfg, String prefix, SchemaAction action) throws Exception {
        SharedSchema shared = getOrCreateSharedSchema(cfg);
        shared.lock.lock();
        try (Connection conn = shared.dataSource.getConnection()) {
            try {
                try (Statement st = conn.createStatement()) {
                    st.execute("SET search_path TO " + shared.schemaName);
                    st.execute(shared.resetSql);
                }
                action.execute(conn, shared.schemaName);
            } finally {
                if (!conn.isClosed() && !conn.getAutoCommit()) {
                    conn.setAutoCommit(true);
                }
            }
        } finally {
            shared.lock.unlock();
        }
    }

    /**
     * Returns the pooled {@link DataSource} bound to {@code schema} when using the
     * shared migrated
     * schema, or a new {@link DataSource} otherwise. Callers must not close the
     * returned DataSource.
     */
    public static DataSource getSharedDataSource(DbConfig cfg, String schema) {
        SharedSchema shared = SHARED_SCHEMAS
                .get(new DbKey(cfg.jdbcUrl(), cfg.username() != null ? cfg.username() : ""));
        if (shared != null && shared.schemaName.equals(schema)) {
            return shared.dataSource;
        }
        DriverManagerDataSource ds = (DriverManagerDataSource) openDataSource(cfg);
        ds.setSchema(schema);
        return ds;
    }

    private static SharedSchema getOrCreateSharedSchema(DbConfig cfg) {
        DbKey key = new DbKey(cfg.jdbcUrl(), cfg.username() != null ? cfg.username() : "");
        return SHARED_SCHEMAS.computeIfAbsent(key, k -> createSharedSchema(cfg));
    }

    private static SharedSchema createSharedSchema(DbConfig cfg) {
        String schema = "velan_test_shared_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        try (Connection conn = openConnection(cfg); Statement st = conn.createStatement()) {
            st.execute("CREATE SCHEMA " + schema);
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to create shared test schema " + schema, e);
        }

        migrateSchema(cfg, schema);

        String resetSql;
        try (Connection conn = openConnection(cfg)) {
            resetSql = buildResetSql(conn, schema);
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to inspect tables in shared test schema " + schema, e);
        }

        HikariConfig hc = new HikariConfig();
        hc.setJdbcUrl(cfg.jdbcUrl());
        if (cfg.username() != null && !cfg.username().isBlank()) {
            hc.setUsername(cfg.username());
            hc.setPassword(cfg.password());
        }
        hc.setSchema(schema);
        hc.setConnectionInitSql("SET search_path TO " + schema);
        hc.setMaximumPoolSize(12);
        hc.setMinimumIdle(2);
        hc.setConnectionTimeout(30_000);
        hc.setPoolName("velan-test-" + schema);
        HikariDataSource ds = new HikariDataSource(hc);

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                ds.close();
            } catch (Exception ignored) {
            }
            try (Connection conn = openConnection(cfg); Statement st = conn.createStatement()) {
                st.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
            } catch (Exception ignored) {
            }
        }, "velan-test-schema-cleanup-" + schema));

        return new SharedSchema(schema, ds, resetSql);
    }

    private static String buildResetSql(Connection conn, String schema) throws SQLException {
        List<String> tables = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT table_name FROM information_schema.tables "
                        + "WHERE table_schema = ? AND table_type = 'BASE TABLE' ORDER BY table_name")) {
            ps.setString(1, schema);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String table = rs.getString(1);
                    if (!SEED_TABLES.contains(table)) {
                        tables.add(schema + "." + table);
                    }
                }
            }
        }
        StringBuilder sql = new StringBuilder();
        if (!tables.isEmpty()) {
            sql.append("TRUNCATE TABLE ")
                    .append(tables.stream().collect(Collectors.joining(", ")))
                    .append(" RESTART IDENTITY CASCADE;\n");
        }
        sql.append("DELETE FROM ").append(schema).append(".users WHERE id <> '")
                .append(SYSTEM_USER_ID).append("';\n");
        sql.append("DELETE FROM ").append(schema).append(".departments WHERE id <> '")
                .append(SYSTEM_DEPARTMENT_ID).append("';");
        return sql.toString();
    }
}
