package com.velan.production.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.velan.production.integration.api.EcrAttentionQueryPort.AttentionReason;
import com.velan.production.integration.api.EcrAttentionQueryPort.EcrAttentionItem;
import com.velan.production.integration.internal.infrastructure.JdbcEcrAttentionQueryRepository;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.persistence.PageQuery;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;

@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class EcrAttentionDbTests {

    private static final UUID DEPT_ID = UUID.fromString("11111111-1111-4111-8111-111111111001");

    @SuppressWarnings("unchecked")
    private static ObjectProvider<JdbcTemplate> providerOf(JdbcTemplate jdbc) {
        ObjectProvider<JdbcTemplate> p = org.mockito.Mockito.mock(ObjectProvider.class);
        org.mockito.Mockito.when(p.getIfAvailable()).thenReturn(jdbc);
        return p;
    }

    @Test
    void findAttentionItemsReturnsThreeReasonsAndExcludesSentAndCancelledSc() throws Exception {
        withAttentionFixture(repo -> {
            PageQuery.PageResult<EcrAttentionItem> all = repo.findAttentionItems(0, 10);
            assertEquals(3L, all.totalElements());
            assertEquals(3, all.items().size());
            assertEquals(AttentionReason.MISSING_PO, all.items().get(0).reason());
            assertEquals(AttentionReason.DEAD_LETTER, all.items().get(1).reason());
            assertEquals("HTTP 400", all.items().get(1).lastError());
            assertEquals(AttentionReason.AMBIGUOUS_TIMEOUT, all.items().get(2).reason());
            assertEquals("Read timed out", all.items().get(2).lastError());
        });
    }

    @Test
    void findAttentionItemsPaginatesResults() throws Exception {
        withAttentionFixture(repo -> {
            PageQuery.PageResult<EcrAttentionItem> page0 = repo.findAttentionItems(0, 2);
            assertEquals(3L, page0.totalElements());
            assertEquals(2, page0.totalPages());
            assertEquals(2, page0.items().size());

            PageQuery.PageResult<EcrAttentionItem> page1 = repo.findAttentionItems(1, 2);
            assertEquals(1, page1.items().size());
            assertEquals(AttentionReason.AMBIGUOUS_TIMEOUT, page1.items().get(0).reason());
        });
    }

    @FunctionalInterface
    private interface AttentionAction {
        void run(JdbcEcrAttentionQueryRepository repo);
    }

    private void withAttentionFixture(AttentionAction action) throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "p31_att", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            JdbcEcrAttentionQueryRepository repo = new JdbcEcrAttentionQueryRepository(providerOf(jdbc));

            UUID sectionId = UUID.randomUUID();
            jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, 'S-AT', 'Sec')", sectionId);
            UUID userId = UUID.randomUUID();
            jdbc.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) VALUES (?, 'U1', 'u.att', 'h', 'E-AT', ?)",
                    userId, DEPT_ID);
            UUID opId = UUID.randomUUID();
            jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, 'OP-AT', 'Op', ?, 'IN_HOUSE')",
                    opId, sectionId);
            UUID prodId = UUID.randomUUID();
            jdbc.update("INSERT INTO products (id, name) VALUES (?, 'ProdAtt')", prodId);

            UUID activeSc = insertSc(jdbc, userId, "SC-ATT-ACT", "PO-1", "ACTIVE");
            UUID noPoSc = insertSc(jdbc, userId, "SC-ATT-NOPO", null, "ACTIVE");
            UUID cancelledSc = insertSc(jdbc, userId, "SC-ATT-CAN", null, "CANCELLED");

            Instant t1 = Instant.parse("2026-12-10T01:00:00Z");
            Instant t2 = Instant.parse("2026-12-10T02:00:00Z");
            Instant t3 = Instant.parse("2026-12-10T03:00:00Z");
            Instant t4 = Instant.parse("2026-12-10T04:00:00Z");

            seedException(jdbc, userId, opId, prodId, noPoSc, 1, null, null, null, t1);
            seedException(jdbc, userId, opId, prodId, activeSc, 2, "DEAD_LETTER", "HTTP 400", "DEAD_LETTER", t2);
            seedException(jdbc, userId, opId, prodId, activeSc, 3, "AMBIGUOUS_TIMEOUT", "Read timed out", "AMBIGUOUS_TIMEOUT", t3);
            seedException(jdbc, userId, opId, prodId, activeSc, 4, "PUBLISHED", null, "SENT", t4);
            seedException(jdbc, userId, opId, prodId, cancelledSc, 1, null, null, null, t4);

            action.run(repo);
        });
    }

    private static UUID insertSc(JdbcTemplate jdbc, UUID userId, String scNumber, String poNumber, String status) {
        UUID poId = null;
        if (poNumber != null) {
            poId = UUID.randomUUID();
            jdbc.update("INSERT INTO purchase_orders (id, po_number, source, created_by) VALUES (?, ?, 'MANUAL', ?)",
                    poId, poNumber, userId);
        }
        UUID id = UUID.randomUUID();
        if ("CANCELLED".equals(status)) {
            jdbc.update("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by, cancelled_at, cancelled_by, cancel_reason) VALUES (?, ?, ?, 'MANUAL', ?, ?, NOW(), ?, 'test cancel')",
                    id, scNumber, poId, status, userId, userId);
        } else {
            jdbc.update("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) VALUES (?, ?, ?, 'MANUAL', ?, ?)",
                    id, scNumber, poId, status, userId);
        }
        return id;
    }

    private static void seedException(
            JdbcTemplate jdbc, UUID userId, UUID opId, UUID prodId, UUID scId,
            int serialNo, String outboxStatus, String lastError, String ecrStatus, Instant executedAt) {
        UUID scProdId = jdbc.query(
                "SELECT id FROM sc_products WHERE sc_id = ? AND product_id = ?",
                rs -> rs.next() ? rs.getObject(1, UUID.class) : null, scId, prodId);
        if (scProdId == null) {
            scProdId = UUID.randomUUID();
            jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 10)", scProdId, scId, prodId);
        }
        UUID stepId = jdbc.query(
                "SELECT id FROM sc_product_template_steps WHERE sc_id = ? AND sc_product_id = ? AND step_order = 1 AND is_extra_process = FALSE",
                rs -> rs.next() ? rs.getObject(1, UUID.class) : null, scId, scProdId);
        if (stepId == null) {
            stepId = UUID.randomUUID();
            jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id, is_extra_process, scoped_piece_id) VALUES (?, ?, ?, 1, 'OPERATION', ?, FALSE, NULL)",
                    stepId, scId, scProdId, opId);
        }
        UUID pieceId = UUID.randomUUID();
        jdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status, is_replacement) VALUES (?, ?, ?, ?, ?, 'ON_HOLD_QC_FAILED', FALSE)",
                pieceId, scId, scProdId, serialNo, "SN-" + scId.toString().substring(0, 4) + "-" + serialNo);
        UUID poId = UUID.randomUUID();
        jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status, version) VALUES (?, ?, ?, ?, 1, 'FAILED', 0)",
                poId, scId, pieceId, stepId);

        UUID excId = UUID.randomUUID();
        UUID outboxId = null;
        if (outboxStatus != null) {
            outboxId = UUID.randomUUID();
            jdbc.update("INSERT INTO outbox_events (id, aggregate_type, aggregate_id, event_type, payload, status, last_error, sc_id) VALUES (?, 'QC_EXCEPTION', ?, 'ECR_EXCEPTION_RAISED', '{}'::jsonb, ?, ?, ?)",
                    outboxId, excId.toString(), outboxStatus, lastError, scId);
        }
        jdbc.update("INSERT INTO qc_exceptions (id, sc_id, piece_id, piece_operation_id, attempt_no, exception_type, reason, status, ecr_outbox_event_id, ecr_status, raised_by, executed_at, executed_by, version) VALUES (?, ?, ?, ?, 1, 'QC_FAIL', 'fail', 'EXECUTED', ?, ?, ?, ?, ?, 1)",
                excId, scId, pieceId, poId, outboxId, ecrStatus, userId, Timestamp.from(executedAt), userId);
        jdbc.update("INSERT INTO pm_dispositions (id, sc_id, qc_exception_id, piece_id, piece_operation_id, disposition, reason, decided_by) VALUES (?, ?, ?, ?, ?, 'REJECT_AND_RESTART', 'pm reason', ?)",
                UUID.randomUUID(), scId, excId, pieceId, poId, userId);
    }
}
