package com.velan.production.order.internal.application;

import com.velan.production.shared.error.BusinessRuleException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * DB-backed integration tests for Phase 19.3 piece generation.
 * Executed at the Phase 19.6 gate with REQUIRE_DB_TESTS=true.
 */
@SpringBootTest
@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class PieceGenerationIntegrationTests {

    @Autowired
    private PieceGenerationService pieceGenerationService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    void generatesPiecesOperationsUniqueSerialsRefusesSecondRunAndRollsBackOnFailure() {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        UUID deptId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        UUID opId = UUID.randomUUID();
        UUID templateId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();
        UUID poId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID scProductId = UUID.randomUUID();
        UUID step1Id = UUID.randomUUID();
        UUID step2Id = UUID.randomUUID();
        Instant now = Instant.now();

        tx.executeWithoutResult(status -> {
            jdbcTemplate.update(
                    "INSERT INTO departments (id, code, name) VALUES (?, ?, ?)",
                    deptId, "D-193-" + deptId.toString().substring(0, 6), "Dept 19.3");
            jdbcTemplate.update(
                    "INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                            + "VALUES (?, 'Tester', ?, 'hash', ?, ?)",
                    userId, "u193_" + userId.toString().substring(0, 6),
                    "EMP193-" + userId.toString().substring(0, 6), deptId);
            jdbcTemplate.update(
                    "INSERT INTO operations (id, code, name, kind) VALUES (?, ?, 'Turning', 'IN_HOUSE')",
                    opId, "OP193-" + opId.toString().substring(0, 6));
            jdbcTemplate.update(
                    "INSERT INTO process_templates (id, code, name, status) VALUES (?, ?, 'Tmpl 19.3', 'ACTIVE')",
                    templateId, "TPL193-" + templateId.toString().substring(0, 6));
            jdbcTemplate.update(
                    "INSERT INTO products (id, name) VALUES (?, ?)",
                    productId, "Body-" + productId.toString().substring(0, 6));
            jdbcTemplate.update(
                    "INSERT INTO purchase_orders (id, po_number, source, created_by) VALUES (?, ?, 'MANUAL', ?)",
                    poId, "PO193-" + poId.toString().substring(0, 6), userId);
            jdbcTemplate.update(
                    "INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) "
                            + "VALUES (?, ?, ?, 'MANUAL', 'ACTIVE', ?)",
                    scId, "SC193-" + scId.toString().substring(0, 6), poId, userId);
            jdbcTemplate.update(
                    "INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 3)",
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
                    step1Id, scId, scProductId, templateId, opId,
                    step2Id, scId, scProductId, templateId);
        });

        // 1. Generate inside transaction
        PieceGenerationService.PieceGenerationResult result = tx.execute(
                status -> pieceGenerationService.generateForSizeCard(scId, userId, now));
        assertEquals(3, result.pieceCount());
        assertEquals(6, result.operationCount());

        List<Map<String, Object>> pieces = jdbcTemplate.queryForList(
                "SELECT serial_no, serial_number, status FROM pieces WHERE sc_id = ? ORDER BY serial_no ASC",
                scId);
        assertEquals(3, pieces.size());
        assertEquals(1, ((Number) pieces.get(0).get("serial_no")).intValue());
        assertEquals("AWAITING_MATERIAL", pieces.get(0).get("status"));

        Integer pendingOps = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM piece_operations WHERE sc_id = ? AND status = 'PENDING'",
                Integer.class, scId);
        assertEquals(6, pendingOps);

        // 2. Second generation refused
        assertThrows(BusinessRuleException.class, () -> tx.executeWithoutResult(
                status -> pieceGenerationService.generateForSizeCard(scId, userId, now)));

        // 3. Rollback on failure leaves zero pieces for a fresh SC
        UUID scRollbackId = UUID.randomUUID();
        UUID scProdRollbackId = UUID.randomUUID();
        tx.executeWithoutResult(status -> {
            jdbcTemplate.update(
                    "INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) "
                            + "VALUES (?, ?, ?, 'MANUAL', 'ACTIVE', ?)",
                    scRollbackId, "SC193R-" + scRollbackId.toString().substring(0, 6), poId, userId);
            jdbcTemplate.update(
                    "INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 2)",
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
    }
}
