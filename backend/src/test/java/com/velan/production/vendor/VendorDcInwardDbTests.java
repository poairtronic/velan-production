package com.velan.production.vendor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.vendor.api.domain.VendorDcStatus;
import com.velan.production.vendor.internal.domain.CreateDcCommand;
import com.velan.production.vendor.internal.domain.InwardCommand;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;

@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class VendorDcInwardDbTests {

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
    void inwardPartialTransitionsToPartial() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p34_in1", (conn, schema) -> {
            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            var f = seedInwardFixture(jdbc, 3);
            var tagSvc = Phase34DbTestFixtures.vendorReturnTagService(jdbc);

            var res = tagSvc.inward(new InwardCommand(f.dcId, 1, List.of(f.pieces.get(0))), f.qc);
            assertEquals(VendorDcStatus.PARTIAL, res.status());
            assertEquals(1, res.quantityReceived());
        });
    }

    @Test
    void inwardCompletingPartialTransitionsToReceived() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p34_in2", (conn, schema) -> {
            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            var f = seedInwardFixture(jdbc, 3);
            var tagSvc = Phase34DbTestFixtures.vendorReturnTagService(jdbc);

            tagSvc.inward(new InwardCommand(f.dcId, 1, List.of(f.pieces.get(0))), f.qc);
            var res = tagSvc.inward(new InwardCommand(f.dcId, 2, List.of(f.pieces.get(1), f.pieces.get(2))), f.qc);
            assertEquals(VendorDcStatus.RECEIVED, res.status());
            assertEquals(3, res.quantityReceived());
        });
    }

    @Test
    void inwardTagsOpsWithTrackerIdAndMovesToQcPending() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p34_in3", (conn, schema) -> {
            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            var f = seedInwardFixture(jdbc, 2);
            Phase34DbTestFixtures.vendorReturnTagService(jdbc)
                    .inward(new InwardCommand(f.dcId, 2, f.pieces), f.qc);

            Integer count = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM piece_operations WHERE vendor_dc_tracker_id = ? AND status = 'QC_PENDING'",
                    Integer.class, f.dcId);
            assertEquals(2, count);
        });
    }

    @Test
    void inwardWritesPieceEventsVendorReturned() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p34_in4", (conn, schema) -> {
            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            var f = seedInwardFixture(jdbc, 2);
            Phase34DbTestFixtures.vendorReturnTagService(jdbc)
                    .inward(new InwardCommand(f.dcId, 2, f.pieces), f.qc);

            Integer count = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM piece_events WHERE event_type = 'VENDOR_RETURNED'", Integer.class);
            assertEquals(2, count);
        });
    }

    @Test
    void inwardOverQuantitySentThrows409() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p34_in5", (conn, schema) -> {
            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            var f = seedInwardFixture(jdbc, 2);
            var tagSvc = Phase34DbTestFixtures.vendorReturnTagService(jdbc);
            tagSvc.inward(new InwardCommand(f.dcId, 1, List.of(f.pieces.get(0))), f.qc);

            UUID extra = Phase34DbTestFixtures.seedPiece(jdbc, f.sc, f.prod, 99, "IN_PRODUCTION");
            Phase34DbTestFixtures.seedPieceOp(jdbc, f.sc, extra, f.step, 1, "PENDING");
            assertThrows(ConflictException.class, () ->
                    tagSvc.inward(new InwardCommand(f.dcId, 2, List.of(f.pieces.get(1), extra)), f.qc));
        });
    }

    @Test
    void inwardMixedBatchRollbackWritesNothing() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p34_in6", (conn, schema) -> {
            var ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            var tx = Phase34DbTestFixtures.txManager(ds);
            var f = seedInwardFixture(jdbc, 2);
            jdbc.update("UPDATE pieces SET status = 'ON_HOLD_QC_FAILED' WHERE id = ?", f.pieces.get(1));

            assertThrows(ConflictException.class, () ->
                    new org.springframework.transaction.support.TransactionTemplate(tx).executeWithoutResult(s ->
                            Phase34DbTestFixtures.vendorReturnTagService(jdbc)
                                    .inward(new InwardCommand(f.dcId, 2, f.pieces), f.qc)));
            Integer tagged = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM piece_operations WHERE vendor_dc_tracker_id IS NOT NULL", Integer.class);
            assertEquals(0, tagged);
        });
    }

    private record InwardFixture(
            UUID sc, UUID prod, UUID step, UUID dcId, List<UUID> pieces,
            com.velan.production.shared.security.AuthenticatedUser qc) {
    }

    private InwardFixture seedInwardFixture(JdbcTemplate jdbc, int qty) {
        UUID sec = Phase34DbTestFixtures.seedSection(jdbc, UUID.randomUUID().toString().substring(0, 6));
        UUID pm = Phase34DbTestFixtures.seedUser(jdbc, sec, "pm" + UUID.randomUUID().toString().substring(0, 5));
        UUID qc = Phase34DbTestFixtures.seedUser(jdbc, sec, "qc" + UUID.randomUUID().toString().substring(0, 5));
        UUID vOp = Phase34DbTestFixtures.seedOperation(jdbc, sec, "VOP", "VENDOR");
        UUID vendor = Phase34DbTestFixtures.seedVendor(jdbc, "V1", "Acme", true);
        UUID sc = Phase34DbTestFixtures.seedSc(jdbc, pm, "SC-" + UUID.randomUUID().toString().substring(0, 5), "ACTIVE");
        UUID prod = Phase34DbTestFixtures.seedScProduct(jdbc, sc, "Shaft", qty);
        UUID step = Phase34DbTestFixtures.seedStep(jdbc, sc, prod, 1, vOp, null);
        List<UUID> pieces = new java.util.ArrayList<>(qty);
        for (int i = 1; i <= qty; i++) {
            UUID pc = Phase34DbTestFixtures.seedPiece(jdbc, sc, prod, i, "IN_PRODUCTION");
            pieces.add(pc);
            Phase34DbTestFixtures.seedPieceOp(jdbc, sc, pc, step, 1, "PENDING");
        }
        var dc = Phase34DbTestFixtures.vendorDcService(jdbc, false).create(
                new CreateDcCommand(sc, prod, step, vendor, "DC-" + UUID.randomUUID().toString().substring(0, 5), qty),
                Phase34DbTestFixtures.pmActor(pm));
        return new InwardFixture(sc, prod, step, dc.id(), pieces, Phase34DbTestFixtures.qcActor(qc));
    }
}
