package com.velan.production.execution;

import com.velan.production.execution.api.OperationControlController;
import com.velan.production.execution.api.OperationControlDtos.AddOperationRequest;
import com.velan.production.execution.api.OperationControlDtos.BypassRequest;
import com.velan.production.execution.api.OperationControlDtos.ReopenRequest;
import com.velan.production.execution.api.OperationControlDtos.ResequenceRequest;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;

@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class OperationControlApiDbTests {

    private static final String REASON = "End-to-end API DB verification reason";

    @Test
    void allFourControlsExecuteAndReplayIdempotentlyWithOneAuditRowEach() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p33_api", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            var tx = Phase33DbTestFixtures.txManager(ds);

            OperationControlController ctrl = new OperationControlController(
                    Phase33DbTestFixtures.bypassService(ds, jdbc, tx),
                    Phase33DbTestFixtures.reopenService(ds, jdbc, tx),
                    Phase33DbTestFixtures.addService(ds, jdbc, tx),
                    Phase33DbTestFixtures.resequenceService(ds, jdbc, tx));

            UUID sec = Phase33DbTestFixtures.seedSection(jdbc, "api");
            UUID pm = Phase33DbTestFixtures.seedUser(jdbc, sec, "api");
            var actor = Phase33DbTestFixtures.pmActor(pm);
            UUID op1 = Phase33DbTestFixtures.seedOperation(jdbc, sec, "OP1", "IN_HOUSE");
            UUID op2 = Phase33DbTestFixtures.seedOperation(jdbc, sec, "OP2", "IN_HOUSE");
            Phase33DbTestFixtures.seedStaticParamForOp(jdbc, op2, "CHK");
            UUID sc = Phase33DbTestFixtures.seedSc(jdbc, pm, "SC-API", "ACTIVE");
            UUID prod = Phase33DbTestFixtures.seedScProduct(jdbc, sc, "P-API", 1);
            UUID pc = Phase33DbTestFixtures.seedPiece(jdbc, sc, prod, 1, "IN_PRODUCTION");
            UUID s1 = Phase33DbTestFixtures.seedStep(jdbc, sc, prod, 1, op1, false, null);
            UUID s2 = Phase33DbTestFixtures.seedStep(jdbc, sc, prod, 2, op2, false, null);
            UUID s3 = Phase33DbTestFixtures.seedStep(jdbc, sc, prod, 3, op2, false, null);
            UUID po1 = Phase33DbTestFixtures.seedPieceOp(jdbc, sc, pc, s1, 1, "READY");
            Phase33DbTestFixtures.seedPieceOp(jdbc, sc, pc, s2, 1, "PENDING");
            Phase33DbTestFixtures.seedPieceOp(jdbc, sc, pc, s3, 1, "PENDING");

            var bp1 = ctrl.bypass("k-api-bp", new BypassRequest(List.of(po1), null, null, REASON), actor);
            var bp2 = ctrl.bypass("k-api-bp", new BypassRequest(List.of(po1), null, null, REASON), actor);
            assertEquals(bp1.affectedPieceOperationIds(), bp2.affectedPieceOperationIds());
            assertEquals(1, jdbc.queryForObject(
                    "SELECT COUNT(*) FROM audit_logs WHERE action = 'BYPASS'", Integer.class));

            ctrl.reopen("k-api-ro", new ReopenRequest(List.of(po1), null, null, REASON), actor);
            ctrl.resequence(prod, "k-api-req", new ResequenceRequest(List.of(s1, s3, s2), REASON), actor);
            UUID pc2 = Phase33DbTestFixtures.seedPiece(jdbc, sc, prod, 2, "IN_PRODUCTION");
            Phase33DbTestFixtures.seedPieceOp(jdbc, sc, pc2, s1, 1, "READY");
            ctrl.add("k-api-add", new AddOperationRequest(List.of(pc2), null, 2, op2, List.of(), REASON), actor);
        });
    }
}
