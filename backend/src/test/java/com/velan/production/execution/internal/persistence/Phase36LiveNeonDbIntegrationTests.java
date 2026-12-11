package com.velan.production.execution.internal.persistence;

import com.velan.production.execution.internal.application.DeliveryService;
import com.velan.production.execution.internal.application.DeliveryService.DeliveryItemSpec;
import com.velan.production.execution.internal.application.DispatchService;
import com.velan.production.execution.internal.application.DispatchService.DispatchItemSpec;
import com.velan.production.execution.internal.application.PackingService;
import com.velan.production.execution.internal.application.PackingService.PackingItemSpec;
import com.velan.production.execution.internal.application.PieceCompletionEvaluator;
import com.velan.production.execution.internal.application.ProductSetCompletionService;
import com.velan.production.execution.internal.application.ProductSetCompletionService.ComponentSpec;
import com.velan.production.execution.internal.application.ScCompletionService;
import com.velan.production.quality.internal.application.FinalQcService;
import com.velan.production.quality.internal.persistence.JdbcFinalQcRepository;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Phase36LiveNeonDbIntegrationTests {

    private static JdbcTemplate jdbcTemplate;
    private static TransactionTemplate txTemplate;

    @BeforeAll
    static void initDataSource() {
        String url = System.getProperty("velan.live.db.url");
        String user = System.getProperty("velan.live.db.user");
        String password = System.getProperty("velan.live.db.password");
        Assumptions.assumeTrue(url != null && !url.isBlank(), "Live Neon DB URL not provided; skipping.");

        var ds = new DriverManagerDataSource(url, user, password);
        jdbcTemplate = new JdbcTemplate(ds);
        txTemplate = new TransactionTemplate(new DataSourceTransactionManager(ds));
    }

    @Test
    void verifiesFlywayHistoryV041ThroughV047OnDev() {
        List<String> versions = jdbcTemplate.queryForList(
                """
                SELECT version
                FROM flyway_schema_history
                WHERE success = TRUE
                  AND version IN ('041', '042', '043', '044', '045', '046', '047')
                ORDER BY version
                """,
                String.class
        );
        assertEquals(List.of("041", "042", "043", "044", "045", "046", "047"), versions);
    }

    @Test
    void executesFullPhase36LifecycleAgainstLiveDevAndRollsBackCleanly() {
        txTemplate.executeWithoutResult(status -> {
            status.setRollbackOnly();

            UUID deptId = UUID.randomUUID();
            UUID userId = UUID.randomUUID();
            UUID scId = UUID.randomUUID();
            UUID productId = UUID.randomUUID();
            UUID scProductId = UUID.randomUUID();
            UUID piece1 = UUID.randomUUID();
            UUID piece2 = UUID.randomUUID();

            jdbcTemplate.update(
                    "INSERT INTO departments (id, code, name) VALUES (?, ?, 'P36 Test Dept')",
                    deptId, "P36D-" + deptId.toString().substring(0, 8));
            jdbcTemplate.update(
                    "INSERT INTO users (id, name, login, password_hash, employee_id, department_id) VALUES (?, 'P36 Test User', ?, 'hash', ?, ?)",
                    userId, "p36" + userId.toString().substring(0, 8).toLowerCase(), "EMP-" + userId.toString().substring(0, 8), deptId);
            jdbcTemplate.update(
                    "INSERT INTO sc_headers (id, sc_number, source, status, created_by) VALUES (?, ?, 'MANUAL', 'ACTIVE', ?)",
                    scId, "SC-P36-" + scId.toString().substring(0, 8), userId);
            jdbcTemplate.update(
                    "INSERT INTO products (id, name, active) VALUES (?, ?, TRUE)",
                    productId, "P36-PROD-" + productId.toString().substring(0, 8));
            jdbcTemplate.update(
                    "INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 2)",
                    scProductId, scId, productId);

            int seq = 1;
            for (UUID pId : List.of(piece1, piece2)) {
                jdbcTemplate.update(
                        "INSERT INTO pieces (id, sc_id, sc_product_id, serial_number, serial_no, status) VALUES (?, ?, ?, ?, ?, 'IN_PRODUCTION')",
                        pId, scId, scProductId, "SN-" + pId.toString().substring(0, 8), seq++);
            }

            // 1. Piece completion (no ops -> NO_REQUIRED_OPERATIONS)
            var pieceEvaluator = new PieceCompletionEvaluator(new JdbcPieceCompletionRepository(jdbcTemplate));
            assertEquals("NO_REQUIRED_OPERATIONS", pieceEvaluator.evaluateAndComplete(piece1, userId).name());

            // Mark pieces COMPLETED directly to test Set -> SC -> FinalQC -> Packing -> Dispatch -> Delivery
            jdbcTemplate.update("UPDATE pieces SET status = 'COMPLETED' WHERE sc_id = ?", scId);

            // 2. Product/Set completion
            var setService = new ProductSetCompletionService(new JdbcProductSetCompletionRepository(jdbcTemplate));
            UUID setId = setService.defineSet(scId, "SET-1", "Test Set", 2, true, List.of(new ComponentSpec(scProductId, 1)));
            var setSummaries = setService.recalculateForSc(scId);
            assertEquals(2, setSummaries.get(0).completedSetQty());

            // 3. SC completion
            var scService = new ScCompletionService(new JdbcScCompletionRepository(jdbcTemplate), setService, null);
            var scResult = scService.recalculateForSc(scId, userId);
            assertEquals(ScCompletionService.STAGE_PRODUCTION_COMPLETE, scResult.lifecycleStage());

            // 4. Final QC
            var finalQcService = new FinalQcService(new JdbcFinalQcRepository(jdbcTemplate), scService, null);
            var qcResult = finalQcService.submitFinalQc(scId, userId, "PASSED", "Live dev gate OK");
            assertEquals("FINAL_QC_PASSED", qcResult.lifecycleStage());
            assertThrows(IllegalStateException.class, () -> finalQcService.submitFinalQc(scId, userId, "PASSED", "Dup"));

            // 5. Partial + Full Packing
            var packingRepo = new JdbcPackingRepository(jdbcTemplate);
            var packingService = new PackingService(packingRepo, scService, null);
            UUID pk1 = packingService.createPacking(scId, "PK-1", List.of(new PackingItemSpec(setId, 1)), userId);
            packingService.confirmPacking(pk1, userId);
            assertEquals("FINAL_QC_PASSED", scService.findLifecycleStage(scId).orElseThrow());

            assertThrows(IllegalStateException.class, () ->
                    packingService.createPacking(scId, "PK-OVER", List.of(new PackingItemSpec(setId, 2)), userId));

            UUID pk2 = packingService.createPacking(scId, "PK-2", List.of(new PackingItemSpec(setId, 1)), userId);
            packingService.confirmPacking(pk2, userId);
            assertEquals("PACKING_CONFIRMED", scService.findLifecycleStage(scId).orElseThrow());

            // 6. Partial + Full Dispatch
            var dispatchRepo = new JdbcDispatchRepository(jdbcTemplate);
            var dispatchService = new DispatchService(dispatchRepo, scService, null);
            UUID pk1ItemId = packingRepo.findItemsByPackingId(pk1).get(0).id();
            UUID pk2ItemId = packingRepo.findItemsByPackingId(pk2).get(0).id();

            UUID dc1 = dispatchService.createDispatch(scId, "DC-1", "Trans", "TN-1", "Addr", Instant.now(), "LR-1",
                    List.of(new DispatchItemSpec(pk1ItemId, 1)), userId);
            dispatchService.confirmDispatch(dc1, userId);
            assertEquals("DISPATCH_PENDING", scService.findLifecycleStage(scId).orElseThrow());

            UUID dc2 = dispatchService.createDispatch(scId, "DC-2", "Trans", "TN-1", "Addr", Instant.now(), "LR-2",
                    List.of(new DispatchItemSpec(pk2ItemId, 1)), userId);
            dispatchService.confirmDispatch(dc2, userId);
            assertEquals("DISPATCH_CONFIRMED", scService.findLifecycleStage(scId).orElseThrow());

            // 7. Partial + Full Delivery
            var deliveryRepo = new JdbcDeliveryRepository(jdbcTemplate);
            var deliveryService = new DeliveryService(deliveryRepo, scService, null);
            UUID dc1ItemId = dispatchRepo.findItemsByDispatchId(dc1).get(0).id();
            UUID dc2ItemId = dispatchRepo.findItemsByDispatchId(dc2).get(0).id();

            UUID dl1 = deliveryService.createDelivery(scId, "POD-1", "Receiver", Instant.now(), "REF-1", "OK",
                    List.of(new DeliveryItemSpec(dc1ItemId, 1)), userId);
            deliveryService.confirmDelivery(dl1, userId);
            assertEquals("DISPATCH_CONFIRMED", scService.findLifecycleStage(scId).orElseThrow());

            UUID dl2 = deliveryService.createDelivery(scId, "POD-2", "Receiver", Instant.now(), "REF-2", "OK",
                    List.of(new DeliveryItemSpec(dc2ItemId, 1)), userId);
            deliveryService.confirmDelivery(dl2, userId);
            assertEquals("DELIVERED", scService.findLifecycleStage(scId).orElseThrow());
            assertTrue(deliveryRepo.areAllScSetsConfirmedDelivered(scId));
        });
    }
}
