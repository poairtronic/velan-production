package com.velan.production.quality;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.velan.production.execution.internal.infrastructure.JdbcDailyPriorityRepository;
import com.velan.production.quality.api.AwaitingReplacementReleaseItemResponse;
import com.velan.production.quality.api.ReleaseReplacementCommand;
import com.velan.production.quality.api.ReleaseReplacementResult;
import com.velan.production.quality.internal.infrastructure.JdbcExceptionExecutionRepository;
import com.velan.production.quality.internal.infrastructure.JdbcReplacementReleaseRepository;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class ReplacementReleaseDbTests {

    private static final UUID DEPT_ID = UUID.fromString("11111111-1111-4111-8111-111111111001");

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> providerOf(T instance) {
        return new ObjectProvider<>() {
            @Override public T getObject() { return instance; }
            @Override public T getObject(Object... args) { return instance; }
            @Override public T getIfAvailable() { return instance; }
            @Override public T getIfUnique() { return instance; }
        };
    }

    private record SeedCtx(
            UUID userId, UUID sectionId, UUID op1Id, UUID op2Id, UUID productId) {}

    private static SeedCtx seedBase(JdbcTemplate jdbc, String tag) {
        UUID sectionId = UUID.randomUUID();
        jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, ?, ?)", sectionId, "S-" + tag, "Sec " + tag);
        UUID userId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO users (id, name, login, password_hash, employee_id, department_id) VALUES (?, ?, ?, 'h', ?, ?)",
                userId, "PM " + tag, "pm." + tag, "E-" + tag, DEPT_ID);
        jdbc.update("INSERT INTO user_sections (id, user_id, section_id) VALUES (?, ?, ?)",
                UUID.randomUUID(), userId, sectionId);
        UUID op1Id = UUID.randomUUID();
        jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, ?, ?, ?, 'IN_HOUSE')",
                op1Id, "OP1-" + tag, "Cutting " + tag, sectionId);
        UUID op2Id = UUID.randomUUID();
        jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, ?, ?, ?, 'IN_HOUSE')",
                op2Id, "OP2-" + tag, "Grinding " + tag, sectionId);
        UUID productId = UUID.randomUUID();
        jdbc.update("INSERT INTO products (id, name) VALUES (?, ?)", productId, "Prod " + tag);
        return new SeedCtx(userId, sectionId, op1Id, op2Id, productId);
    }

    private static UUID insertSc(JdbcTemplate jdbc, UUID userId, String scNum, String status) {
        UUID scId = UUID.randomUUID();
        if ("CANCELLED".equals(status)) {
            jdbc.update("INSERT INTO sc_headers (id, sc_number, source, status, created_by, cancelled_at, cancelled_by, cancel_reason) VALUES (?, ?, 'MANUAL', ?, ?, NOW(), ?, 'test cancel')",
                    scId, scNum, status, userId, userId);
        } else {
            jdbc.update("INSERT INTO sc_headers (id, sc_number, source, status, created_by) VALUES (?, ?, 'MANUAL', ?, ?)",
                    scId, scNum, status, userId);
        }
        return scId;
    }

    private static UUID insertScProduct(JdbcTemplate jdbc, UUID scId, UUID productId) {
        UUID scProdId = UUID.randomUUID();
        jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 10)", scProdId, scId, productId);
        return scProdId;
    }

    private static UUID insertStep(JdbcTemplate jdbc, UUID scId, UUID scProdId, int order, UUID opId, boolean extra) {
        UUID stepId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id, is_extra_process) VALUES (?, ?, ?, ?, 'OPERATION', ?, ?)",
                stepId, scId, scProdId, order, opId, extra);
        return stepId;
    }

    private static UUID insertPiece(
            JdbcTemplate jdbc, UUID scId, UUID scProdId, int serialNo, String serial, String status, boolean isReplacement) {
        UUID pieceId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status, is_replacement) VALUES (?, ?, ?, ?, ?, ?, ?)",
                pieceId, scId, scProdId, serialNo, serial, status, isReplacement);
        return pieceId;
    }

    private static UUID insertPieceOp(
            JdbcTemplate jdbc, UUID scId, UUID pieceId, UUID stepId, int attemptNo, String status) {
        UUID poId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status, version) VALUES (?, ?, ?, ?, ?, ?, 0)",
                poId, scId, pieceId, stepId, attemptNo, status);
        return poId;
    }

    @Test
    void releaseSingleMovesToInProductionAndReadiesFirstOp() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "p32_rel1", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            SeedCtx ctx = seedBase(jdbc, "rel1");
            UUID scId = insertSc(jdbc, ctx.userId(), "SC-R1", "ACTIVE");
            UUID scProdId = insertScProduct(jdbc, scId, ctx.productId());
            UUID step1 = insertStep(jdbc, scId, scProdId, 1, ctx.op1Id(), false);
            UUID step2 = insertStep(jdbc, scId, scProdId, 2, ctx.op2Id(), false);
            UUID pieceId = insertPiece(jdbc, scId, scProdId, 1, "SC-R1/P/1-R1", "AWAITING_REPLACEMENT_RELEASE", true);
            UUID po1 = insertPieceOp(jdbc, scId, pieceId, step1, 1, "PENDING");
            UUID po2 = insertPieceOp(jdbc, scId, pieceId, step2, 1, "PENDING");

            JdbcReplacementReleaseRepository repo = new JdbcReplacementReleaseRepository(providerOf(jdbc));
            List<ReleaseReplacementResult> res = repo.releaseBulk(
                    new ReleaseReplacementCommand(List.of(pieceId), "Release single"), ctx.userId(), Instant.now());

            assertEquals(1, res.size());
            assertEquals(po1, res.get(0).readiedPieceOperationId());
            assertEquals("Cutting rel1", res.get(0).readiedOperationName());
            assertEquals("IN_PRODUCTION", jdbc.queryForObject("SELECT status FROM pieces WHERE id = ?", String.class, pieceId));
            assertEquals("READY", jdbc.queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, po1));
            assertEquals("PENDING", jdbc.queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, po2));
        });
    }

    @Test
    void releaseBulkAcrossTwoSizeCards() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "p32_rel2sc", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            SeedCtx ctx = seedBase(jdbc, "rel2sc");

            UUID sc1 = insertSc(jdbc, ctx.userId(), "SC-R2A", "ACTIVE");
            UUID sp1 = insertScProduct(jdbc, sc1, ctx.productId());
            UUID s1 = insertStep(jdbc, sc1, sp1, 1, ctx.op1Id(), false);
            UUID p1 = insertPiece(jdbc, sc1, sp1, 1, "SC-R2A/P/1-R1", "AWAITING_REPLACEMENT_RELEASE", true);
            UUID po1 = insertPieceOp(jdbc, sc1, p1, s1, 1, "PENDING");

            UUID sc2 = insertSc(jdbc, ctx.userId(), "SC-R2B", "ACTIVE");
            UUID sp2 = insertScProduct(jdbc, sc2, ctx.productId());
            UUID s2 = insertStep(jdbc, sc2, sp2, 1, ctx.op2Id(), false);
            UUID p2 = insertPiece(jdbc, sc2, sp2, 1, "SC-R2B/P/1-R1", "AWAITING_REPLACEMENT_RELEASE", true);
            UUID po2 = insertPieceOp(jdbc, sc2, p2, s2, 1, "PENDING");

            JdbcReplacementReleaseRepository repo = new JdbcReplacementReleaseRepository(providerOf(jdbc));
            List<ReleaseReplacementResult> res = repo.releaseBulk(
                    new ReleaseReplacementCommand(List.of(p1, p2), null), ctx.userId(), Instant.now());

            assertEquals(2, res.size());
            assertEquals("READY", jdbc.queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, po1));
            assertEquals("READY", jdbc.queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, po2));
        });
    }

    @Test
    void notAwaitingReplacementReleaseThrows409() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "p32_notawait", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            SeedCtx ctx = seedBase(jdbc, "na");
            UUID scId = insertSc(jdbc, ctx.userId(), "SC-NA", "ACTIVE");
            UUID sp = insertScProduct(jdbc, scId, ctx.productId());
            UUID s1 = insertStep(jdbc, scId, sp, 1, ctx.op1Id(), false);
            UUID pieceId = insertPiece(jdbc, scId, sp, 1, "SC-NA/P/1-R1", "IN_PRODUCTION", true);
            insertPieceOp(jdbc, scId, pieceId, s1, 1, "READY");

            JdbcReplacementReleaseRepository repo = new JdbcReplacementReleaseRepository(providerOf(jdbc));
            assertThrows(ConflictException.class, () -> repo.releaseBulk(
                    new ReleaseReplacementCommand(List.of(pieceId), null), ctx.userId(), Instant.now()));
        });
    }

    @Test
    void nonReplacementPieceThrows409() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "p32_nonrep", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            SeedCtx ctx = seedBase(jdbc, "nr");
            UUID scId = insertSc(jdbc, ctx.userId(), "SC-NR", "ACTIVE");
            UUID sp = insertScProduct(jdbc, scId, ctx.productId());
            UUID s1 = insertStep(jdbc, scId, sp, 1, ctx.op1Id(), false);
            UUID pieceId = insertPiece(jdbc, scId, sp, 1, "SC-NR/P/1", "AWAITING_REPLACEMENT_RELEASE", false);
            insertPieceOp(jdbc, scId, pieceId, s1, 1, "PENDING");

            JdbcReplacementReleaseRepository repo = new JdbcReplacementReleaseRepository(providerOf(jdbc));
            assertThrows(ConflictException.class, () -> repo.releaseBulk(
                    new ReleaseReplacementCommand(List.of(pieceId), null), ctx.userId(), Instant.now()));
        });
    }

    @Test
    void scDraftIntakeArchivedCancelledThrows422() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "p32_scstat", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            SeedCtx ctx = seedBase(jdbc, "scstat");
            JdbcReplacementReleaseRepository repo = new JdbcReplacementReleaseRepository(providerOf(jdbc));

            for (String scStatus : List.of("DRAFT_INTAKE", "ARCHIVED", "CANCELLED")) {
                UUID scId = insertSc(jdbc, ctx.userId(), "SC-" + scStatus, scStatus);
                UUID sp = insertScProduct(jdbc, scId, ctx.productId());
                UUID s1 = insertStep(jdbc, scId, sp, 1, ctx.op1Id(), false);
                UUID pieceId = insertPiece(jdbc, scId, sp, 1, "SC-" + scStatus + "/P/1-R1", "AWAITING_REPLACEMENT_RELEASE", true);
                insertPieceOp(jdbc, scId, pieceId, s1, 1, "PENDING");

                assertThrows(BusinessRuleException.class, () -> repo.releaseBulk(
                        new ReleaseReplacementCommand(List.of(pieceId), null), ctx.userId(), Instant.now()));
            }
        });
    }

    @Test
    void mixedValidAndInvalidRollsBackAllOrNothing() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "p32_mix", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
            SeedCtx ctx = seedBase(jdbc, "mix");

            UUID scId = insertSc(jdbc, ctx.userId(), "SC-MIX", "ACTIVE");
            UUID sp = insertScProduct(jdbc, scId, ctx.productId());
            UUID s1 = insertStep(jdbc, scId, sp, 1, ctx.op1Id(), false);
            UUID validPiece = insertPiece(jdbc, scId, sp, 1, "SC-MIX/P/1-R1", "AWAITING_REPLACEMENT_RELEASE", true);
            UUID poValid = insertPieceOp(jdbc, scId, validPiece, s1, 1, "PENDING");
            UUID badPiece = insertPiece(jdbc, scId, sp, 2, "SC-MIX/P/2-R1", "IN_PRODUCTION", true);
            insertPieceOp(jdbc, scId, badPiece, s1, 1, "READY");

            JdbcReplacementReleaseRepository repo = new JdbcReplacementReleaseRepository(providerOf(jdbc));
            assertThrows(ConflictException.class, () -> tx.executeWithoutResult(status ->
                    repo.releaseBulk(new ReleaseReplacementCommand(List.of(validPiece, badPiece), null),
                            ctx.userId(), Instant.now())));

            assertEquals("AWAITING_REPLACEMENT_RELEASE",
                    jdbc.queryForObject("SELECT status FROM pieces WHERE id = ?", String.class, validPiece));
            assertEquals("PENDING",
                    jdbc.queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, poValid));
        });
    }

    @Test
    void firstOpMatchesReadyFirstPendingOperationsSelection() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "p32_sel", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            SeedCtx ctx = seedBase(jdbc, "sel");
            UUID scId = insertSc(jdbc, ctx.userId(), "SC-SEL", "ACTIVE");
            UUID sp = insertScProduct(jdbc, scId, ctx.productId());
            UUID pieceId = insertPiece(jdbc, scId, sp, 1, "SC-SEL/P/1-R1", "AWAITING_REPLACEMENT_RELEASE", true);
            UUID extraStep = insertStep(jdbc, scId, sp, 1, ctx.op1Id(), true);
            UUID firstNormalStep = insertStep(jdbc, scId, sp, 2, ctx.op2Id(), false);
            UUID extraPo = insertPieceOp(jdbc, scId, pieceId, extraStep, 1, "PENDING");
            UUID normalPo = insertPieceOp(jdbc, scId, pieceId, firstNormalStep, 1, "PENDING");

            JdbcReplacementReleaseRepository repo = new JdbcReplacementReleaseRepository(providerOf(jdbc));
            List<ReleaseReplacementResult> res = repo.releaseBulk(
                    new ReleaseReplacementCommand(List.of(pieceId), null), ctx.userId(), Instant.now());

            assertEquals(normalPo, res.get(0).readiedPieceOperationId());
            assertEquals("READY", jdbc.queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, normalPo));
            assertEquals("PENDING", jdbc.queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, extraPo));
        });
    }

    @Test
    void pieceEventsRowWrittenOnRelease() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "p32_evt", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            SeedCtx ctx = seedBase(jdbc, "evt");
            UUID scId = insertSc(jdbc, ctx.userId(), "SC-EVT", "ACTIVE");
            UUID sp = insertScProduct(jdbc, scId, ctx.productId());
            UUID s1 = insertStep(jdbc, scId, sp, 1, ctx.op1Id(), false);
            UUID pieceId = insertPiece(jdbc, scId, sp, 1, "SC-EVT/P/1-R1", "AWAITING_REPLACEMENT_RELEASE", true);
            insertPieceOp(jdbc, scId, pieceId, s1, 1, "PENDING");

            JdbcReplacementReleaseRepository repo = new JdbcReplacementReleaseRepository(providerOf(jdbc));
            repo.releaseBulk(new ReleaseReplacementCommand(List.of(pieceId), "Urgent"), ctx.userId(), Instant.now());

            Integer count = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM piece_events WHERE piece_id = ? AND event_type = 'REPLACEMENT_RELEASED' AND from_status = 'AWAITING_REPLACEMENT_RELEASE' AND to_status = 'IN_PRODUCTION' AND note = 'Urgent'",
                    Integer.class, pieceId);
            assertEquals(1, count);
        });
    }

    @Test
    void releasedPieceLeavesAwaitingReplacementReleaseList() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "p32_list", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            SeedCtx ctx = seedBase(jdbc, "list");
            UUID scId = insertSc(jdbc, ctx.userId(), "SC-LST", "ACTIVE");
            UUID sp = insertScProduct(jdbc, scId, ctx.productId());
            UUID s1 = insertStep(jdbc, scId, sp, 1, ctx.op1Id(), false);

            UUID origPiece = insertPiece(jdbc, scId, sp, 1, "SC-LST/P/1", "REJECTED", false);
            UUID origPo = insertPieceOp(jdbc, scId, origPiece, s1, 1, "FAILED");
            UUID excId = UUID.randomUUID();
            jdbc.update(
                    "INSERT INTO qc_exceptions (id, sc_id, piece_id, piece_operation_id, attempt_no, exception_type, reason, status, raised_by, executed_at, executed_by, version) VALUES (?, ?, ?, ?, 1, 'QC_FAIL', 'test reason', 'EXECUTED', ?, NOW(), ?, 1)",
                    excId, scId, origPiece, origPo, ctx.userId(), ctx.userId());
            UUID repPiece = insertPiece(jdbc, scId, sp, 2, "SC-LST/P/1-R1", "AWAITING_REPLACEMENT_RELEASE", true);
            insertPieceOp(jdbc, scId, repPiece, s1, 1, "PENDING");
            jdbc.update(
                    "INSERT INTO piece_replacement_lineage (id, sc_id, original_piece_id, replacement_piece_id, qc_exception_id, created_by, lineage_depth) VALUES (?, ?, ?, ?, ?, ?, 1)",
                    UUID.randomUUID(), scId, origPiece, repPiece, excId, ctx.userId());

            JdbcExceptionExecutionRepository execRepo = new JdbcExceptionExecutionRepository(providerOf(jdbc));
            List<AwaitingReplacementReleaseItemResponse> before = execRepo.findAwaitingReplacementRelease(scId, sp, 0, 50).items();
            assertEquals(1, before.size());

            JdbcReplacementReleaseRepository releaseRepo = new JdbcReplacementReleaseRepository(providerOf(jdbc));
            releaseRepo.releaseBulk(new ReleaseReplacementCommand(List.of(repPiece), null), ctx.userId(), Instant.now());

            List<AwaitingReplacementReleaseItemResponse> after = execRepo.findAwaitingReplacementRelease(scId, sp, 0, 50).items();
            assertTrue(after.isEmpty());
        });
    }

    @Test
    void releasedPieceAppearsInDailyPriorityCandidates() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "p32_dp", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            SeedCtx ctx = seedBase(jdbc, "dp");
            UUID scId = insertSc(jdbc, ctx.userId(), "SC-DP", "ACTIVE");
            UUID sp = insertScProduct(jdbc, scId, ctx.productId());
            UUID s1 = insertStep(jdbc, scId, sp, 1, ctx.op1Id(), false);
            UUID repPiece = insertPiece(jdbc, scId, sp, 1, "SC-DP/P/1-R1", "AWAITING_REPLACEMENT_RELEASE", true);
            insertPieceOp(jdbc, scId, repPiece, s1, 1, "PENDING");

            JdbcDailyPriorityRepository dpRepo = new JdbcDailyPriorityRepository(providerOf(jdbc));
            long readyBefore = dpRepo.findCandidates(LocalDate.now(), ctx.userId()).stream()
                    .filter(c -> c.snapshotStepId().equals(s1))
                    .mapToLong(JdbcDailyPriorityRepository.CandidateRow::readyPieceCount)
                    .findFirst().orElse(-1L);
            assertEquals(0L, readyBefore);

            JdbcReplacementReleaseRepository releaseRepo = new JdbcReplacementReleaseRepository(providerOf(jdbc));
            releaseRepo.releaseBulk(new ReleaseReplacementCommand(List.of(repPiece), null), ctx.userId(), Instant.now());

            long readyAfter = dpRepo.findCandidates(LocalDate.now(), ctx.userId()).stream()
                    .filter(c -> c.snapshotStepId().equals(s1))
                    .mapToLong(JdbcDailyPriorityRepository.CandidateRow::readyPieceCount)
                    .findFirst().orElse(-1L);
            assertEquals(1L, readyAfter);
            assertFalse(dpRepo.findCandidates(LocalDate.now(), ctx.userId()).isEmpty());
        });
    }
}
