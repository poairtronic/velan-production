package com.velan.production.integration.internal.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.velan.production.integration.internal.domain.OutboxEvent;
import com.velan.production.integration.internal.domain.OutboxEventStatus;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import java.time.Instant;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;

@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class EcrOutboxMirrorDbTests {

    private static final UUID DEPT_ID = UUID.fromString("11111111-1111-4111-8111-111111111001");

    @SuppressWarnings("unchecked")
    private static ObjectProvider<JdbcTemplate> providerOf(JdbcTemplate jdbc) {
        ObjectProvider<JdbcTemplate> p = org.mockito.Mockito.mock(ObjectProvider.class);
        org.mockito.Mockito.when(p.getIfAvailable()).thenReturn(jdbc);
        return p;
    }

    @Test
    void outboxTransitionsMirrorToQcExceptionsEcrStatus() throws Exception {
        withMirrorFixture((jdbc, store, scId, excId, outboxId, now) -> {
            OutboxEvent ev = store.findById(outboxId).orElseThrow();
            ev = ev.claim(now).scheduleRetry(now.plusSeconds(10), 503, "503");
            store.update(ev);
            assertEquals("PENDING", jdbc.queryForObject("SELECT ecr_status FROM qc_exceptions WHERE id = ?", String.class, excId));

            ev = ev.claim(now).markDeadLetter(400, "400");
            store.update(ev);
            assertEquals("DEAD_LETTER", jdbc.queryForObject("SELECT ecr_status FROM qc_exceptions WHERE id = ?", String.class, excId));

            ev = ev.redrive(now);
            store.update(ev);
            assertEquals("PENDING", jdbc.queryForObject("SELECT ecr_status FROM qc_exceptions WHERE id = ?", String.class, excId));

            ev = ev.claim(now).markAmbiguousTimeout(null, "timeout");
            store.update(ev);
            assertEquals("AMBIGUOUS_TIMEOUT", jdbc.queryForObject("SELECT ecr_status FROM qc_exceptions WHERE id = ?", String.class, excId));

            ev = ev.redrive(now).claim(now.minusSeconds(300));
            store.update(ev);
            assertEquals(1, store.recoverStaleInFlight(now.minusSeconds(60), "stale"));
            assertEquals("AMBIGUOUS_TIMEOUT", jdbc.queryForObject("SELECT ecr_status FROM qc_exceptions WHERE id = ?", String.class, excId));
        });
    }

    @Test
    void manualResolveSetsResolvedManuallyReportNumberAndSentAt() throws Exception {
        withMirrorFixture((jdbc, store, scId, excId, outboxId, now) -> {
            OutboxEvent ev = store.findById(outboxId).orElseThrow()
                    .claim(now).markDeadLetter(400, "400");
            store.update(ev);
            ev = ev.manualResolve(now, "AGIPL-2026-ERR-00555", "rep-555");
            store.updateManualResolve(ev);
            assertEquals("RESOLVED_MANUALLY", jdbc.queryForObject("SELECT ecr_status FROM qc_exceptions WHERE id = ?", String.class, excId));
            assertEquals("AGIPL-2026-ERR-00555", jdbc.queryForObject("SELECT ecr_report_number FROM qc_exceptions WHERE id = ?", String.class, excId));
            assertNotNull(jdbc.queryForObject("SELECT ecr_sent_at FROM qc_exceptions WHERE id = ?", java.sql.Timestamp.class, excId));
        });
    }

    @Test
    void nonEcrOutboxEventLeavesQcExceptionsUntouched() throws Exception {
        withMirrorFixture((jdbc, store, scId, excId, outboxId, now) -> {
            UUID storageOutboxId = UUID.randomUUID();
            store.insert(storageOutboxId, "FILE", UUID.randomUUID().toString(), "STORAGE_DELETE",
                    "{\"file_id\":\"1\"}", OutboxEventStatus.PENDING, now, scId);
            store.update(OutboxEvent.createPending(storageOutboxId, "FILE", "1", "STORAGE_DELETE", "{\"file_id\":\"1\"}", now, scId)
                    .claim(now).publish(now, "IGNORED", "IGNORED"));
            assertEquals("PENDING", jdbc.queryForObject("SELECT ecr_status FROM qc_exceptions WHERE id = ?", String.class, excId));
        });
    }

    @Test
    void purgeScDeletesScWithLinkedExceptionsAndOutboxRows() throws Exception {
        withMirrorFixture((jdbc, store, scId, excId, outboxId, now) -> {
            UUID userId = jdbc.queryForObject("SELECT created_by FROM sc_headers WHERE id = ?", UUID.class, scId);
            UUID excelFileId = UUID.randomUUID();
            UUID pdfFileId = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO files (id, sc_id, storage_key, file_name, content_type, size_bytes, checksum_sha256, uploaded_by)
                    VALUES (?, NULL, ?, 'purge-excel.xlsx', 'application/octet-stream', 10, ?, ?)
                    """, excelFileId, "test/" + excelFileId + "/purge-excel.xlsx", "0".repeat(64), userId);
            jdbc.update("""
                    INSERT INTO files (id, sc_id, storage_key, file_name, content_type, size_bytes, checksum_sha256, uploaded_by)
                    VALUES (?, NULL, ?, 'purge-pdf.pdf', 'application/octet-stream', 10, ?, ?)
                    """, pdfFileId, "test/" + pdfFileId + "/purge-pdf.pdf", "0".repeat(64), userId);
            jdbc.update("UPDATE sc_headers SET status = 'ARCHIVED' WHERE id = ?", scId);
            jdbc.update("""
                    INSERT INTO sc_archive_summary
                      (id, sc_id, sc_number, status, excel_file_id, pdf_file_id, piece_count, operation_count, value_count, approved_by, approved_at)
                    VALUES (?, ?, 'SC-MIR', 'PURGE_APPROVED', ?, ?, 1, 1, 0, ?, NOW())
                    """, UUID.randomUUID(), scId, excelFileId, pdfFileId, userId);
            jdbc.execute("SELECT * FROM purge_sc('" + scId + "'::uuid)");
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM qc_exceptions WHERE sc_id = ?", Integer.class, scId));
        });
    }

    @FunctionalInterface
    private interface MirrorAction {
        void run(JdbcTemplate jdbc, JdbcOutboxEventStore store, UUID scId, UUID excId, UUID outboxId, Instant now);
    }

    private void withMirrorFixture(MirrorAction action) throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "p31_mir", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            JdbcOutboxEventStore store = new JdbcOutboxEventStore(providerOf(jdbc));

            UUID sectionId = UUID.randomUUID();
            jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, 'S-M', 'Sec')", sectionId);
            UUID userId = UUID.randomUUID();
            jdbc.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) VALUES (?, 'U1', 'u.mir', 'h', 'E-M1', ?)",
                    userId, DEPT_ID);
            UUID opId = UUID.randomUUID();
            jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, 'OP-M', 'Op', ?, 'IN_HOUSE')",
                    opId, sectionId);
            UUID prodId = UUID.randomUUID();
            jdbc.update("INSERT INTO products (id, name) VALUES (?, 'Prod')", prodId);
            UUID scId = UUID.randomUUID();
            jdbc.update("INSERT INTO sc_headers (id, sc_number, source, status, created_by) VALUES (?, 'SC-MIR', 'MANUAL', 'ACTIVE', ?)",
                    scId, userId);
            UUID scProdId = UUID.randomUUID();
            jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 1)", scProdId, scId, prodId);
            UUID stepId = UUID.randomUUID();
            jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id, is_extra_process, scoped_piece_id) VALUES (?, ?, ?, 1, 'OPERATION', ?, FALSE, NULL)",
                    stepId, scId, scProdId, opId);
            UUID pieceId = UUID.randomUUID();
            jdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status, is_replacement) VALUES (?, ?, ?, 1, 'SN-M1', 'ON_HOLD_QC_FAILED', FALSE)",
                    pieceId, scId, scProdId);
            UUID poId = UUID.randomUUID();
            jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status, version) VALUES (?, ?, ?, ?, 1, 'FAILED', 0)",
                    poId, scId, pieceId, stepId);

            UUID excId = UUID.randomUUID();
            UUID outboxId = UUID.randomUUID();
            Instant now = Instant.now();

            store.insert(outboxId, "QC_EXCEPTION", excId.toString(), "ECR_EXCEPTION_RAISED",
                    "{\"productionRef\":\"" + excId + "\"}", OutboxEventStatus.PENDING, now, scId);
            jdbc.update("INSERT INTO qc_exceptions (id, sc_id, piece_id, piece_operation_id, attempt_no, exception_type, reason, status, ecr_outbox_event_id, ecr_status, raised_by, executed_at, executed_by, version) VALUES (?, ?, ?, ?, 1, 'QC_FAIL', 'fail', 'EXECUTED', ?, 'PENDING', ?, ?, ?, 1)",
                    excId, scId, pieceId, poId, outboxId, userId, java.sql.Timestamp.from(now), userId);

            action.run(jdbc, store, scId, excId, outboxId, now);
        });
    }
}
