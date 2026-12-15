package com.velan.production.reconciliation.internal.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.velan.production.integration.api.EcrOutboxReconciliationPort;
import com.velan.production.notification.api.NotificationProducerPort;
import com.velan.production.reconciliation.internal.application.ReconciliationRepository.DashboardCounts;
import com.velan.production.reconciliation.internal.application.ReconciliationRunService;
import com.velan.production.reconciliation.internal.domain.ReconciliationTriggerType;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import tools.jackson.databind.ObjectMapper;

class ReconciliationPhase426DbIntegrationTest {

    @Test
    void endToEndReconciliationQueriesAcknowledgeReopenCleanupAndPermissionsWorkAgainstPostgres() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withIsolatedSchema(cfg, "velan_recon426_it", (conn, schema) -> {
            DatabaseTestSupport.migrateSchema(cfg, schema);
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            NamedParameterJdbcTemplate jdbc = new NamedParameterJdbcTemplate(ds);
            ObjectMapper objectMapper = new ObjectMapper();

            // 1. Permissions: ADMIN and PM only
            List<String> viewRoles = jdbc.queryForList("""
                    SELECT r.name FROM role_permissions rp
                    JOIN roles r ON r.id = rp.role_id
                    WHERE rp.permission = 'RECONCILIATION_VIEW'
                    ORDER BY r.name
                    """, new MapSqlParameterSource(), String.class);
            assertEquals(List.of("ADMIN", "PM"), viewRoles);

            List<String> manageRoles = jdbc.queryForList("""
                    SELECT r.name FROM role_permissions rp
                    JOIN roles r ON r.id = rp.role_id
                    WHERE rp.permission = 'RECONCILIATION_MANAGE'
                    ORDER BY r.name
                    """, new MapSqlParameterSource(), String.class);
            assertEquals(List.of("ADMIN", "PM"), manageRoles);

            // 2. Seed RM registry row missing in Production + DC attention rows (OPEN, DISMISSED, RESOLVED)
            jdbc.update("""
                    INSERT INTO rm_sc_registry (rm_sc_id, sc_number, po_number, rm_status, is_baseline, imported_sc_id, last_payload_hash, first_seen_at, last_seen_at)
                    VALUES ('rm-sc-1', 'SC-426-1', 'PO-426-1', 'STORES_PENDING', FALSE, NULL, :hash, NOW(), NOW())
                    """, new MapSqlParameterSource("hash", "a".repeat(64)));

            jdbc.update("""
                    INSERT INTO rm_intake_attention (id, reason_code, severity, status, fingerprint, summary, detail_json)
                    VALUES
                        (gen_random_uuid(), 'RM_DC_UNMATCHED', 'MEDIUM', 'OPEN', :fp1, 'Open DC', '{"rmDcId":"dc-1","rmDcLineKey":"l-1"}'::jsonb),
                        (gen_random_uuid(), 'RM_DC_UNMATCHED', 'MEDIUM', 'DISMISSED', :fp2, 'Dismissed DC', '{"rmDcId":"dc-2","rmDcLineKey":"l-2"}'::jsonb),
                        (gen_random_uuid(), 'RM_DC_UNMATCHED', 'MEDIUM', 'RESOLVED', :fp3, 'Resolved DC', '{"rmDcId":"dc-3","rmDcLineKey":"l-3"}'::jsonb)
                    """, new MapSqlParameterSource()
                    .addValue("fp1", "1".repeat(64))
                    .addValue("fp2", "2".repeat(64))
                    .addValue("fp3", "3".repeat(64)));

            JdbcReconciliationRepository repo = new JdbcReconciliationRepository(jdbc, objectMapper);
            JdbcScReconciliationQueryPort scPort = new JdbcScReconciliationQueryPort(jdbc, objectMapper);
            EcrOutboxReconciliationPort ecrPort = List::of;
            JdbcVendorDcAndEcrReconciliationQueryPort dcPort = new JdbcVendorDcAndEcrReconciliationQueryPort(jdbc, objectMapper, ecrPort);
            NotificationProducerPort notifPort = mock(NotificationProducerPort.class);

            ReconciliationRunService service = new ReconciliationRunService(repo, scPort, dcPort, notifPort);
            UUID run1 = service.executeRun(ReconciliationTriggerType.MANUAL, null, null);
            verify(notifPort).publish(any());

            DashboardCounts countsBeforeAck = repo.getLastCompletedDashboardCounts();
            assertEquals(1, countsBeforeAck.high());

            // 3. Acknowledge the item -> excluded from dashboard counts
            String fp = jdbc.queryForObject("""
                    SELECT fingerprint FROM reconciliation_items WHERE run_id = :runId LIMIT 1
                    """, new MapSqlParameterSource("runId", run1), String.class);
            String vh = repo.findLatestValueHashForFingerprint(fp).orElseThrow();
            repo.upsertAcknowledgement(fp, vh, "Accepted by PM for test", null, Instant.now());

            DashboardCounts countsAfterAck = repo.getLastCompletedDashboardCounts();
            assertEquals(0, countsAfterAck.high());

            // 4. Value changes (rm_status changes) -> reopens on next run
            jdbc.update("""
                    UPDATE rm_sc_registry SET rm_status = 'SUBMITTED' WHERE rm_sc_id = 'rm-sc-1'
                    """, new MapSqlParameterSource());
            service.executeRun(ReconciliationTriggerType.SCHEDULED, null, null);
            DashboardCounts countsAfterReopen = repo.getLastCompletedDashboardCounts();
            assertEquals(1, countsAfterReopen.high());

            // 5. 30-day cleanup deletes old runs, keeps acknowledgements
            jdbc.update("""
                    UPDATE reconciliation_runs SET started_at = :old WHERE id = :runId
                    """, new MapSqlParameterSource()
                    .addValue("old", Timestamp.from(Instant.now().minus(31, ChronoUnit.DAYS)))
                    .addValue("runId", run1));
            int deleted = repo.deleteRunsOlderThan(Instant.now().minus(30, ChronoUnit.DAYS));
            assertEquals(1, deleted);
            Integer ackCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM reconciliation_acknowledgements WHERE fingerprint = :fp",
                    new MapSqlParameterSource("fp", fp), Integer.class);
            assertTrue(ackCount != null && ackCount == 1);
        });
    }
}
