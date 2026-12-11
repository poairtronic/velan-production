package com.velan.production.execution;

import com.velan.production.execution.internal.application.OperationReopenService;
import com.velan.production.execution.internal.domain.operationcontrol.ReopenCommand;
import com.velan.production.shared.error.BusinessRuleException;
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
class OperationReopenDbTests {

    private static final String REASON = "Reopen operation for re-inspection";

    @Test
    void reopenPassedLatestSupersedesInsertsAttempt2AndRevertsNextReadyToPending() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p33_ro1", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            OperationReopenService svc = Phase33DbTestFixtures.reopenService(ds, jdbc, Phase33DbTestFixtures.txManager(ds));

            UUID sec = Phase33DbTestFixtures.seedSection(jdbc, "ro1");
            UUID pm = Phase33DbTestFixtures.seedUser(jdbc, sec, "ro1");
            UUID op1 = Phase33DbTestFixtures.seedOperation(jdbc, sec, "OP1", "IN_HOUSE");
            UUID op2 = Phase33DbTestFixtures.seedOperation(jdbc, sec, "OP2", "IN_HOUSE");
            UUID sc = Phase33DbTestFixtures.seedSc(jdbc, pm, "SC-RO1", "ACTIVE");
            UUID prod = Phase33DbTestFixtures.seedScProduct(jdbc, sc, "P1", 1);
            UUID s1 = Phase33DbTestFixtures.seedStep(jdbc, sc, prod, 1, op1, false, null);
            UUID s2 = Phase33DbTestFixtures.seedStep(jdbc, sc, prod, 2, op2, false, null);
            UUID pc = Phase33DbTestFixtures.seedPiece(jdbc, sc, prod, 1, "IN_PRODUCTION");
            UUID po1 = Phase33DbTestFixtures.seedPieceOp(jdbc, sc, pc, s1, 1, "PASSED");
            UUID po2 = Phase33DbTestFixtures.seedPieceOp(jdbc, sc, pc, s2, 1, "READY");

            var res = svc.execute(new ReopenCommand(List.of(po1), null, null, REASON), "k-ro1", Phase33DbTestFixtures.pmActor(pm));
            UUID newPoId = res.affectedPieceOperationIds().getFirst();

            assertEquals("SUPERSEDED", jdbc.queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, po1));
            assertEquals("READY", jdbc.queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, newPoId));
            assertEquals(2, jdbc.queryForObject("SELECT attempt_no FROM piece_operations WHERE id = ?", Integer.class, newPoId));
            assertEquals("PENDING", jdbc.queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, po2));
        });
    }

    @Test
    void reopenNotLatestThrows409AndVendorThrows422() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p33_ro2", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            OperationReopenService svc = Phase33DbTestFixtures.reopenService(ds, jdbc, Phase33DbTestFixtures.txManager(ds));

            UUID sec = Phase33DbTestFixtures.seedSection(jdbc, "ro2");
            UUID pm = Phase33DbTestFixtures.seedUser(jdbc, sec, "ro2");
            UUID op1 = Phase33DbTestFixtures.seedOperation(jdbc, sec, "OP1", "IN_HOUSE");
            UUID op2 = Phase33DbTestFixtures.seedOperation(jdbc, sec, "OP2", "IN_HOUSE");
            UUID opV = Phase33DbTestFixtures.seedOperation(jdbc, sec, "OPV", "VENDOR");
            UUID sc = Phase33DbTestFixtures.seedSc(jdbc, pm, "SC-RO2", "ACTIVE");
            UUID prod = Phase33DbTestFixtures.seedScProduct(jdbc, sc, "P2", 2);
            UUID s1 = Phase33DbTestFixtures.seedStep(jdbc, sc, prod, 1, op1, false, null);
            UUID s2 = Phase33DbTestFixtures.seedStep(jdbc, sc, prod, 2, op2, false, null);
            UUID sV = Phase33DbTestFixtures.seedStep(jdbc, sc, prod, 3, opV, false, null);

            UUID pc1 = Phase33DbTestFixtures.seedPiece(jdbc, sc, prod, 1, "IN_PRODUCTION");
            UUID po1 = Phase33DbTestFixtures.seedPieceOp(jdbc, sc, pc1, s1, 1, "PASSED");
            Phase33DbTestFixtures.seedPieceOp(jdbc, sc, pc1, s2, 1, "OPENED");
            assertThrows(ConflictException.class, () ->
                    svc.execute(new ReopenCommand(List.of(po1), null, null, REASON), "k-notlat", Phase33DbTestFixtures.pmActor(pm)));

            UUID pc2 = Phase33DbTestFixtures.seedPiece(jdbc, sc, prod, 2, "IN_PRODUCTION");
            UUID poV = Phase33DbTestFixtures.seedPieceOp(jdbc, sc, pc2, sV, 1, "PASSED");
            assertThrows(BusinessRuleException.class, () ->
                    svc.execute(new ReopenCommand(List.of(poV), null, null, REASON), "k-vend", Phase33DbTestFixtures.pmActor(pm)));
        });
    }
}
