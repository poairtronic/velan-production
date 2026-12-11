package com.velan.production.quality;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.velan.production.execution.internal.infrastructure.JdbcOperatorExecutionRepository;
import com.velan.production.order.internal.infrastructure.JdbcMaterialGateRepository;
import com.velan.production.order.internal.infrastructure.JdbcOrderRepository;
import com.velan.production.quality.internal.domain.QcExecutionRepository.NextOperationCandidateRow;
import com.velan.production.quality.internal.infrastructure.JdbcQcExecutionRepository;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import java.sql.Statement;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Phase 29.8 DB gate for the SUPERSEDED / RESOLVED_BY_EXTRA / piece-scoped-step
 * query patches listed in 29.3b, plus the SC cancel cascade and material gate.
 *
 * The two "doesNotTreat...AsIncomplete" tests encode the owner-approved
 * behaviour (the new attempt / extra step must not hide later routing steps)
 * and
 * are expected to fail until the previous-operation subquery in
 * findNextPendingOperationsForPieces also ignores SUPERSEDED and
 * RESOLVED_BY_EXTRA.
 */
@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class SupersededAndScopedStepQueryDbTests {

        private static <T> ObjectProvider<T> providerOf(T instance) {
                return new ObjectProvider<>() {
                        @Override
                        public T getObject() {
                                return instance;
                        }

                        @Override
                        public T getObject(Object... args) {
                                return instance;
                        }

                        @Override
                        public T getIfAvailable() {
                                return instance;
                        }

                        @Override
                        public T getIfUnique() {
                                return instance;
                        }
                };
        }

        private record Fixture(
                        JdbcTemplate jdbc,
                        JdbcQcExecutionRepository qcRepo,
                        JdbcOperatorExecutionRepository operatorRepo,
                        JdbcOrderRepository orderRepo,
                        JdbcMaterialGateRepository materialGateRepo,
                        UUID scId,
                        UUID scProductId,
                        UUID pmId,
                        UUID sectionId,
                        UUID step1Id,
                        UUID step2Id,
                        UUID step3Id,
                        UUID step4Id,
                        UUID operationId) {

                UUID addPiece(int serialNo, String status) {
                        UUID pieceId = UUID.randomUUID();
                        jdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status) "
                                        + "VALUES (?, ?, ?, ?, ?, ?)",
                                        pieceId, scId, scProductId, serialNo,
                                        "SN-" + pieceId.toString().substring(0, 12), status);
                        return pieceId;
                }

                UUID addOp(UUID pieceId, UUID stepId, int attemptNo, String status) {
                        UUID opId = UUID.randomUUID();
                        jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) "
                                        + "VALUES (?, ?, ?, ?, ?, ?)",
                                        opId, scId, pieceId, stepId, attemptNo, status);
                        return opId;
                }

                UUID addExtraStep(UUID pieceId, int stepOrder, UUID operationId) {
                        UUID stepId = UUID.randomUUID();
                        jdbc.update("INSERT INTO sc_product_template_steps "
                                        + "(id, sc_id, sc_product_id, source_template_id, step_order, node_type, operation_id, "
                                        + " is_extra_process, scoped_piece_id) "
                                        + "VALUES (?, ?, ?, NULL, ?, 'OPERATION', ?, TRUE, ?)",
                                        stepId, scId, scProductId, stepOrder, operationId, pieceId);
                        return stepId;
                }
        }

        private Fixture createFixture(DataSource ds) {
                JdbcTemplate jdbc = new JdbcTemplate(ds);
                UUID pmId = UUID.randomUUID();
                UUID deptId = UUID.fromString("11111111-1111-4111-8111-111111111001");
                jdbc.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                                + "VALUES (?, 'PM', ?, 'h', ?, ?)",
                                pmId, "pm." + pmId.toString().substring(0, 8), "EMP-" + pmId.toString().substring(0, 8),
                                deptId);

                UUID scId = UUID.randomUUID();
                UUID productId = UUID.randomUUID();
                UUID scProductId = UUID.randomUUID();
                jdbc.update("INSERT INTO products (id, name) VALUES (?, ?)", productId,
                                "Prod-" + productId.toString().substring(0, 6));
                jdbc.update("INSERT INTO sc_headers (id, sc_number, source, status, created_by) VALUES (?, ?, 'MANUAL', 'ACTIVE', ?)",
                                scId, "SC-" + scId.toString().substring(0, 8), pmId);
                jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 10)",
                                scProductId, scId, productId);

                UUID sectionId = UUID.randomUUID();
                jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, ?, 'Machining')",
                                sectionId, "SEC-" + sectionId.toString().substring(0, 6));

                UUID operationId = UUID.randomUUID();
                jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, ?, 'Machining', ?, 'IN_HOUSE')",
                                operationId, "OP-" + operationId.toString().substring(0, 6), sectionId);

                UUID[] stepIds = new UUID[4];
                for (int i = 0; i < 4; i++) {
                        stepIds[i] = UUID.randomUUID();
                        jdbc.update("INSERT INTO sc_product_template_steps "
                                        + "(id, sc_id, sc_product_id, source_template_id, step_order, node_type, operation_id) "
                                        + "VALUES (?, ?, ?, NULL, ?, 'OPERATION', ?)",
                                        stepIds[i], scId, scProductId, i + 1, operationId);
                }

                return new Fixture(jdbc,
                                new JdbcQcExecutionRepository(providerOf(jdbc)),
                                new JdbcOperatorExecutionRepository(providerOf(jdbc)),
                                new JdbcOrderRepository(providerOf(jdbc)),
                                new JdbcMaterialGateRepository(providerOf(jdbc)),
                                scId, scProductId, pmId, sectionId,
                                stepIds[0], stepIds[1], stepIds[2], stepIds[3], operationId);
        }

        private void runWithV035Schema(String prefix, java.util.function.Consumer<DataSource> testBody)
                        throws Exception {
                var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
                DatabaseTestSupport.withMigratedSchema(cfg, prefix, (conn, schema) -> {
                        testBody.accept(DatabaseTestSupport.getSharedDataSource(cfg, schema));
                });
        }

        private static Map<UUID, NextOperationCandidateRow> nextByPiece(List<NextOperationCandidateRow> rows) {
                return rows.stream().collect(Collectors.toMap(r -> r.pieceId(), Function.identity(), (a, b) -> a));
        }

        @Test
        void nextPendingIncludesNewAttemptAfterReturn() throws Exception {
                runWithV035Schema("velan_p298_next_attempt", ds -> {
                        Fixture f = createFixture(ds);
                        UUID pieceId = f.addPiece(1, "IN_PRODUCTION_REWORK");
                        f.addOp(pieceId, f.step1Id(), 1, "PASSED");
                        f.addOp(pieceId, f.step2Id(), 1, "SUPERSEDED");
                        UUID attempt2 = f.addOp(pieceId, f.step2Id(), 2, "PENDING");
                        f.addOp(pieceId, f.step3Id(), 1, "PENDING");

                        Map<UUID, NextOperationCandidateRow> next = nextByPiece(
                                        f.qcRepo().findNextPendingOperationsForPieces(List.of(pieceId)));
                        assertNotNull(next.get(pieceId),
                                        "The re-run attempt must be discoverable as the next operation");
                        assertEquals(attempt2, next.get(pieceId).nextPieceOperationId());
                        assertEquals(f.step2Id(), next.get(pieceId).nextSnapshotStepId());
                });
        }

        @Test
        void nextPendingIncludesPieceScopedExtraStepOnlyForOwningPiece() throws Exception {
                runWithV035Schema("velan_p298_next_scoped", ds -> {
                        Fixture f = createFixture(ds);
                        UUID p1 = f.addPiece(1, "IN_PRODUCTION_EXTRA_PROCESS");
                        f.addOp(p1, f.step1Id(), 1, "PASSED");
                        UUID failed = f.addOp(p1, f.step2Id(), 1, "FAILED");
                        UUID extraStep = f.addExtraStep(p1, 2, f.operationId());
                        UUID extraOp = f.addOp(p1, extraStep, 1, "PENDING");
                        f.addOp(p1, f.step3Id(), 1, "PENDING");

                        UUID p2 = f.addPiece(2, "IN_PRODUCTION");
                        f.addOp(p2, f.step1Id(), 1, "PASSED");
                        UUID p2Step2 = f.addOp(p2, f.step2Id(), 1, "PENDING");
                        f.addOp(p2, f.step3Id(), 1, "PENDING");

                        Map<UUID, NextOperationCandidateRow> next = nextByPiece(
                                        f.qcRepo().findNextPendingOperationsForPieces(List.of(p1, p2)));
                        assertEquals(extraOp, next.get(p1).nextPieceOperationId(),
                                        "The owning piece must see its own scoped extra step");
                        assertEquals(p2Step2, next.get(p2).nextPieceOperationId(),
                                        "A sibling must not see another piece's scoped extra step");
                        assertFalse(f.jdbc().queryForList(
                                        "SELECT id FROM piece_operations WHERE piece_id = ? AND snapshot_step_id = ?",
                                        UUID.class, p2, extraStep).contains(extraOp));
                        assertTrue(failed != null);
                });
        }

        @Test
        void nextPendingDoesNotTreatResolvedByExtraAsIncomplete() throws Exception {
                runWithV035Schema("velan_p298_next_resolved", ds -> {
                        Fixture f = createFixture(ds);
                        UUID pieceId = f.addPiece(1, "IN_PRODUCTION_EXTRA_PROCESS");
                        f.addOp(pieceId, f.step1Id(), 1, "PASSED");
                        f.addOp(pieceId, f.step2Id(), 1, "RESOLVED_BY_EXTRA");
                        UUID extraStep = f.addExtraStep(pieceId, 2, f.operationId());
                        f.addOp(pieceId, extraStep, 1, "PASSED");
                        UUID step3Op = f.addOp(pieceId, f.step3Id(), 1, "PENDING");

                        Map<UUID, NextOperationCandidateRow> next = nextByPiece(
                                        f.qcRepo().findNextPendingOperationsForPieces(List.of(pieceId)));
                        assertNotNull(next.get(pieceId),
                                        "RESOLVED_BY_EXTRA is a resolved status and must not block the next normal step");
                        assertEquals(step3Op, next.get(pieceId).nextPieceOperationId());
                });
        }

        @Test
        void nextPendingDoesNotTreatSupersededAttemptAsIncomplete() throws Exception {
                runWithV035Schema("velan_p298_next_superseded", ds -> {
                        Fixture f = createFixture(ds);
                        UUID pieceId = f.addPiece(1, "IN_PRODUCTION_REWORK");
                        f.addOp(pieceId, f.step1Id(), 1, "PASSED");
                        f.addOp(pieceId, f.step2Id(), 1, "SUPERSEDED");
                        f.addOp(pieceId, f.step2Id(), 2, "PASSED");
                        UUID step3Op = f.addOp(pieceId, f.step3Id(), 2, "PENDING");

                        Map<UUID, NextOperationCandidateRow> next = nextByPiece(
                                        f.qcRepo().findNextPendingOperationsForPieces(List.of(pieceId)));
                        assertNotNull(next.get(pieceId),
                                        "The superseded attempt-1 row must not block the next normal step after a passed re-run");
                        assertEquals(step3Op, next.get(pieceId).nextPieceOperationId());
                });
        }

        @Test
        void unresolvedExcludesSupersededAndResolvedByExtraButKeepsPending() throws Exception {
                runWithV035Schema("velan_p298_unresolved", ds -> {
                        Fixture f = createFixture(ds);
                        UUID a = f.addPiece(1, "IN_PRODUCTION_REWORK");
                        f.addOp(a, f.step1Id(), 1, "PASSED");
                        f.addOp(a, f.step2Id(), 1, "SUPERSEDED");
                        f.addOp(a, f.step2Id(), 2, "PASSED");

                        UUID b = f.addPiece(2, "IN_PRODUCTION_EXTRA_PROCESS");
                        f.addOp(b, f.step1Id(), 1, "PASSED");
                        f.addOp(b, f.step2Id(), 1, "RESOLVED_BY_EXTRA");

                        List<UUID> unresolved = f.qcRepo().findPiecesWithUnresolvedOperations(List.of(a, b), List.of());
                        assertTrue(unresolved.isEmpty(),
                                        "SUPERSEDED and RESOLVED_BY_EXTRA rows are historical and must not keep a piece open");

                        UUID c = f.addPiece(3, "IN_PRODUCTION");
                        f.addOp(c, f.step1Id(), 1, "PENDING");
                        List<UUID> withPending = f.qcRepo().findPiecesWithUnresolvedOperations(List.of(a, b, c),
                                        List.of());
                        assertEquals(List.of(c), withPending);
                });
        }

        @Test
        void operatorCompletionTreatsSupersededAndResolvedByExtraAsResolved() throws Exception {
                runWithV035Schema("velan_p298_completion", ds -> {
                        Fixture f = createFixture(ds);
                        UUID a = f.addPiece(1, "IN_PRODUCTION_REWORK");
                        f.addOp(a, f.step2Id(), 1, "SUPERSEDED");
                        f.addOp(a, f.step2Id(), 2, "PASSED");

                        UUID b = f.addPiece(2, "IN_PRODUCTION_EXTRA_PROCESS");
                        f.addOp(b, f.step2Id(), 1, "RESOLVED_BY_EXTRA");

                        assertTrue(f.operatorRepo().areAllPieceOperationsQcCompleted(f.scProductId(), f.step2Id()),
                                        "SUPERSEDED and RESOLVED_BY_EXTRA must count as resolved for the DONE hook");
                });
        }

        @Test
        void scCancelPreservesSupersededAndResolvedByExtraRows() throws Exception {
                runWithV035Schema("velan_p298_cancel", ds -> {
                        Fixture f = createFixture(ds);
                        UUID pieceId = f.addPiece(1, "IN_PRODUCTION_REWORK");
                        UUID pending = f.addOp(pieceId, f.step1Id(), 1, "PENDING");
                        UUID superseded = f.addOp(pieceId, f.step2Id(), 1, "SUPERSEDED");
                        UUID resolvedExtra = f.addOp(pieceId, f.step3Id(), 1, "RESOLVED_BY_EXTRA");
                        UUID passed = f.addOp(pieceId, f.step4Id(), 1, "PASSED");

                        f.orderRepo().cascadeCancelPiecesAndOperations(f.scId(), f.pmId(), Instant.now(),
                                        "SC cancelled");

                        assertEquals("CANCELLED", f.jdbc().queryForObject(
                                        "SELECT status FROM pieces WHERE id = ?", String.class, pieceId));
                        assertEquals("CANCELLED", f.jdbc().queryForObject(
                                        "SELECT status FROM piece_operations WHERE id = ?", String.class, pending));
                        assertEquals("SUPERSEDED", f.jdbc().queryForObject(
                                        "SELECT status FROM piece_operations WHERE id = ?", String.class, superseded));
                        assertEquals("RESOLVED_BY_EXTRA", f.jdbc().queryForObject(
                                        "SELECT status FROM piece_operations WHERE id = ?", String.class,
                                        resolvedExtra));
                        assertEquals("PASSED", f.jdbc().queryForObject(
                                        "SELECT status FROM piece_operations WHERE id = ?", String.class, passed));
                        assertEquals(1, f.jdbc().queryForObject(
                                        "SELECT COUNT(*) FROM piece_events WHERE piece_id = ? AND event_type = 'PIECE_CANCELLED'",
                                        Integer.class, pieceId));
                });
        }

        @Test
        void materialGateReadiesOnlyFirstNormalPendingAttemptOne() throws Exception {
                runWithV035Schema("velan_p298_material", ds -> {
                        Fixture f = createFixture(ds);
                        UUID p1 = f.addPiece(1, "AWAITING_MATERIAL");
                        UUID first = f.addOp(p1, f.step1Id(), 1, "PENDING");
                        f.addOp(p1, f.step2Id(), 1, "PENDING");
                        UUID extraStep = f.addExtraStep(p1, 1, f.operationId());
                        UUID extraOp = f.addOp(p1, extraStep, 1, "PENDING");

                        UUID p2 = f.addPiece(2, "AWAITING_MATERIAL");
                        f.addOp(p2, f.step1Id(), 1, "SUPERSEDED");
                        f.addOp(p2, f.step1Id(), 2, "PENDING");
                        f.addOp(p2, f.step2Id(), 1, "PENDING");

                        f.materialGateRepo().readyFirstPendingOperations(f.scId(), List.of(p1, p2));

                        assertEquals("READY", f.jdbc().queryForObject(
                                        "SELECT status FROM piece_operations WHERE id = ?", String.class, first));
                        assertEquals("PENDING", f.jdbc().queryForObject(
                                        "SELECT status FROM piece_operations WHERE id = ?", String.class, extraOp),
                                        "Piece-scoped extra steps are not eligible for the material-gate first-operation unlock");
                        assertEquals(0, f.jdbc().queryForObject(
                                        "SELECT COUNT(*) FROM piece_operations WHERE piece_id = ? AND status = 'READY'",
                                        Integer.class, p2),
                                        "A superseded attempt or attempt_no > 1 must not be readied by the material gate");
                });
        }
}
