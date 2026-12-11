package com.velan.production.execution;

import com.velan.production.engineering.internal.infrastructure.JdbcTemplateApplyRepository;
import com.velan.production.execution.internal.domain.operationcontrol.AddOperationCommand;
import com.velan.production.execution.internal.domain.operationcontrol.ResequenceCommand;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class TemplateApplyQ33DbTests {

    private static final String REASON = "PM operation control audit marker test";

    @Test
    void q33MarkerDetectsAddAndResequenceEvenWhenPiecesAreTerminal() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p33_q19", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            var tx = Phase33DbTestFixtures.txManager(ds);
            var applyRepo = new JdbcTemplateApplyRepository(Phase33DbTestFixtures.providerOf(jdbc));

            UUID sec = Phase33DbTestFixtures.seedSection(jdbc, "q19");
            UUID pm = Phase33DbTestFixtures.seedUser(jdbc, sec, "q19");
            UUID op1 = Phase33DbTestFixtures.seedOperation(jdbc, sec, "OP1", "IN_HOUSE");
            UUID op2 = Phase33DbTestFixtures.seedOperation(jdbc, sec, "OP2", "IN_HOUSE");
            Phase33DbTestFixtures.seedStaticParamForOp(jdbc, op2, "CHK");
            UUID sc = Phase33DbTestFixtures.seedSc(jdbc, pm, "SC-Q19", "ACTIVE");
            UUID prodAdd = Phase33DbTestFixtures.seedScProduct(jdbc, sc, "P-ADD", 1);
            UUID prodReq = Phase33DbTestFixtures.seedScProduct(jdbc, sc, "P-REQ", 1);
            UUID prodClean = Phase33DbTestFixtures.seedScProduct(jdbc, sc, "P-CLEAN", 1);

            UUID pc1 = Phase33DbTestFixtures.seedPiece(jdbc, sc, prodAdd, 1, "IN_PRODUCTION");
            UUID s1 = Phase33DbTestFixtures.seedStep(jdbc, sc, prodAdd, 1, op1, false, null);
            Phase33DbTestFixtures.seedPieceOp(jdbc, sc, pc1, s1, 1, "READY");

            UUID pc2 = Phase33DbTestFixtures.seedPiece(jdbc, sc, prodReq, 1, "AWAITING_MATERIAL");
            UUID rs1 = Phase33DbTestFixtures.seedStep(jdbc, sc, prodReq, 1, op1, false, null);
            UUID rs2 = Phase33DbTestFixtures.seedStep(jdbc, sc, prodReq, 2, op2, false, null);
            Phase33DbTestFixtures.seedPieceOp(jdbc, sc, pc2, rs1, 1, "PENDING");
            Phase33DbTestFixtures.seedPieceOp(jdbc, sc, pc2, rs2, 1, "PENDING");

            Phase33DbTestFixtures.addService(ds, jdbc, tx).execute(
                    new AddOperationCommand(List.of(pc1), null, 1, op2, List.of(), REASON),
                    "k-q19-add", Phase33DbTestFixtures.pmActor(pm));
            Phase33DbTestFixtures.resequenceService(ds, jdbc, tx).execute(
                    new ResequenceCommand(prodReq, List.of(rs2, rs1), REASON),
                    "k-q19-req", Phase33DbTestFixtures.pmActor(pm));

            // Even if pieces later become COMPLETED, audit_logs marker still blocks re-apply
            jdbc.update("UPDATE pieces SET status = 'COMPLETED' WHERE id = ?", pc1);

            assertTrue(applyRepo.hasPhase33OperationControls(prodAdd));
            assertTrue(applyRepo.hasPhase33OperationControls(prodReq));
            assertFalse(applyRepo.hasPhase33OperationControls(prodClean));
        });
    }
}
