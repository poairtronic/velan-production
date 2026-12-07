package com.velan.production.order.internal.application;

import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PieceGenerationIntegrationTests {

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> providerOf(T val) {
        ObjectProvider<T> p = mock(ObjectProvider.class);
        when(p.getIfAvailable()).thenReturn(val);
        return p;
    }

    @Test
    void generatesPiecesOperationsUniqueSerialsRefusesSecondRunAndRollsBackOnFailure() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_19_3_it", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbcTemplate = new JdbcTemplate(ds);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));

            var orderRepo = new com.velan.production.order.internal.infrastructure.JdbcOrderRepository(providerOf(jdbcTemplate));
            AuditService auditService = mock(AuditService.class);
            PieceGenerationService pieceGenerationService = new PieceGenerationService(orderRepo, auditService);

            UUID deptId = UUID.randomUUID();
            UUID secId = UUID.randomUUID();
            UUID userId = UUID.randomUUID();
            UUID opId = UUID.randomUUID();
            UUID templateId = UUID.randomUUID();
            UUID productId = UUID.randomUUID();
            UUID poId = UUID.randomUUID();
            UUID scId = UUID.randomUUID();
            UUID scProductId = UUID.randomUUID();
            Instant now = Instant.now();

            tx.executeWithoutResult(status -> {
                jdbcTemplate.update("INSERT INTO departments (id, code, name) VALUES (?, ?, ?)",
                        deptId, "D193", "Dept 19.3");
                jdbcTemplate.update("INSERT INTO sections (id, code, name) VALUES (?, ?, ?)",
                        secId, "S193", "Sec 19.3");
                jdbcTemplate.update(
                        "INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                                + "VALUES (?, 'Tester', 'u193', 'hash', 'EMP193', ?)",
                        userId, deptId);
                jdbcTemplate.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, 'OP193', 'Turning', ?, 'IN_HOUSE')",
                        opId, secId);
                jdbcTemplate.update("INSERT INTO process_templates (id, code, name, status) VALUES (?, 'TPL193', 'Tmpl 19.3', 'ACTIVE')",
                        templateId);
                jdbcTemplate.update("INSERT INTO products (id, name) VALUES (?, 'Body-193')", productId);
                jdbcTemplate.update("INSERT INTO purchase_orders (id, po_number, source, created_by) VALUES (?, 'PO193', 'MANUAL', ?)",
                        poId, userId);
                jdbcTemplate.update("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) "
                                + "VALUES (?, 'SC193', ?, 'MANUAL', 'ACTIVE', ?)",
                        scId, poId, userId);
                jdbcTemplate.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 3)",
                        scProductId, scId, productId);
                jdbcTemplate.update(
                        "INSERT INTO sc_product_template_steps "
                                + "(id, sc_id, sc_product_id, source_template_id, step_order, node_type, operation_id) "
                                + "VALUES (?, ?, ?, ?, 1, 'DESIGN', NULL), "
                                + "       (?, ?, ?, ?, 2, 'RM', NULL), "
                                + "       (?, ?, ?, ?, 3, 'OPERATION', ?), "
                                + "       (?, ?, ?, ?, 4, 'QC', NULL)",
                        UUID.randomUUID(), scId, scProductId, templateId,
                        UUID.randomUUID(), scId, scProductId, templateId,
                        UUID.randomUUID(), scId, scProductId, templateId, opId,
                        UUID.randomUUID(), scId, scProductId, templateId);
            });

            PieceGenerationService.PieceGenerationResult result = tx.execute(
                    status -> pieceGenerationService.generateForSizeCard(scId, userId, now));
            assertEquals(3, result.pieceCount());
            assertEquals(6, result.operationCount());

            List<Map<String, Object>> pieces = jdbcTemplate.queryForList(
                    "SELECT serial_no, serial_number, status FROM pieces WHERE sc_id = ? ORDER BY serial_no ASC",
                    scId);
            assertEquals(3, pieces.size());
            assertEquals(1, ((Number) pieces.get(0).get("serial_no")).intValue());
            assertEquals("SC193/Body-193/001", pieces.get(0).get("serial_number"));
            assertEquals("AWAITING_MATERIAL", pieces.get(0).get("status"));

            Integer pendingOps = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM piece_operations WHERE sc_id = ? AND status = 'PENDING'",
                    Integer.class, scId);
            assertEquals(6, pendingOps);

            // Second generation refused
            assertThrows(BusinessRuleException.class, () -> tx.executeWithoutResult(
                    status -> pieceGenerationService.generateForSizeCard(scId, userId, now)));

            // Rollback on failure leaves zero pieces
            UUID scRollbackId = UUID.randomUUID();
            UUID scProdRollbackId = UUID.randomUUID();
            tx.executeWithoutResult(status -> {
                jdbcTemplate.update("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) "
                                + "VALUES (?, 'SC193R', ?, 'MANUAL', 'ACTIVE', ?)",
                        scRollbackId, poId, userId);
                jdbcTemplate.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 2)",
                        scProdRollbackId, scRollbackId, productId);
                jdbcTemplate.update(
                        "INSERT INTO sc_product_template_steps "
                                + "(id, sc_id, sc_product_id, source_template_id, step_order, node_type, operation_id) "
                                + "VALUES (?, ?, ?, ?, 3, 'OPERATION', ?)",
                        UUID.randomUUID(), scRollbackId, scProdRollbackId, templateId, opId);
            });

            assertThrows(RuntimeException.class, () -> tx.executeWithoutResult(status -> {
                pieceGenerationService.generateForSizeCard(scRollbackId, userId, now);
                throw new IllegalStateException("Simulated failure after generation");
            }));

            Integer rollbackPieces = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM pieces WHERE sc_id = ?",
                    Integer.class, scRollbackId);
            assertEquals(0, rollbackPieces);
        });
    }
}
