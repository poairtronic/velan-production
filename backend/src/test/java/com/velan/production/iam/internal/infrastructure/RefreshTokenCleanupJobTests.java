package com.velan.production.iam.internal.infrastructure;

import com.velan.production.shared.audit.AuditProperties;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.scheduling.SchedulingConfig;
import com.velan.production.shared.security.SecurityProperties;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.provider.jdbctemplate.JdbcTemplateLockProvider;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RefreshTokenCleanupJobTests {

    @Test
    void doesNotRegisterWhenSchedulingDisabled() {
        try (AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext()) {
            ctx.setEnvironment(new MockEnvironment().withProperty("app.scheduling.enabled", "false"));
            ctx.register(SchedulingConfig.class, RefreshTokenCleanupJob.class);
            ctx.refresh();
            assertEquals(0, ctx.getBeanNamesForType(RefreshTokenCleanupJob.class).length);
        }
    }

    @Test
    void deletesOnlyExpiredRowsOlderThanRetentionHandlesSelfFkAndAuditsOnlyWhenDeleted() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_ref_clean", (conn, schema) -> {
            javax.sql.DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            DataSourceTransactionManager txManager = new DataSourceTransactionManager(ds);
            Instant now = Instant.parse("2026-11-30T03:00:00Z");
            Clock clock = new Clock() {
                @Override public ZoneId getZone() { return ZoneOffset.UTC; }
                @Override public Clock withZone(ZoneId zone) { return this; }
                @Override public Instant instant() { return now; }
            };

            try (AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext()) {
                ctx.setEnvironment(new MockEnvironment().withProperty("app.scheduling.enabled", "true"));
                ctx.registerBean(JdbcTemplate.class, () -> jdbc);
                ctx.registerBean(PlatformTransactionManager.class, () -> txManager);
                ctx.registerBean(SecurityProperties.class, () -> new SecurityProperties(
                        new SecurityProperties.JwtConfig("01234567890123456789012345678901", Duration.ofHours(1), Duration.ofHours(12)),
                        new SecurityProperties.PasswordConfig(4),
                        new SecurityProperties.LockoutConfig(5, Duration.ofMinutes(15)),
                        new SecurityProperties.LoginRateLimitConfig(30),
                        new SecurityProperties.RefreshCleanupConfig("0 0 3 * * *", Duration.ofDays(7))));
                ctx.registerBean(AuditProperties.class, () -> new AuditProperties(
                        List.of("password", "passwordHash", "password_hash", "token", "secret")));
                ctx.registerBean(ObjectMapper.class, () -> new ObjectMapper());
                ctx.registerBean(Clock.class, () -> clock);
                ctx.register(TxConfig.class, JdbcAuthRepository.class, RefreshTokenCleanupJob.class);
                ctx.scan("com.velan.production.shared.audit");
                ctx.refresh();

                RefreshTokenCleanupJob job = ctx.getBean(RefreshTokenCleanupJob.class);

                // 0 rows -> 0 deleted, 0 audit rows
                assertEquals(0, job.cleanExpiredRefreshTokens());
                assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM audit_logs", Integer.class));

                UUID deptId = jdbc.queryForObject("SELECT id FROM departments WHERE code = 'SYSTEM'", UUID.class);
                UUID userId = UUID.randomUUID();
                jdbc.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) VALUES (?, 'Cleanup', 'clean.user', ?, 'EMP-CLN', ?)",
                        userId, new BCryptPasswordEncoder(4).encode("CleanPass1"), deptId);

                UUID familyId = UUID.randomUUID();
                UUID oldTargetId = UUID.randomUUID();
                UUID newerPointingToOldId = UUID.randomUUID();
                UUID recentExpiredId = UUID.randomUUID();
                UUID activeId = UUID.randomUUID();

                // Old target expired 8 days ago (deleted)
                insertToken(jdbc, oldTargetId, userId, "h1", familyId, now.minus(Duration.ofDays(9)), now.minus(Duration.ofDays(8)), null);
                // Newer token expired 2 days ago, but references oldTargetId via replaced_by?
                // Actually oldToken -> replaced_by -> newerToken: if newerToken is deleted or oldTarget is deleted:
                // Let's test both: oldPointingToNewer (deleted) and newerPointedByOld (kept, replaced_by set null if target deleted)
                insertToken(jdbc, newerPointingToOldId, userId, "h2", familyId, now.minus(Duration.ofDays(3)), now.minus(Duration.ofDays(2)), oldTargetId);
                insertToken(jdbc, recentExpiredId, userId, "h3", familyId, now.minus(Duration.ofDays(7)), now.minus(Duration.ofDays(6)), null);
                insertToken(jdbc, activeId, userId, "h4", familyId, now.minus(Duration.ofHours(1)), now.plus(Duration.ofHours(11)), null);

                int deleted = job.cleanExpiredRefreshTokens();
                assertEquals(1, deleted);

                // oldTargetId deleted; newerPointingToOldId kept with replaced_by cleared to NULL via ON DELETE SET NULL
                assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM refresh_tokens WHERE id = ?", Integer.class, oldTargetId));
                assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM refresh_tokens WHERE id = ?", Integer.class, newerPointingToOldId));
                assertNull(jdbc.queryForObject("SELECT replaced_by FROM refresh_tokens WHERE id = ?", UUID.class, newerPointingToOldId));
                assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM refresh_tokens WHERE id = ?", Integer.class, recentExpiredId));
                assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM refresh_tokens WHERE id = ?", Integer.class, activeId));

                assertEquals(1, jdbc.queryForObject(
                        "SELECT COUNT(*) FROM audit_logs WHERE action = 'DELETE' AND entity_type = 'refresh_tokens'",
                        Integer.class));
                String details = jdbc.queryForObject(
                        "SELECT details::text FROM audit_logs WHERE action = 'DELETE' AND entity_type = 'refresh_tokens'",
                        String.class);
                assertTrue(details.contains("\"deletedCount\":1") || details.contains("\"deletedCount\": 1"));
                assertFalse(details.contains("h1"));

                // ShedLock prevents double execution with lock name refreshTokenCleanup
                LockProvider provider = new JdbcTemplateLockProvider(
                        JdbcTemplateLockProvider.Configuration.builder()
                                .withJdbcTemplate(jdbc)
                                .withTableName("shedlock")
                                .usingDbTime()
                                .build());
                LockConfiguration lockCfg = new LockConfiguration(
                        Instant.now(), "refreshTokenCleanup", Duration.ofMinutes(5), Duration.ofMinutes(1));
                AtomicInteger runs = new AtomicInteger(0);
                provider.lock(lockCfg).ifPresent(lock -> {
                    try {
                        runs.incrementAndGet();
                        assertFalse(provider.lock(lockCfg).isPresent());
                    } finally {
                        lock.unlock();
                    }
                });
                assertEquals(1, runs.get());
            }
        });
    }

    private static void insertToken(
            JdbcTemplate jdbc,
            UUID id,
            UUID userId,
            String hashPrefix,
            UUID familyId,
            Instant issuedAt,
            Instant expiresAt,
            UUID replacedBy) {
        String hash = String.format("%-64s", hashPrefix).replace(' ', '0');
        jdbc.update("""
                INSERT INTO refresh_tokens (id, user_id, token_hash, family_id, issued_at, expires_at, replaced_by)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """, id, userId, hash, familyId, Timestamp.from(issuedAt), Timestamp.from(expiresAt), replacedBy);
    }

    @EnableTransactionManagement
    static class TxConfig {
    }
}
