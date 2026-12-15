package com.velan.production.report;

import com.velan.production.report.domain.DailyReportRunStatus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.velan.production.notification.api.EmailOutboxStorePort;
import com.velan.production.notification.internal.infrastructure.JdbcEmailOutboxStore;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

class DailyReportPhase403DbIntegrationTest {

    @Test
    void migrationSeededPolicyUniqueOutboxAndRetentionWorkAgainstPostgres() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withIsolatedSchema(cfg, "velan_report403_it", (conn, schema) -> {
            DatabaseTestSupport.migrateSchema(cfg, schema);
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            NamedParameterJdbcTemplate jdbc = new NamedParameterJdbcTemplate(ds);
            JdbcEmailOutboxStore emailOutboxStore = new JdbcEmailOutboxStore(jdbc);
            JdbcDailyReportRunRepository dailyReportRunRepository = new JdbcDailyReportRunRepository(jdbc);

            List<String> roles = jdbc.queryForList("""
                    SELECT role_code FROM notification_policy_rules
                    WHERE event_type = 'DAILY_REPORT_READY' AND enabled = TRUE
                    ORDER BY role_code
                    """, new MapSqlParameterSource(), String.class);
            assertEquals(List.of("ADMIN", "MANAGEMENT"), roles);

            LocalDate reportDate = LocalDate.of(2026, 12, 14);
            Instant now = Instant.now();
            UUID deptId = UUID.randomUUID();
            UUID userId = UUID.randomUUID();
            jdbc.update("INSERT INTO departments (id, code, name) VALUES (:id, 'RPT', 'Report Dept')",
                    new MapSqlParameterSource("id", deptId));
            jdbc.update("""
                    INSERT INTO users (id, name, login, password_hash, employee_id, department_id)
                    VALUES (:id, 'Exec User', 'exec_report_test', 'hash', 'EMP-RPT-1', :deptId)
                    """, new MapSqlParameterSource().addValue("id", userId).addValue("deptId", deptId));
            boolean first = emailOutboxStore.enqueueReportEmail(
                    userId, "exec@velan.test", "Subject", "Body",
                    "reports/daily/2026/12/14/report.xlsx", "velan-daily-report-2026-12-14.xlsx",
                    reportDate, false, now);
            boolean duplicate = emailOutboxStore.enqueueReportEmail(
                    userId, "exec@velan.test", "Subject", "Body",
                    "reports/daily/2026/12/14/report.xlsx", "velan-daily-report-2026-12-14.xlsx",
                    reportDate, false, now);
            boolean forced = emailOutboxStore.enqueueReportEmail(
                    userId, "exec@velan.test", "Subject 2", "Body 2",
                    "reports/daily/2026/12/14/report.xlsx", "velan-daily-report-2026-12-14.xlsx",
                    reportDate, true, now.plusSeconds(10));

            assertTrue(first);
            assertFalse(duplicate);
            assertTrue(forced);

            List<EmailOutboxStorePort.EmailOutboxRow> claimed = emailOutboxStore.claimBatch(10, now.plusSeconds(20));
            assertTrue(claimed.stream().anyMatch(r -> "exec@velan.test".equals(r.toEmail())
                    && "reports/daily/2026/12/14/report.xlsx".equals(r.attachmentStorageKey())
                    && reportDate.equals(r.reportDate())));

            LocalDate oldDate = LocalDate.of(2026, 8, 1);
            Instant oldGeneratedAt = Instant.now().minus(95, ChronoUnit.DAYS);
            dailyReportRunRepository.createOrResetForRetry(oldDate);
            dailyReportRunRepository.markGenerated(oldDate, "reports/daily/2026/08/01/report.xlsx", oldGeneratedAt);

            List<DailyReportRun> expired = dailyReportRunRepository.findExpiredFiles(Instant.now().minus(90, ChronoUnit.DAYS));
            assertTrue(expired.stream().anyMatch(r -> oldDate.equals(r.reportDate())));

            Instant deletedAt = Instant.now();
            dailyReportRunRepository.markFileDeleted(oldDate, deletedAt);

            DailyReportRun after = dailyReportRunRepository.findByReportDate(oldDate).orElseThrow();
            assertNotNull(after.fileDeletedAt());
            assertEquals(DailyReportRunStatus.GENERATED, after.status());
        });
    }
}
