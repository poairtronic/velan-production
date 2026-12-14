package com.velan.production.vendor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.velan.production.execution.internal.domain.operationcontrol.AddOperationCommand;
import com.velan.production.execution.internal.domain.operationcontrol.BypassCommand;
import com.velan.production.execution.internal.domain.operationcontrol.ResequenceCommand;
import com.velan.production.execution.internal.infrastructure.JdbcOperationControlRepository;
import com.velan.production.quality.api.OpenQcPieceOperationsRequest;
import com.velan.production.quality.internal.infrastructure.JdbcQcExecutionRepository;
import com.velan.production.quality.internal.infrastructure.QcPieceOperationProgressionAdapter;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.vendor.internal.domain.CreateDcCommand;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class VendorDcGuardsDbTests {

    private static final String REASON = "Phase 34.6 DB guard verification reason";

    @Test
    void bypassVendorWithinCapacitySucceeds() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p34_g1", (conn, schema) -> {
            var ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            var f = seedGuardFixture(jdbc, 2, 1);

            var res = opControlRepo(jdbc).bypassWithContext(
                    new BypassCommand(List.of(f.vOps.get(0)), null, null, REASON), f.pm, Phase34DbTestFixtures.NOW);
            assertEquals(1, res.result().affectedPieceOperationIds().size());
        });
    }

    @Test
    void bypassVendorOverCapacityThrows409() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p34_g2", (conn, schema) -> {
            var ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            var f = seedGuardFixture(jdbc, 2, 2);

            assertThrows(ConflictException.class, () -> opControlRepo(jdbc).bypassWithContext(
                    new BypassCommand(List.of(f.vOps.get(0)), null, null, REASON), f.pm, Phase34DbTestFixtures.NOW));
        });
    }

    @Test
    void addBeforeVendorStepWithOutstandingThrows409() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p34_g3", (conn, schema) -> {
            var ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            var f = seedGuardFixture(jdbc, 2, 1);

            assertThrows(ConflictException.class, () -> opControlRepo(jdbc).addOperationWithContext(
                    new AddOperationCommand(null, f.prod, 1, f.inHouseOp, List.of(), REASON),
                    f.pm, Phase34DbTestFixtures.NOW));
        });
    }

    @Test
    void addAfterVendorStepWithOutstandingSucceeds() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p34_g4", (conn, schema) -> {
            var ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            var f = seedGuardFixture(jdbc, 2, 1);

            var res = opControlRepo(jdbc).addOperationWithContext(
                    new AddOperationCommand(null, f.prod, 3, f.inHouseOp, List.of(), REASON),
                    f.pm, Phase34DbTestFixtures.NOW);
            assertEquals(2, res.result().affectedPieceIds().size());
        });
    }

    @Test
    void resequenceMovingVendorStepWithOutstandingThrows409() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p34_g5", (conn, schema) -> {
            var ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            var f = seedGuardFixture(jdbc, 2, 1);

            assertThrows(ConflictException.class, () -> opControlRepo(jdbc).resequenceWithContext(
                    new ResequenceCommand(f.prod, List.of(f.inHouseStep, f.vendorStep), REASON),
                    f.pm, Phase34DbTestFixtures.NOW));
        });
    }

    @Test
    void untrackedFallbackWithinAndOverCapacity() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p34_g6", (conn, schema) -> {
            var ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            var tx = Phase34DbTestFixtures.txManager(ds);
            var f = seedGuardFixture(jdbc, 2, 1);
            var qcSvc = Phase34DbTestFixtures.qcExecutionService(jdbc, tx);

            // Within capacity (2 eligible - 1 = 1 >= 1 outstanding): succeeds
            var openOk = qcSvc.open(
                    new OpenQcPieceOperationsRequest(f.prod, f.vendorStep, List.of(f.vOps.get(0))),
                    "idem-g6-ok", Phase34DbTestFixtures.qcActor(f.pm));
            assertEquals(1, openOk.openedCount());

            // Over capacity (1 eligible - 1 = 0 < 1 outstanding): throws 409
            assertThrows(ConflictException.class, () -> qcSvc.open(
                    new OpenQcPieceOperationsRequest(f.prod, f.vendorStep, List.of(f.vOps.get(1))),
                    "idem-g6-409", Phase34DbTestFixtures.qcActor(f.pm)));
        });
    }

    private JdbcOperationControlRepository opControlRepo(JdbcTemplate jdbc) {
        return new JdbcOperationControlRepository(
                jdbc,
                new QcPieceOperationProgressionAdapter(new JdbcQcExecutionRepository(Phase34DbTestFixtures.providerOf(jdbc))),
                JsonMapper.builder().build());
    }

    private record GuardFixture(
            UUID pm, UUID prod, UUID vendorStep, UUID inHouseStep, UUID inHouseOp, List<UUID> vOps) {
    }

    private GuardFixture seedGuardFixture(JdbcTemplate jdbc, int pieces, int dcQty) {
        UUID sec = Phase34DbTestFixtures.seedSection(jdbc, "g");
        UUID pm = Phase34DbTestFixtures.seedUser(jdbc, sec, "g");
        var auth = new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                Phase34DbTestFixtures.pmActor(pm), null,
                java.util.List.of(
                        new org.springframework.security.core.authority.SimpleGrantedAuthority("VENDOR_DC_MANAGE"),
                        new org.springframework.security.core.authority.SimpleGrantedAuthority("VENDOR_TRACKING_VIEW")));
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(auth);
        UUID vOp = Phase34DbTestFixtures.seedOperation(jdbc, sec, "VOP", "VENDOR");
        UUID ihOp = Phase34DbTestFixtures.seedOperation(jdbc, sec, "IHOP", "IN_HOUSE");
        UUID param = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO parameters (id, code, name, kind, data_type, is_optional, expected_bool) VALUES (?, 'CHK', 'Check', 'STATIC', 'YES_NO', FALSE, TRUE)",
                param);
        jdbc.update(
                "INSERT INTO operation_parameters (id, operation_id, parameter_id, position) VALUES (?, ?, ?, 1)",
                UUID.randomUUID(), ihOp, param);
        UUID vendor = Phase34DbTestFixtures.seedVendor(jdbc, "V1", "Acme", true);
        UUID sc = Phase34DbTestFixtures.seedSc(jdbc, pm, "SC-G-" + UUID.randomUUID().toString().substring(0, 4), "ACTIVE");
        UUID prod = Phase34DbTestFixtures.seedScProduct(jdbc, sc, "Shaft", pieces);
        UUID s1 = Phase34DbTestFixtures.seedStep(jdbc, sc, prod, 1, vOp, null);
        UUID s2 = Phase34DbTestFixtures.seedStep(jdbc, sc, prod, 2, ihOp, null);
        List<UUID> vOps = new java.util.ArrayList<>(pieces);
        for (int i = 1; i <= pieces; i++) {
            UUID pc = Phase34DbTestFixtures.seedPiece(jdbc, sc, prod, i, "IN_PRODUCTION");
            vOps.add(Phase34DbTestFixtures.seedPieceOp(jdbc, sc, pc, s1, 1, "PENDING"));
            Phase34DbTestFixtures.seedPieceOp(jdbc, sc, pc, s2, 1, "PENDING");
        }
        Phase34DbTestFixtures.vendorDcService(jdbc, false).create(
                new CreateDcCommand(sc, prod, s1, vendor, "DC-G-" + UUID.randomUUID().toString().substring(0, 4), dcQty),
                Phase34DbTestFixtures.pmActor(pm));
        return new GuardFixture(pm, prod, s1, s2, ihOp, vOps);
    }
}
