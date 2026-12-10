package com.velan.production.quality;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.velan.production.engineering.internal.infrastructure.JdbcProcessTemplateRepository;
import com.velan.production.engineering.internal.infrastructure.JdbcTemplateApplyRepository;
import com.velan.production.execution.api.DailyPriorityEntryCompletionPort;
import com.velan.production.execution.internal.application.DailyPriorityEntryCompletionService;
import com.velan.production.execution.internal.infrastructure.JdbcDailyPriorityRepository;
import com.velan.production.execution.internal.infrastructure.JdbcOperatorExecutionRepository;
import com.velan.production.execution.internal.infrastructure.JdbcWorklistRepository;
import com.velan.production.order.api.SizeCardPiecesSummaryResponse;
import com.velan.production.order.internal.application.OrderRepository;
import com.velan.production.order.internal.application.PieceReadMapper;
import com.velan.production.order.internal.infrastructure.JdbcMaterialGateRepository;
import com.velan.production.order.internal.infrastructure.JdbcOrderRepository;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class ReplacementSafetyDbTests {

    private static final UUID DEPT_ID = UUID.fromString("11111111-1111-4111-8111-111111111001");

    private static <T> ObjectProvider<T> providerOf(T instance) {
        return new ObjectProvider<>() {
            @Override public T getObject() { return instance; }
            @Override public T getObject(Object... args) { return instance; }
            @Override public T getIfAvailable() { return instance; }
            @Override public T getIfUnique() { return instance; }
        };
    }

    @Test
    void materialGateCancelCascadeCompletionTemplatesWorklistsSummaryAndCapacitySafety() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p30_safe", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));

            JdbcMaterialGateRepository matRepo = new JdbcMaterialGateRepository(providerOf(jdbc));
            JdbcOrderRepository orderRepo = new JdbcOrderRepository(providerOf(jdbc));
            JdbcOperatorExecutionRepository opExecRepo = new JdbcOperatorExecutionRepository(providerOf(jdbc));
            DailyPriorityEntryCompletionPort dpCompletion = new DailyPriorityEntryCompletionService(opExecRepo);
            JdbcDailyPriorityRepository dpRepo = new JdbcDailyPriorityRepository(providerOf(jdbc));
            JdbcWorklistRepository worklistRepo = new JdbcWorklistRepository(providerOf(jdbc));
            JdbcProcessTemplateRepository tplRepo = new JdbcProcessTemplateRepository(providerOf(jdbc));
            JdbcTemplateApplyRepository applyRepo = new JdbcTemplateApplyRepository(providerOf(jdbc));

            UUID sectionId = UUID.randomUUID();
            UUID pmUserId = UUID.randomUUID();
            UUID opUserId = UUID.randomUUID();
            UUID tplId = UUID.randomUUID();
            UUID op1Id = UUID.randomUUID();
            UUID prodId = UUID.randomUUID();
            UUID scId = UUID.randomUUID();
            UUID scProductId = UUID.randomUUID();
            UUID step1Id = UUID.randomUUID();

            jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, ?, 'Sec')", sectionId, "S-" + sectionId.toString().substring(0, 6));
            jdbc.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) VALUES (?, 'PM', ?, 'h', ?, ?)",
                    pmUserId, "pm." + pmUserId.toString().substring(0, 8), "EMP-PM-" + pmUserId.toString().substring(0, 4), DEPT_ID);
            jdbc.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) VALUES (?, 'Op', ?, 'h', ?, ?)",
                    opUserId, "op." + opUserId.toString().substring(0, 8), "EMP-OP-" + opUserId.toString().substring(0, 4), DEPT_ID);
            jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, ?, 'Op1', ?, 'IN_HOUSE')",
                    op1Id, "O1-" + op1Id.toString().substring(0, 6), sectionId);
            jdbc.update("INSERT INTO process_templates (id, code, name) VALUES (?, ?, 'Tpl')",
                    tplId, "TPL-" + tplId.toString().substring(0, 6));
            jdbc.update("INSERT INTO process_template_steps (id, template_id, position, node_type, operation_id) VALUES (gen_random_uuid(), ?, 1, 'OPERATION', ?)",
                    tplId, op1Id);
            jdbc.update("INSERT INTO products (id, name, default_process_template_id) VALUES (?, ?, ?)",
                    prodId, "Prod-" + prodId.toString().substring(0, 6), tplId);
            jdbc.update("INSERT INTO sc_headers (id, sc_number, source, status, created_by) VALUES (?, ?, 'MANUAL', 'ACTIVE', ?)",
                    scId, "SC-" + scId.toString().substring(0, 6), pmUserId);
            jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 3)",
                    scProductId, scId, prodId);
            jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, source_template_id, step_order, node_type, operation_id) VALUES (?, ?, ?, ?, 1, 'OPERATION', ?)",
                    step1Id, scId, scProductId, tplId, op1Id);

            // Seed 3 pieces: rejected piece (FAILED op), replacement piece (AWAITING_REPLACEMENT_RELEASE, PENDING op), normal passed piece
            UUID rejectedId = UUID.randomUUID();
            UUID replacementId = UUID.randomUUID();
            UUID normalPassedId = UUID.randomUUID();
            jdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status, is_replacement) VALUES (?, ?, ?, 1, 'SC/P/001', 'REJECTED', FALSE)",
                    rejectedId, scId, scProductId);
            jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) VALUES (gen_random_uuid(), ?, ?, ?, 1, 'FAILED')",
                    scId, rejectedId, step1Id);

            jdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status, is_replacement) VALUES (?, ?, ?, 2, 'SC/P/001-R1', 'AWAITING_REPLACEMENT_RELEASE', TRUE)",
                    replacementId, scId, scProductId);
            jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) VALUES (gen_random_uuid(), ?, ?, ?, 1, 'PENDING')",
                    scId, replacementId, step1Id);

            jdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status, is_replacement) VALUES (?, ?, ?, 3, 'SC/P/002', 'IN_PRODUCTION', FALSE)",
                    normalPassedId, scId, scProductId);
            jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) VALUES (gen_random_uuid(), ?, ?, ?, 1, 'PASSED')",
                    scId, normalPassedId, step1Id);

            // 1. Material gate unblock & revert never touch AWAITING_REPLACEMENT_RELEASE
            Instant now = Instant.now();
            List<UUID> unblocked = tx.execute(s -> matRepo.unblockAwaitingMaterialPieces(scId, List.of(scProductId), now));
            assertTrue(unblocked.isEmpty());
            assertEquals("AWAITING_REPLACEMENT_RELEASE", jdbc.queryForObject("SELECT status FROM pieces WHERE id = ?", String.class, replacementId));

            List<UUID> reverted = tx.execute(s -> matRepo.revertInProductionPieces(scId, List.of(scProductId), now));
            assertEquals(List.of(normalPassedId), reverted);
            assertEquals("AWAITING_REPLACEMENT_RELEASE", jdbc.queryForObject("SELECT status FROM pieces WHERE id = ?", String.class, replacementId));
            // Restore normalPassedId to IN_PRODUCTION for remaining checks
            jdbc.update("UPDATE pieces SET status = 'IN_PRODUCTION' WHERE id = ?", normalPassedId);

            // 2. areAllPieceOperationsQcCompleted ignores REJECTED piece's FAILED op, but still counts replacement's PENDING op
            assertFalse(opExecRepo.areAllPieceOperationsQcCompleted(scProductId, step1Id));
            // When replacement becomes PASSED, completion becomes true (even with REJECTED piece still having FAILED op)
            jdbc.update("UPDATE piece_operations SET status = 'PASSED' WHERE piece_id = ?", replacementId);
            assertTrue(opExecRepo.areAllPieceOperationsQcCompleted(scProductId, step1Id));
            // Also verify markDoneIfCompleted roundtrip
            UUID dpId = UUID.randomUUID();
            jdbc.update("INSERT INTO daily_priority_entries (id, sc_id, sc_product_id, snapshot_step_id, operation_id, operator_id, priority_date, priority_rank, status, created_by) "
                            + "VALUES (?, ?, ?, ?, ?, ?, ?, 1, 'ACTIVE', ?)",
                    dpId, scId, scProductId, step1Id, op1Id, opUserId, LocalDate.now(), pmUserId);
            dpCompletion.markDoneIfCompleted(scProductId, step1Id, pmUserId, now);
            assertEquals("DONE", jdbc.queryForObject("SELECT status FROM daily_priority_entries WHERE id = ?", String.class, dpId));
            // Restore replacement to PENDING for worklist/cancel checks
            jdbc.update("UPDATE piece_operations SET status = 'PENDING' WHERE piece_id = ?", replacementId);

            // 3. Operator worklist, QC worklist, and PM board never show REJECTED or AWAITING_REPLACEMENT_RELEASE
            assertEquals(0L, worklistRepo.countOperatorWorklistItems(LocalDate.now(), opUserId));
            assertEquals(0L, worklistRepo.countQcWorklistItems(LocalDate.now(), Set.of(sectionId)));
            assertEquals(1L, worklistRepo.countBoardPieces(LocalDate.now(), sectionId, op1Id, null)); // only normalPassedId, never REJECTED or AWAITING_REPLACEMENT_RELEASE

            // 4. Capacity counts do not let REJECTED piece consume capacity
            assertEquals(0L, opExecRepo.countStartedOrCompletedForStep(scProductId, step1Id) - 1); // only normalPassedId (PASSED) counts, not REJECTED (FAILED)
            assertEquals(1L, dpRepo.countStartedPieceOperations(scProductId, step1Id));

            // 5. Piece summary counts include all 11 statuses (including REJECTED and AWAITING_REPLACEMENT_RELEASE)
            Map<String, Integer> pieceCounts = new HashMap<>();
            for (OrderRepository.GroupedStatusCountRow row : orderRepo.countPiecesByProductAndStatus(scId)) {
                if (scProductId.equals(row.scProductId())) {
                    pieceCounts.put(row.status(), row.count());
                }
            }
            Map<String, Integer> opCounts = new HashMap<>();
            for (OrderRepository.GroupedStatusCountRow row : orderRepo.countOperationsByProductAndStatus(scId)) {
                if (scProductId.equals(row.scProductId())) {
                    opCounts.put(row.status(), row.count());
                }
            }
            OrderRepository.SummaryProductRow prodRow = orderRepo.findSummaryProductsForSizeCard(scId)
                    .orElseThrow().stream().filter(p -> scProductId.equals(p.scProductId())).findFirst().orElseThrow();
            SizeCardPiecesSummaryResponse.ProductPiecesSummary summary =
                    PieceReadMapper.toProductSummary(prodRow, pieceCounts, opCounts);
            Map<String, Integer> byStatus = summary.piecesByStatus();
            assertEquals(11, byStatus.size());
            assertEquals(1, byStatus.get("REJECTED"));
            assertEquals(1, byStatus.get("AWAITING_REPLACEMENT_RELEASE"));

            // 6. Template in-use and apply queries treat REJECTED as terminal (when only REJECTED/COMPLETED remain)
            jdbc.update("UPDATE pieces SET status = 'COMPLETED' WHERE id IN (?, ?)", replacementId, normalPassedId);
            assertFalse(tplRepo.hasInProgressProducts(tplId));
            assertTrue(applyRepo.findInProgressProductsForTemplate(tplId).isEmpty());

            // Restore replacementId to AWAITING_REPLACEMENT_RELEASE before cancel cascade test
            jdbc.update("UPDATE pieces SET status = 'AWAITING_REPLACEMENT_RELEASE' WHERE id = ?", replacementId);
            jdbc.update("UPDATE piece_operations SET status = 'PENDING' WHERE piece_id = ?", replacementId);

            // 7. SC cancel cascade keeps REJECTED, cancels AWAITING_REPLACEMENT_RELEASE and its PENDING ops
            tx.executeWithoutResult(s -> orderRepo.cascadeCancelPiecesAndOperations(scId, pmUserId, now, "Cancelled for test"));
            assertEquals("REJECTED", jdbc.queryForObject("SELECT status FROM pieces WHERE id = ?", String.class, rejectedId));
            assertEquals("CANCELLED", jdbc.queryForObject("SELECT status FROM pieces WHERE id = ?", String.class, replacementId));
            assertEquals("CANCELLED", jdbc.queryForObject("SELECT status FROM piece_operations WHERE piece_id = ?", String.class, replacementId));
        });
    }
}
