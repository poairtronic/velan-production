package com.velan.production.vendor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.velan.production.quality.api.OpenQcPieceOperationsRequest;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.vendor.api.domain.AttentionType;
import com.velan.production.vendor.api.domain.VendorDcSource;
import com.velan.production.vendor.api.domain.VendorDcStatus;
import com.velan.production.vendor.internal.domain.CreateDcCommand;
import com.velan.production.vendor.internal.domain.InwardCommand;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;

@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class VendorDcReadDbTests {

    @Test
    void listVendorDcsAppliesFiltersAndPaging() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p34_rd1", (conn, schema) -> {
            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            var f = seedReadFixture(jdbc, 3);
            var readSvc = Phase34DbTestFixtures.vendorDcReadService(jdbc);

            var page = readSvc.listVendorDcs(f.sc, f.prod, f.vendor, VendorDcStatus.PARTIAL, VendorDcSource.MANUAL, 0, 10);
            assertEquals(1, page.totalElements());
            assertEquals("DC-RD-1", page.items().getFirst().dcNumber());
        });
    }

    @Test
    void detailReturnsTaggedPieces() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p34_rd2", (conn, schema) -> {
            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            var f = seedReadFixture(jdbc, 3);
            var detail = Phase34DbTestFixtures.vendorDcReadService(jdbc).getVendorDcDetail(f.dcId);

            assertEquals(1, detail.taggedPieces().size());
            assertEquals("QC_PENDING", detail.taggedPieces().getFirst().operationStatus());
        });
    }

    @Test
    void inwardCandidatesMatchInwardRules() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p34_rd3", (conn, schema) -> {
            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            var f = seedReadFixture(jdbc, 3);
            jdbc.update("UPDATE pieces SET status = 'ON_HOLD_QC_FAILED' WHERE id = ?", f.pieces.get(2));

            var cands = Phase34DbTestFixtures.vendorDcReadService(jdbc).getInwardCandidates(f.dcId);
            assertEquals(1, cands.remainingCapacity());
            assertEquals(1, cands.candidates().size());
            assertEquals(f.pieces.get(1), cands.candidates().getFirst().pieceId());
        });
    }

    @Test
    void vendorStatusShowsCapacityConflictTrueAfterUntaggedPieceGoesOnHold() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p34_rd4", (conn, schema) -> {
            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            var f = seedReadFixture(jdbc, 2);
            jdbc.update("UPDATE pieces SET status = 'ON_HOLD_QC_FAILED' WHERE id = ?", f.pieces.get(1));

            var status = Phase34DbTestFixtures.vendorDcReadService(jdbc).getProductVendorStatus(f.prod);
            assertEquals(1, status.steps().size());
            assertTrue(status.steps().getFirst().capacityConflict());
        });
    }

    @Test
    void attentionListReturnsCapacityConflictAndReturnedAwaitingQc() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p34_rd5", (conn, schema) -> {
            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            var f = seedReadFixture(jdbc, 2);
            jdbc.update("UPDATE pieces SET status = 'ON_HOLD_QC_FAILED' WHERE id = ?", f.pieces.get(1));

            var att = Phase34DbTestFixtures.vendorDcReadService(jdbc).getVendorAttention();
            assertTrue(att.items().stream().anyMatch(i -> i.type() == AttentionType.CAPACITY_CONFLICT));
            assertTrue(att.items().stream().anyMatch(i -> i.type() == AttentionType.RETURNED_AWAITING_QC));
            assertTrue(att.items().stream().noneMatch(i -> i.type() == AttentionType.OPEN_DC_ON_CANCELLED_SC));
        });
    }

    @Test
    void qcGridShowsDcNumberAndVendorNameForTaggedOp() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p34_rd6", (conn, schema) -> {
            var ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            var tx = Phase34DbTestFixtures.txManager(ds);
            var f = seedReadFixture(jdbc, 2);
            var qcSvc = Phase34DbTestFixtures.qcExecutionService(jdbc, tx);

            qcSvc.open(new OpenQcPieceOperationsRequest(f.prod, f.step, List.of(f.opIds.get(0))), "idem-rd6", f.qc);
            var grid = qcSvc.getGrid(f.prod, f.step, f.qc);
            assertEquals(1, grid.rows().size());
            assertEquals("DC-RD-1", grid.rows().getFirst().dcNumber());
            assertEquals("Acme Plating", grid.rows().getFirst().vendorName());
        });
    }

    private record ReadFixture(
            UUID sc, UUID prod, UUID step, UUID vendor, UUID dcId,
            List<UUID> pieces, List<UUID> opIds,
            com.velan.production.shared.security.AuthenticatedUser qc) {
    }

    private ReadFixture seedReadFixture(JdbcTemplate jdbc, int piecesCount) {
        UUID sec = Phase34DbTestFixtures.seedSection(jdbc, "rd");
        UUID pm = Phase34DbTestFixtures.seedUser(jdbc, sec, "rdpm");
        var auth = new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                Phase34DbTestFixtures.pmActor(pm), null,
                java.util.List.of(
                        new org.springframework.security.core.authority.SimpleGrantedAuthority("VENDOR_DC_MANAGE"),
                        new org.springframework.security.core.authority.SimpleGrantedAuthority("VENDOR_TRACKING_VIEW")));
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(auth);
        UUID qc = Phase34DbTestFixtures.seedUser(jdbc, sec, "rdqc");
        UUID vOp = Phase34DbTestFixtures.seedOperation(jdbc, sec, "VOP", "VENDOR");
        UUID vendor = Phase34DbTestFixtures.seedVendor(jdbc, "V1", "Acme Plating", true);
        UUID sc = Phase34DbTestFixtures.seedSc(jdbc, pm, "SC-RD-" + UUID.randomUUID().toString().substring(0, 4), "ACTIVE");
        UUID prod = Phase34DbTestFixtures.seedScProduct(jdbc, sc, "Shaft", piecesCount);
        UUID step = Phase34DbTestFixtures.seedStep(jdbc, sc, prod, 1, vOp, null);
        List<UUID> pieces = new java.util.ArrayList<>(piecesCount);
        List<UUID> opIds = new java.util.ArrayList<>(piecesCount);
        for (int i = 1; i <= piecesCount; i++) {
            UUID pc = Phase34DbTestFixtures.seedPiece(jdbc, sc, prod, i, "IN_PRODUCTION");
            pieces.add(pc);
            opIds.add(Phase34DbTestFixtures.seedPieceOp(jdbc, sc, pc, step, 1, "PENDING"));
        }
        var dc = Phase34DbTestFixtures.vendorDcService(jdbc, false).create(
                new CreateDcCommand(sc, prod, step, vendor, "DC-RD-1", 2), Phase34DbTestFixtures.pmActor(pm));
        Phase34DbTestFixtures.vendorReturnTagService(jdbc)
                .inward(new InwardCommand(dc.id(), 1, List.of(pieces.get(0))), Phase34DbTestFixtures.qcActor(qc));
        return new ReadFixture(sc, prod, step, vendor, dc.id(), pieces, opIds, Phase34DbTestFixtures.qcActor(qc));
    }
}
