package com.velan.production.vendor;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.velan.production.quality.api.OpenQcPieceOperationsRequest;
import com.velan.production.quality.api.SubmitQcPieceOperationsRequest;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.vendor.api.VendorDcDtos.CreateVendorDcRequest;
import com.velan.production.vendor.api.VendorDcDtos.InwardVendorDcRequest;
import com.velan.production.vendor.api.domain.VendorDcStatus;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;

@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class VendorDcApiDbTests {

    @org.junit.jupiter.api.BeforeEach
    void setUpAuth() {
        var auth = new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                Phase34DbTestFixtures.pmActor(UUID.randomUUID()), null, java.util.List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("VENDOR_DC_MANAGE")));
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(auth);
    }

    @org.junit.jupiter.api.AfterEach
    void tearDownAuth() {
        org.springframework.security.core.context.SecurityContextHolder.clearContext();
    }

    @Test
    void httpCreateInwardAndQcPassEndToEnd() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p34_api1", (conn, schema) -> {
            var ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            var tx = Phase34DbTestFixtures.txManager(ds);
            var ctrl = Phase34DbTestFixtures.vendorDcController(jdbc);
            var qcSvc = Phase34DbTestFixtures.qcExecutionService(jdbc, tx);

            UUID sec = Phase34DbTestFixtures.seedSection(jdbc, "api1");
            UUID pm = Phase34DbTestFixtures.seedUser(jdbc, sec, "apipm");
            UUID qc = Phase34DbTestFixtures.seedUser(jdbc, sec, "apiqc");
            UUID vOp = Phase34DbTestFixtures.seedOperation(jdbc, sec, "VOP", "VENDOR");
            UUID vendor = Phase34DbTestFixtures.seedVendor(jdbc, "V1", "Acme", true);
            UUID sc = Phase34DbTestFixtures.seedSc(jdbc, pm, "SC-API-1", "ACTIVE");
            UUID prod = Phase34DbTestFixtures.seedScProduct(jdbc, sc, "Shaft", 1);
            UUID step = Phase34DbTestFixtures.seedStep(jdbc, sc, prod, 1, vOp, null);
            UUID pc = Phase34DbTestFixtures.seedPiece(jdbc, sc, prod, 1, "IN_PRODUCTION");
            UUID opId = Phase34DbTestFixtures.seedPieceOp(jdbc, sc, pc, step, 1, "PENDING");

            var dc = ctrl.create("k-cr", new CreateVendorDcRequest(sc, prod, step, vendor, "DC-E2E-1", 1),
                    Phase34DbTestFixtures.pmActor(pm));
            var inw = ctrl.inward(dc.id(), "k-inw", new InwardVendorDcRequest(List.of(pc)),
                    Phase34DbTestFixtures.qcActor(qc));
            assertEquals(VendorDcStatus.RECEIVED, inw.status());

            qcSvc.open(new OpenQcPieceOperationsRequest(prod, step, List.of(opId)), "k-qco",
                    Phase34DbTestFixtures.qcActor(qc));
            var sub = qcSvc.submit(
                    new SubmitQcPieceOperationsRequest(prod, step,
                            List.of(new SubmitQcPieceOperationsRequest.SubmitRowRef(opId, 3L))),
                    "k-qcs", Phase34DbTestFixtures.qcActor(qc));
            assertEquals(1, sub.submittedCount());
        });
    }

    @Test
    void idempotentReplayWritesOnce() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p34_api2", (conn, schema) -> {
            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            var ctrl = Phase34DbTestFixtures.vendorDcController(jdbc);

            UUID sec = Phase34DbTestFixtures.seedSection(jdbc, "api2");
            UUID pm = Phase34DbTestFixtures.seedUser(jdbc, sec, "apipm2");
            UUID vOp = Phase34DbTestFixtures.seedOperation(jdbc, sec, "VOP", "VENDOR");
            UUID vendor = Phase34DbTestFixtures.seedVendor(jdbc, "V1", "Acme", true);
            UUID sc = Phase34DbTestFixtures.seedSc(jdbc, pm, "SC-API-2", "ACTIVE");
            UUID prod = Phase34DbTestFixtures.seedScProduct(jdbc, sc, "Shaft", 2);
            UUID step = Phase34DbTestFixtures.seedStep(jdbc, sc, prod, 1, vOp, null);
            UUID pc = Phase34DbTestFixtures.seedPiece(jdbc, sc, prod, 1, "IN_PRODUCTION");
            Phase34DbTestFixtures.seedPieceOp(jdbc, sc, pc, step, 1, "PENDING");

            var req = new CreateVendorDcRequest(sc, prod, step, vendor, "DC-IDEM-1", 1);
            var r1 = ctrl.create("k-idem-1", req, Phase34DbTestFixtures.pmActor(pm));
            var r2 = ctrl.create("k-idem-1", req, Phase34DbTestFixtures.pmActor(pm));
            assertEquals(r1.id(), r2.id());
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM vendor_dc_trackers", Integer.class));
        });
    }
}
