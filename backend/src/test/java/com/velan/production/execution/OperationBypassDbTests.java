package com.velan.production.execution;

import com.velan.production.execution.internal.application.OperationBypassService;
import com.velan.production.execution.internal.domain.operationcontrol.BypassCommand;
import com.velan.production.order.internal.infrastructure.JdbcMaterialGateRepository;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class OperationBypassDbTests {

    private static final String REASON = "Bypassing step with valid engineering reason";

    @Test
    void bypassPendingMiddleStepLeavesNextPending() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p33_bp1", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            var tx = Phase33DbTestFixtures.txManager(ds);
            OperationBypassService svc = Phase33DbTestFixtures.bypassService(ds, jdbc, tx);

            UUID sec = Phase33DbTestFixtures.seedSection(jdbc, "bp1");
            UUID pm = Phase33DbTestFixtures.seedUser(jdbc, sec, "bp1");
            UUID op1 = Phase33DbTestFixtures.seedOperation(jdbc, sec, "OP1", "IN_HOUSE");
            UUID op2 = Phase33DbTestFixtures.seedOperation(jdbc, sec, "OP2", "IN_HOUSE");
            UUID op3 = Phase33DbTestFixtures.seedOperation(jdbc, sec, "OP3", "IN_HOUSE");
            UUID sc = Phase33DbTestFixtures.seedSc(jdbc, pm, "SC-BP1", "ACTIVE");
            UUID prod = Phase33DbTestFixtures.seedScProduct(jdbc, sc, "P1", 1);
            UUID s1 = Phase33DbTestFixtures.seedStep(jdbc, sc, prod, 1, op1, false, null);
            UUID s2 = Phase33DbTestFixtures.seedStep(jdbc, sc, prod, 2, op2, false, null);
            UUID s3 = Phase33DbTestFixtures.seedStep(jdbc, sc, prod, 3, op3, false, null);
            UUID pc = Phase33DbTestFixtures.seedPiece(jdbc, sc, prod, 1, "IN_PRODUCTION");
            Phase33DbTestFixtures.seedPieceOp(jdbc, sc, pc, s1, 1, "READY");
            UUID po2 = Phase33DbTestFixtures.seedPieceOp(jdbc, sc, pc, s2, 1, "PENDING");
            UUID po3 = Phase33DbTestFixtures.seedPieceOp(jdbc, sc, pc, s3, 1, "PENDING");

            svc.execute(new BypassCommand(List.of(po2), null, null, REASON), "k-bp1", Phase33DbTestFixtures.pmActor(pm));
            assertEquals("BYPASSED", jdbc.queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, po2));
            assertEquals("PENDING", jdbc.queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, po3));
        });
    }

    @Test
    void bypassReadyStepReadiesNextInHouseStep() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p33_bp2", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            OperationBypassService svc = Phase33DbTestFixtures.bypassService(ds, jdbc, Phase33DbTestFixtures.txManager(ds));

            UUID sec = Phase33DbTestFixtures.seedSection(jdbc, "bp2");
            UUID pm = Phase33DbTestFixtures.seedUser(jdbc, sec, "bp2");
            UUID op1 = Phase33DbTestFixtures.seedOperation(jdbc, sec, "OP1", "IN_HOUSE");
            UUID op2 = Phase33DbTestFixtures.seedOperation(jdbc, sec, "OP2", "IN_HOUSE");
            UUID sc = Phase33DbTestFixtures.seedSc(jdbc, pm, "SC-BP2", "ACTIVE");
            UUID prod = Phase33DbTestFixtures.seedScProduct(jdbc, sc, "P2", 1);
            UUID s1 = Phase33DbTestFixtures.seedStep(jdbc, sc, prod, 1, op1, false, null);
            UUID s2 = Phase33DbTestFixtures.seedStep(jdbc, sc, prod, 2, op2, false, null);
            UUID pc = Phase33DbTestFixtures.seedPiece(jdbc, sc, prod, 1, "IN_PRODUCTION");
            UUID po1 = Phase33DbTestFixtures.seedPieceOp(jdbc, sc, pc, s1, 1, "READY");
            UUID po2 = Phase33DbTestFixtures.seedPieceOp(jdbc, sc, pc, s2, 1, "PENDING");

            svc.execute(new BypassCommand(List.of(po1), null, null, REASON), "k-bp2", Phase33DbTestFixtures.pmActor(pm));
            assertEquals("READY", jdbc.queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, po2));
        });
    }

    @Test
    void bypassReadyStepLeavesNextVendorStepPending() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p33_bp3", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            OperationBypassService svc = Phase33DbTestFixtures.bypassService(ds, jdbc, Phase33DbTestFixtures.txManager(ds));

            UUID sec = Phase33DbTestFixtures.seedSection(jdbc, "bp3");
            UUID pm = Phase33DbTestFixtures.seedUser(jdbc, sec, "bp3");
            UUID op1 = Phase33DbTestFixtures.seedOperation(jdbc, sec, "OP1", "IN_HOUSE");
            UUID op2 = Phase33DbTestFixtures.seedOperation(jdbc, sec, "OP2", "VENDOR");
            UUID sc = Phase33DbTestFixtures.seedSc(jdbc, pm, "SC-BP3", "ACTIVE");
            UUID prod = Phase33DbTestFixtures.seedScProduct(jdbc, sc, "P3", 1);
            UUID s1 = Phase33DbTestFixtures.seedStep(jdbc, sc, prod, 1, op1, false, null);
            UUID s2 = Phase33DbTestFixtures.seedStep(jdbc, sc, prod, 2, op2, false, null);
            UUID pc = Phase33DbTestFixtures.seedPiece(jdbc, sc, prod, 1, "IN_PRODUCTION");
            UUID po1 = Phase33DbTestFixtures.seedPieceOp(jdbc, sc, pc, s1, 1, "READY");
            UUID po2 = Phase33DbTestFixtures.seedPieceOp(jdbc, sc, pc, s2, 1, "PENDING");

            svc.execute(new BypassCommand(List.of(po1), null, null, REASON), "k-bp3", Phase33DbTestFixtures.pmActor(pm));
            assertEquals("PENDING", jdbc.queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, po2));
        });
    }

    @Test
    void bypassLastOpenStepCompletesPieceAndMarksDailyPriorityDone() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p33_bp4", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            OperationBypassService svc = Phase33DbTestFixtures.bypassService(ds, jdbc, Phase33DbTestFixtures.txManager(ds));

            UUID sec = Phase33DbTestFixtures.seedSection(jdbc, "bp4");
            UUID pm = Phase33DbTestFixtures.seedUser(jdbc, sec, "bp4");
            UUID op1 = Phase33DbTestFixtures.seedOperation(jdbc, sec, "OP1", "IN_HOUSE");
            UUID sc = Phase33DbTestFixtures.seedSc(jdbc, pm, "SC-BP4", "ACTIVE");
            UUID prod = Phase33DbTestFixtures.seedScProduct(jdbc, sc, "P4", 1);
            UUID s1 = Phase33DbTestFixtures.seedStep(jdbc, sc, prod, 1, op1, false, null);
            UUID pc = Phase33DbTestFixtures.seedPiece(jdbc, sc, prod, 1, "IN_PRODUCTION");
            UUID po1 = Phase33DbTestFixtures.seedPieceOp(jdbc, sc, pc, s1, 1, "READY");
            UUID dpId = UUID.randomUUID();
            jdbc.update(
                    "INSERT INTO daily_priority_entries (id, priority_date, operator_id, sc_id, sc_product_id, snapshot_step_id, operation_id, target_quantity, priority_rank, status, created_by, updated_by) VALUES (?, ?, ?, ?, ?, ?, ?, 1, 1, 'ACTIVE', ?, ?)",
                    dpId, LocalDate.of(2026, 12, 11), pm, sc, prod, s1, op1, pm, pm);

            svc.execute(new BypassCommand(List.of(po1), null, null, REASON), "k-bp4", Phase33DbTestFixtures.pmActor(pm));
            assertEquals("COMPLETED", jdbc.queryForObject("SELECT status FROM pieces WHERE id = ?", String.class, pc));
            assertEquals("DONE", jdbc.queryForObject("SELECT status FROM daily_priority_entries WHERE id = ?", String.class, dpId));
        });
    }

    @Test
    void bypassQcAndExtraStepsThrow422() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p33_bp5", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            OperationBypassService svc = Phase33DbTestFixtures.bypassService(ds, jdbc, Phase33DbTestFixtures.txManager(ds));

            UUID sec = Phase33DbTestFixtures.seedSection(jdbc, "bp5");
            UUID pm = Phase33DbTestFixtures.seedUser(jdbc, sec, "bp5");
            UUID qcOp = Phase33DbTestFixtures.seedOperation(jdbc, sec, "QC1", "QC");
            UUID ihOp = Phase33DbTestFixtures.seedOperation(jdbc, sec, "IH1", "IN_HOUSE");
            UUID sc = Phase33DbTestFixtures.seedSc(jdbc, pm, "SC-BP5", "ACTIVE");
            UUID prod = Phase33DbTestFixtures.seedScProduct(jdbc, sc, "P5", 1);
            UUID pc = Phase33DbTestFixtures.seedPiece(jdbc, sc, prod, 1, "IN_PRODUCTION");
            UUID sQc = Phase33DbTestFixtures.seedStep(jdbc, sc, prod, 1, qcOp, false, null);
            UUID sEx = Phase33DbTestFixtures.seedStep(jdbc, sc, prod, 1, ihOp, true, pc);
            UUID poQc = Phase33DbTestFixtures.seedPieceOp(jdbc, sc, pc, sQc, 1, "READY");
            UUID poEx = Phase33DbTestFixtures.seedPieceOp(jdbc, sc, pc, sEx, 1, "READY");

            assertThrows(BusinessRuleException.class, () ->
                    svc.execute(new BypassCommand(List.of(poQc), null, null, REASON), "k-qc", Phase33DbTestFixtures.pmActor(pm)));
            assertThrows(BusinessRuleException.class, () ->
                    svc.execute(new BypassCommand(List.of(poEx), null, null, REASON), "k-ex", Phase33DbTestFixtures.pmActor(pm)));
        });
    }

    @Test
    void bypassAwaitingMaterialThenUnblockReadiesFirstUnresolvedAndCompletingThrows409() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p33_bp6", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            OperationBypassService svc = Phase33DbTestFixtures.bypassService(ds, jdbc, Phase33DbTestFixtures.txManager(ds));

            UUID sec = Phase33DbTestFixtures.seedSection(jdbc, "bp6");
            UUID pm = Phase33DbTestFixtures.seedUser(jdbc, sec, "bp6");
            UUID op1 = Phase33DbTestFixtures.seedOperation(jdbc, sec, "OP1", "IN_HOUSE");
            UUID op2 = Phase33DbTestFixtures.seedOperation(jdbc, sec, "OP2", "IN_HOUSE");
            UUID sc = Phase33DbTestFixtures.seedSc(jdbc, pm, "SC-BP6", "ACTIVE");
            UUID prod = Phase33DbTestFixtures.seedScProduct(jdbc, sc, "P6", 1);
            UUID s1 = Phase33DbTestFixtures.seedStep(jdbc, sc, prod, 1, op1, false, null);
            UUID s2 = Phase33DbTestFixtures.seedStep(jdbc, sc, prod, 2, op2, false, null);
            UUID pc = Phase33DbTestFixtures.seedPiece(jdbc, sc, prod, 1, "AWAITING_MATERIAL");
            UUID po1 = Phase33DbTestFixtures.seedPieceOp(jdbc, sc, pc, s1, 1, "PENDING");
            UUID po2 = Phase33DbTestFixtures.seedPieceOp(jdbc, sc, pc, s2, 1, "PENDING");

            svc.execute(new BypassCommand(List.of(po1), null, null, REASON), "k-am1", Phase33DbTestFixtures.pmActor(pm));
            new JdbcMaterialGateRepository(Phase33DbTestFixtures.providerOf(jdbc))
                    .readyFirstPendingOperations(sc, List.of(pc));
            assertEquals("READY", jdbc.queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, po2));

            // Completing AWAITING_MATERIAL piece via bypass -> 409
            UUID pc2 = Phase33DbTestFixtures.seedPiece(jdbc, sc, prod, 2, "AWAITING_MATERIAL");
            UUID poSingle = Phase33DbTestFixtures.seedPieceOp(jdbc, sc, pc2, s1, 1, "PENDING");
            assertThrows(ConflictException.class, () ->
                    svc.execute(new BypassCommand(List.of(poSingle), null, null, REASON), "k-am2", Phase33DbTestFixtures.pmActor(pm)));
        });
    }

    @Test
    void bypassReworkPieceThrows409AndMixedBatchRollsBack() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p33_bp7", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            OperationBypassService svc = Phase33DbTestFixtures.bypassService(ds, jdbc, Phase33DbTestFixtures.txManager(ds));

            UUID sec = Phase33DbTestFixtures.seedSection(jdbc, "bp7");
            UUID pm = Phase33DbTestFixtures.seedUser(jdbc, sec, "bp7");
            UUID op1 = Phase33DbTestFixtures.seedOperation(jdbc, sec, "OP1", "IN_HOUSE");
            UUID sc = Phase33DbTestFixtures.seedSc(jdbc, pm, "SC-BP7", "ACTIVE");
            UUID prod = Phase33DbTestFixtures.seedScProduct(jdbc, sc, "P7", 2);
            UUID s1 = Phase33DbTestFixtures.seedStep(jdbc, sc, prod, 1, op1, false, null);
            UUID pcOk = Phase33DbTestFixtures.seedPiece(jdbc, sc, prod, 1, "IN_PRODUCTION");
            UUID pcRew = Phase33DbTestFixtures.seedPiece(jdbc, sc, prod, 2, "IN_PRODUCTION_REWORK");
            UUID poOk = Phase33DbTestFixtures.seedPieceOp(jdbc, sc, pcOk, s1, 1, "PENDING");
            UUID poRew = Phase33DbTestFixtures.seedPieceOp(jdbc, sc, pcRew, s1, 1, "PENDING");

            assertThrows(ConflictException.class, () ->
                    svc.execute(new BypassCommand(List.of(poOk, poRew), null, null, REASON), "k-mix", Phase33DbTestFixtures.pmActor(pm)));
            assertEquals("PENDING", jdbc.queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, poOk));
        });
    }
}
