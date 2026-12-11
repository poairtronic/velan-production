package com.velan.production.execution;

import com.velan.production.execution.internal.application.OperationResequenceService;
import com.velan.production.execution.internal.domain.operationcontrol.ResequenceCommand;
import com.velan.production.order.internal.infrastructure.JdbcMaterialGateRepository;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class OperationResequenceDbTests {

    private static final String REASON = "Reorder operations for machine availability";

    @Test
    void resequenceReordersStepsAndScopedAnchorAndMaterialUnblockReadiesNewFirst() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p33_req1", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            OperationResequenceService svc = Phase33DbTestFixtures.resequenceService(
                    ds, jdbc, Phase33DbTestFixtures.txManager(ds));

            UUID sec = Phase33DbTestFixtures.seedSection(jdbc, "req1");
            UUID pm = Phase33DbTestFixtures.seedUser(jdbc, sec, "req1");
            UUID op1 = Phase33DbTestFixtures.seedOperation(jdbc, sec, "OP1", "IN_HOUSE");
            UUID op2 = Phase33DbTestFixtures.seedOperation(jdbc, sec, "OP2", "IN_HOUSE");
            UUID sc = Phase33DbTestFixtures.seedSc(jdbc, pm, "SC-REQ1", "ACTIVE");
            UUID prod = Phase33DbTestFixtures.seedScProduct(jdbc, sc, "P1", 1);
            UUID pc = Phase33DbTestFixtures.seedPiece(jdbc, sc, prod, 1, "AWAITING_MATERIAL");
            UUID s1 = Phase33DbTestFixtures.seedStep(jdbc, sc, prod, 1, op1, false, null);
            UUID s2 = Phase33DbTestFixtures.seedStep(jdbc, sc, prod, 2, op2, false, null);
            UUID sEx = Phase33DbTestFixtures.seedStep(jdbc, sc, prod, 2, op2, true, pc);
            UUID po1 = Phase33DbTestFixtures.seedPieceOp(jdbc, sc, pc, s1, 1, "PENDING");
            UUID po2 = Phase33DbTestFixtures.seedPieceOp(jdbc, sc, pc, s2, 1, "PENDING");

            svc.execute(new ResequenceCommand(prod, List.of(s2, s1), REASON), "k-req1", Phase33DbTestFixtures.pmActor(pm));

            assertEquals(1, jdbc.queryForObject("SELECT step_order FROM sc_product_template_steps WHERE id = ?", Integer.class, s2));
            assertEquals(2, jdbc.queryForObject("SELECT step_order FROM sc_product_template_steps WHERE id = ?", Integer.class, s1));
            assertEquals(1, jdbc.queryForObject("SELECT step_order FROM sc_product_template_steps WHERE id = ?", Integer.class, sEx));

            new JdbcMaterialGateRepository(Phase33DbTestFixtures.providerOf(jdbc))
                    .readyFirstPendingOperations(sc, List.of(pc));
            assertEquals("READY", jdbc.queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, po2));
            assertEquals("PENDING", jdbc.queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, po1));
        });
    }

    @Test
    void resequenceOnReadyMovedStepThrows409() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p33_req2", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            OperationResequenceService svc = Phase33DbTestFixtures.resequenceService(
                    ds, jdbc, Phase33DbTestFixtures.txManager(ds));

            UUID sec = Phase33DbTestFixtures.seedSection(jdbc, "req2");
            UUID pm = Phase33DbTestFixtures.seedUser(jdbc, sec, "req2");
            UUID op1 = Phase33DbTestFixtures.seedOperation(jdbc, sec, "OP1", "IN_HOUSE");
            UUID op2 = Phase33DbTestFixtures.seedOperation(jdbc, sec, "OP2", "IN_HOUSE");
            UUID sc = Phase33DbTestFixtures.seedSc(jdbc, pm, "SC-REQ2", "ACTIVE");
            UUID prod = Phase33DbTestFixtures.seedScProduct(jdbc, sc, "P2", 1);
            UUID pc = Phase33DbTestFixtures.seedPiece(jdbc, sc, prod, 1, "IN_PRODUCTION");
            UUID s1 = Phase33DbTestFixtures.seedStep(jdbc, sc, prod, 1, op1, false, null);
            UUID s2 = Phase33DbTestFixtures.seedStep(jdbc, sc, prod, 2, op2, false, null);
            Phase33DbTestFixtures.seedPieceOp(jdbc, sc, pc, s1, 1, "READY");
            Phase33DbTestFixtures.seedPieceOp(jdbc, sc, pc, s2, 1, "PENDING");

            assertThrows(ConflictException.class, () ->
                    svc.execute(new ResequenceCommand(prod, List.of(s2, s1), REASON), "k-req2", Phase33DbTestFixtures.pmActor(pm)));
        });
    }
}
