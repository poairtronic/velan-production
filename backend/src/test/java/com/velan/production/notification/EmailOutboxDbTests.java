package com.velan.production.notification;

import com.velan.production.notification.api.domain.EmailMode;
import com.velan.production.notification.api.EmailOutboxStorePort;
import com.velan.production.notification.api.EmailProperties;
import com.velan.production.notification.api.MailGatewayPort;
import com.velan.production.notification.api.domain.NotificationEventType;
import com.velan.production.notification.api.domain.NotificationPriority;
import com.velan.production.notification.api.NotificationRepositoryPort;
import com.velan.production.notification.internal.application.EmailNotificationAdminService;
import com.velan.production.notification.internal.infrastructure.JdbcEmailOutboxEnqueueAdapter;
import com.velan.production.notification.internal.infrastructure.JdbcEmailOutboxStore;
import com.velan.production.notification.internal.infrastructure.JdbcNotificationRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class EmailOutboxDbTests {

    @Test
    void enqueueClaimMarkSentRetryAndListWithAndWithoutStatus() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withIsolatedSchema(cfg, "velan_email_db_test", (conn, schema) -> {
            Flyway.configure()
                    .dataSource(cfg.jdbcUrl(), cfg.username(), cfg.password())
                    .schemas(schema)
                    .locations("classpath:db/migration")
                    .validateOnMigrate(true)
                    .cleanDisabled(true)
                    .baselineOnMigrate(false)
                    .load()
                    .migrate();

            try (var st = conn.createStatement()) {
                st.execute("SET search_path TO " + schema);
            }
            NamedParameterJdbcTemplate jdbc = new NamedParameterJdbcTemplate(new SingleConnectionDataSource(conn, true));
            UUID deptId = UUID.randomUUID();
            UUID userId = UUID.randomUUID();
            jdbc.update("INSERT INTO departments (id, code, name) VALUES (:id, 'D1', 'Dept 1')",
                    new MapSqlParameterSource("id", deptId));
            jdbc.update("""
                    INSERT INTO users (id, name, login, password_hash, employee_id, department_id, email)
                    VALUES (:id, 'Test User', 'testuser', 'hash', 'EMP-1', :deptId, 'test@velan.test')
                    """, new MapSqlParameterSource().addValue("id", userId).addValue("deptId", deptId));

            jdbc.update("UPDATE email_event_settings SET enabled = TRUE WHERE event_type = 'QC_PENDING_DISPOSITION'",
                    new MapSqlParameterSource());

            JdbcNotificationRepository notifRepo = new JdbcNotificationRepository(jdbc);
            Instant now = Instant.now();
            NotificationRepositoryPort.NotificationRecord rec = new NotificationRepositoryPort.NotificationRecord(
                    UUID.randomUUID(), NotificationEventType.QC_PENDING_DISPOSITION, NotificationPriority.HIGH,
                    "QC Needed", "Body", null, null, null, null, now, now.plus(Duration.ofDays(30)));
            notifRepo.insertNotification(rec, List.of(userId));

            JdbcEmailOutboxEnqueueAdapter enqueue = new JdbcEmailOutboxEnqueueAdapter(
                    jdbc, new EmailProperties(EmailMode.LIVE, "noreply@velan.test", 10, Duration.ofSeconds(10), Duration.ofMinutes(5), 30));
            enqueue.enqueueForNotification(rec, List.of(userId));

            JdbcEmailOutboxStore store = new JdbcEmailOutboxStore(jdbc);
            List<EmailOutboxStorePort.EmailOutboxRow> claimed = store.claimBatch(10, Instant.now());
            assertThat(claimed).hasSize(1);

            UUID outboxId = claimed.getFirst().id();
            store.markDeadLetter(outboxId, 5, "perm", Instant.now());

            EmailNotificationAdminService adminService = new EmailNotificationAdminService(
                    jdbc, mock(MailGatewayPort.class), mock(AuditService.class));
            assertThat(adminService.listOutbox(0, 10, null).items()).hasSize(1);
            assertThat(adminService.listOutbox(0, 10, "DEAD_LETTER").items()).hasSize(1);
            assertThat(adminService.listOutbox(0, 10, "SENT").items()).isEmpty();

            adminService.retryOutbox(outboxId, "manual retry", false, userId);
            List<EmailOutboxStorePort.EmailOutboxRow> reclaimed = store.claimBatch(10, Instant.now());
            assertThat(reclaimed).hasSize(1);
            store.markSent(outboxId, Instant.now());
            assertThat(adminService.listOutbox(0, 10, "SENT").items()).hasSize(1);
        });
    }
}
