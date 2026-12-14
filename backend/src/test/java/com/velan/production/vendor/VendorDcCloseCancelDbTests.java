package com.velan.production.vendor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.velan.production.order.internal.infrastructure.JdbcOrderRepository;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.vendor.api.domain.VendorDcStatus;
import com.velan.production.vendor.internal.domain.CreateDcCommand;
import com.velan.production.vendor.internal.domain.InwardCommand;
import com.velan.production.vendor.internal.domain.ShortCloseCommand;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;

@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class VendorDcCloseCancelDbTests {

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
    void shortCloseFromOpenAndPartialSucceeds() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p34_cl1", (conn, schema) -> {
            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            UUID sec = Phase34DbTestFixtures.seedSection(jdbc, "cl1");
            UUID pm = Phase34DbTestFixtures.seedUser(jdbc, sec, "cl1");
            UUID vOp = Phase34DbTestFixtures.seedOperation(jdbc, sec, "VOP", "VENDOR");
            UUID vendor = Phase34DbTestFixtures.seedVendor(jdbc, "V1", "Acme", true);
            UUID sc = Phase34DbTestFixtures.seedSc(jdbc, pm, "SC-CL1", "ACTIVE");
            UUID prod = Phase34DbTestFixtures.seedScProduct(jdbc, sc, "Shaft", 4);
            UUID step = Phase34DbTestFixtures.seedStep(jdbc, sc, prod, 1, vOp, null);
            List<UUID> pieces = new java.util.ArrayList<>();
            for (int i = 1; i <= 4; i++) {
                UUID pc = Phase34DbTestFixtures.seedPiece(jdbc, sc, prod, i, "IN_PRODUCTION");
                pieces.add(pc);
                Phase34DbTestFixtures.seedPieceOp(jdbc, sc, pc, step, 1, "PENDING");
            }
            var dcSvc = Phase34DbTestFixtures.vendorDcService(jdbc, false);
            var dc1 = dcSvc.create(new CreateDcCommand(sc, prod, step, vendor, "DC-CL-1", 2), Phase34DbTestFixtures.pmActor(pm));
            var dc2 = dcSvc.create(new CreateDcCommand(sc, prod, step, vendor, "DC-CL-2", 2), Phase34DbTestFixtures.pmActor(pm));

            Phase34DbTestFixtures.vendorReturnTagService(jdbc)
                    .inward(new InwardCommand(dc2.id(), 1, List.of(pieces.get(0))), Phase34DbTestFixtures.qcActor(pm));

            var c1 = dcSvc.shortClose(new ShortCloseCommand(dc1.id(), "Vendor closed short due to capacity"), Phase34DbTestFixtures.pmActor(pm));
            var c2 = dcSvc.shortClose(new ShortCloseCommand(dc2.id(), "Vendor closed short after partial"), Phase34DbTestFixtures.pmActor(pm));
            assertEquals(VendorDcStatus.SHORT_CLOSED, c1.status());
            assertEquals(VendorDcStatus.SHORT_CLOSED, c2.status());
        });
    }

    @Test
    void shortCloseFromReceivedThrows409() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p34_cl2", (conn, schema) -> {
            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            UUID sec = Phase34DbTestFixtures.seedSection(jdbc, "cl2");
            UUID pm = Phase34DbTestFixtures.seedUser(jdbc, sec, "cl2");
            UUID vOp = Phase34DbTestFixtures.seedOperation(jdbc, sec, "VOP", "VENDOR");
            UUID vendor = Phase34DbTestFixtures.seedVendor(jdbc, "V1", "Acme", true);
            UUID sc = Phase34DbTestFixtures.seedSc(jdbc, pm, "SC-CL2", "ACTIVE");
            UUID prod = Phase34DbTestFixtures.seedScProduct(jdbc, sc, "Shaft", 1);
            UUID step = Phase34DbTestFixtures.seedStep(jdbc, sc, prod, 1, vOp, null);
            UUID pc = Phase34DbTestFixtures.seedPiece(jdbc, sc, prod, 1, "IN_PRODUCTION");
            Phase34DbTestFixtures.seedPieceOp(jdbc, sc, pc, step, 1, "PENDING");

            var dcSvc = Phase34DbTestFixtures.vendorDcService(jdbc, false);
            var dc = dcSvc.create(new CreateDcCommand(sc, prod, step, vendor, "DC-CL-3", 1), Phase34DbTestFixtures.pmActor(pm));
            Phase34DbTestFixtures.vendorReturnTagService(jdbc)
                    .inward(new InwardCommand(dc.id(), 1, List.of(pc)), Phase34DbTestFixtures.qcActor(pm));

            assertThrows(ConflictException.class, () ->
                    dcSvc.shortClose(new ShortCloseCommand(dc.id(), "Already fully received"), Phase34DbTestFixtures.pmActor(pm)));
        });
    }

    @Test
    void scCancelCancelsOpenDcsAndLeavesClosedDcsUntouched() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p34_cl3", (conn, schema) -> {
            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            UUID sec = Phase34DbTestFixtures.seedSection(jdbc, "cl3");
            UUID pm = Phase34DbTestFixtures.seedUser(jdbc, sec, "cl3");
            UUID vOp = Phase34DbTestFixtures.seedOperation(jdbc, sec, "VOP", "VENDOR");
            UUID vendor = Phase34DbTestFixtures.seedVendor(jdbc, "V1", "Acme", true);
            UUID sc = Phase34DbTestFixtures.seedSc(jdbc, pm, "SC-CL3", "ACTIVE");
            UUID prod = Phase34DbTestFixtures.seedScProduct(jdbc, sc, "Shaft", 2);
            UUID step = Phase34DbTestFixtures.seedStep(jdbc, sc, prod, 1, vOp, null);
            UUID pc1 = Phase34DbTestFixtures.seedPiece(jdbc, sc, prod, 1, "IN_PRODUCTION");
            UUID pc2 = Phase34DbTestFixtures.seedPiece(jdbc, sc, prod, 2, "IN_PRODUCTION");
            Phase34DbTestFixtures.seedPieceOp(jdbc, sc, pc1, step, 1, "PENDING");
            Phase34DbTestFixtures.seedPieceOp(jdbc, sc, pc2, step, 1, "PENDING");

            var dcSvc = Phase34DbTestFixtures.vendorDcService(jdbc, false);
            var openDc = dcSvc.create(new CreateDcCommand(sc, prod, step, vendor, "DC-OPEN", 1), Phase34DbTestFixtures.pmActor(pm));
            var recDc = dcSvc.create(new CreateDcCommand(sc, prod, step, vendor, "DC-REC", 1), Phase34DbTestFixtures.pmActor(pm));
            Phase34DbTestFixtures.vendorReturnTagService(jdbc)
                    .inward(new InwardCommand(recDc.id(), 1, List.of(pc1)), Phase34DbTestFixtures.qcActor(pm));

            new JdbcOrderRepository(Phase34DbTestFixtures.providerOf(jdbc))
                    .cascadeCancelPiecesAndOperations(sc, pm, Phase34DbTestFixtures.NOW, "SC cancelled by customer");

            assertEquals("CANCELLED", jdbc.queryForObject(
                    "SELECT status FROM vendor_dc_trackers WHERE id = ?", String.class, openDc.id()));
            assertEquals("RECEIVED", jdbc.queryForObject(
                    "SELECT status FROM vendor_dc_trackers WHERE id = ?", String.class, recDc.id()));
        });
    }
}
