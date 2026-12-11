package com.velan.production.execution;

import com.velan.production.execution.internal.application.OperationAddService;
import com.velan.production.execution.internal.domain.operationcontrol.AddOperationCommand;
import com.velan.production.execution.internal.domain.operationcontrol.DynamicParameterLimit;
import com.velan.production.execution.internal.infrastructure.JdbcWorklistRepository;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class OperationAddDbTests {

    private static final String REASON = "Add extra inspection step before grinding";

    @Test
    void addPieceScopeBeforeReadyRevertsReadyPersistsParamsAndAppearsOnWorklist() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p33_add1", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            OperationAddService svc = Phase33DbTestFixtures.addService(ds, jdbc, Phase33DbTestFixtures.txManager(ds));

            UUID sec = Phase33DbTestFixtures.seedSection(jdbc, "add1");
            UUID pm = Phase33DbTestFixtures.seedUser(jdbc, sec, "add1");
            UUID op1 = Phase33DbTestFixtures.seedOperation(jdbc, sec, "OP1", "IN_HOUSE");
            UUID opAdd = Phase33DbTestFixtures.seedOperation(jdbc, sec, "OPADD", "IN_HOUSE");
            UUID dynParam = Phase33DbTestFixtures.seedDynamicParamForOp(jdbc, opAdd, "BORE_DIA");

            UUID sc = Phase33DbTestFixtures.seedSc(jdbc, pm, "SC-ADD1", "ACTIVE");
            UUID prod = Phase33DbTestFixtures.seedScProduct(jdbc, sc, "P1", 1);
            UUID s1 = Phase33DbTestFixtures.seedStep(jdbc, sc, prod, 1, op1, false, null);
            UUID pc = Phase33DbTestFixtures.seedPiece(jdbc, sc, prod, 1, "IN_PRODUCTION");
            UUID po1 = Phase33DbTestFixtures.seedPieceOp(jdbc, sc, pc, s1, 1, "READY");

            var res = svc.execute(
                    new AddOperationCommand(
                            List.of(pc),
                            null,
                            1,
                            opAdd,
                            List.of(new DynamicParameterLimit(
                                    dynParam, BigDecimal.ONE, BigDecimal.TEN, BigDecimal.valueOf(5))),
                            REASON),
                    "k-add1",
                    Phase33DbTestFixtures.pmActor(pm));

            UUID newStepId = res.createdStepIds().getFirst();
            UUID newPoId = res.affectedPieceOperationIds().getFirst();
            assertEquals("PENDING", jdbc.queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, po1));
            assertEquals("READY", jdbc.queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, newPoId));
            assertEquals(1, jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sc_product_step_parameters WHERE snapshot_step_id = ?", Integer.class, newStepId));
            assertEquals(1, jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sc_product_dynamic_values WHERE snapshot_step_id = ?", Integer.class, newStepId));

            jdbc.update(
                    "INSERT INTO daily_priority_entries (id, priority_date, operator_id, sc_id, sc_product_id, snapshot_step_id, operation_id, target_quantity, priority_order, status, created_by, updated_by) VALUES (?, ?, ?, ?, ?, ?, ?, 1, 1, 'ACTIVE', ?, ?)",
                    UUID.randomUUID(), LocalDate.of(2026, 12, 11), pm, sc, prod, newStepId, opAdd, pm, pm);
            var worklist = new JdbcWorklistRepository(Phase33DbTestFixtures.providerOf(jdbc))
                    .findOperatorEntrySummaries(LocalDate.of(2026, 12, 11), pm);
            assertTrue(worklist.stream().anyMatch(w -> w.snapshotStepId().equals(newStepId) && w.readyCount() == 1));
        });
    }

    @Test
    void addProductScopeShiftsAllStepsIncludingScopedAndExtra() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p33_add2", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            OperationAddService svc = Phase33DbTestFixtures.addService(ds, jdbc, Phase33DbTestFixtures.txManager(ds));

            UUID sec = Phase33DbTestFixtures.seedSection(jdbc, "add2");
            UUID pm = Phase33DbTestFixtures.seedUser(jdbc, sec, "add2");
            UUID op1 = Phase33DbTestFixtures.seedOperation(jdbc, sec, "OP1", "IN_HOUSE");
            UUID op2 = Phase33DbTestFixtures.seedOperation(jdbc, sec, "OP2", "IN_HOUSE");
            UUID opAdd = Phase33DbTestFixtures.seedOperation(jdbc, sec, "OPADD", "QC");
            Phase33DbTestFixtures.seedStaticParamForOp(jdbc, opAdd, "VIS");

            UUID sc = Phase33DbTestFixtures.seedSc(jdbc, pm, "SC-ADD2", "ACTIVE");
            UUID prod = Phase33DbTestFixtures.seedScProduct(jdbc, sc, "P2", 1);
            UUID pc = Phase33DbTestFixtures.seedPiece(jdbc, sc, prod, 1, "IN_PRODUCTION");
            UUID s1 = Phase33DbTestFixtures.seedStep(jdbc, sc, prod, 1, op1, false, null);
            UUID s2 = Phase33DbTestFixtures.seedStep(jdbc, sc, prod, 2, op2, false, null);
            UUID sEx = Phase33DbTestFixtures.seedStep(jdbc, sc, prod, 2, op2, true, pc);
            Phase33DbTestFixtures.seedPieceOp(jdbc, sc, pc, s1, 1, "READY");
            Phase33DbTestFixtures.seedPieceOp(jdbc, sc, pc, s2, 1, "PENDING");

            svc.execute(
                    new AddOperationCommand(null, prod, 2, opAdd, List.of(), REASON),
                    "k-add2",
                    Phase33DbTestFixtures.pmActor(pm));

            assertEquals(3, jdbc.queryForObject("SELECT step_order FROM sc_product_template_steps WHERE id = ?", Integer.class, s2));
            assertEquals(3, jdbc.queryForObject("SELECT step_order FROM sc_product_template_steps WHERE id = ?", Integer.class, sEx));
        });
    }
}
