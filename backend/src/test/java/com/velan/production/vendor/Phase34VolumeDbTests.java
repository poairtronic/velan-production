package com.velan.production.vendor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.vendor.internal.domain.CreateDcCommand;
import com.velan.production.vendor.internal.domain.InwardCommand;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

@Tag("volume")
@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class Phase34VolumeDbTests {

    private static final Logger log = LoggerFactory.getLogger(Phase34VolumeDbTests.class);

    @Test
    void inwardOneVsOneFiftyPiecesHasConstantSqlCountsAndLogsTiming() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p34_vol1", (conn, schema) -> {
            DataSource rawDs = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            AtomicInteger sqlCount = new AtomicInteger(0);
            JdbcTemplate rawJdbc = new JdbcTemplate(rawDs);
            JdbcTemplate countingJdbc = new JdbcTemplate(Phase34DbTestFixtures.countingDataSource(rawDs, sqlCount));

            UUID sec = Phase34DbTestFixtures.seedSection(rawJdbc, "vol1");
            UUID pm = Phase34DbTestFixtures.seedUser(rawJdbc, sec, "vol1");
            UUID vOp = Phase34DbTestFixtures.seedOperation(rawJdbc, sec, "VOP", "VENDOR");
            UUID vendor = Phase34DbTestFixtures.seedVendor(rawJdbc, "V1", "Acme", true);
            UUID sc = Phase34DbTestFixtures.seedSc(rawJdbc, pm, "SC-VOL1", "ACTIVE");
            UUID prod1 = Phase34DbTestFixtures.seedScProduct(rawJdbc, sc, "Shaft-1", 1);
            UUID step1 = Phase34DbTestFixtures.seedStep(rawJdbc, sc, prod1, 1, vOp, null);
            UUID pc1 = Phase34DbTestFixtures.seedPiece(rawJdbc, sc, prod1, 1, "IN_PRODUCTION");
            Phase34DbTestFixtures.seedPieceOp(rawJdbc, sc, pc1, step1, 1, "PENDING");

            UUID prod2 = Phase34DbTestFixtures.seedScProduct(rawJdbc, sc, "Shaft-2", 150);
            UUID step2 = Phase34DbTestFixtures.seedStep(rawJdbc, sc, prod2, 1, vOp, null);
            List<UUID> pieces150 = new ArrayList<>(150);
            for (int i = 1; i <= 150; i++) {
                UUID pc = Phase34DbTestFixtures.seedPiece(rawJdbc, sc, prod2, 1000 + i, "IN_PRODUCTION");
                pieces150.add(pc);
                Phase34DbTestFixtures.seedPieceOp(rawJdbc, sc, pc, step2, 1, "PENDING");
            }

            var auth = new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                    Phase34DbTestFixtures.pmActor(pm), null,
                    java.util.List.of(
                            new org.springframework.security.core.authority.SimpleGrantedAuthority("VENDOR_DC_MANAGE"),
                            new org.springframework.security.core.authority.SimpleGrantedAuthority("VENDOR_TRACKING_VIEW")));
            org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(auth);
            var dcSvc = Phase34DbTestFixtures.vendorDcService(rawJdbc, false);
            var dc1 = dcSvc.create(new CreateDcCommand(sc, prod1, step1, vendor, "DC-V1", 1), Phase34DbTestFixtures.pmActor(pm));
            var dc150 = dcSvc.create(new CreateDcCommand(sc, prod2, step2, vendor, "DC-V150", 150), Phase34DbTestFixtures.pmActor(pm));

            var tagSvc = Phase34DbTestFixtures.vendorReturnTagService(countingJdbc);
            long t0 = System.nanoTime();
            sqlCount.set(0);
            tagSvc.inward(new InwardCommand(dc1.id(), 1, List.of(pc1)), Phase34DbTestFixtures.qcActor(pm));
            int sql1 = sqlCount.get();

            sqlCount.set(0);
            tagSvc.inward(new InwardCommand(dc150.id(), 150, pieces150), Phase34DbTestFixtures.qcActor(pm));
            int sql150 = sqlCount.get();

            long elapsedMs = (System.nanoTime() - t0) / 1_000_000;
            log.info("Phase34VolumeDbTests inward 1 vs 150: elapsedMs={}, sql1={}, sql150={}", elapsedMs, sql1, sql150);
            assertEquals(sql1, sql150);
            assertTrue(sql150 <= 12);
        });
    }

    @Test
    void listFiveHundredDcsUsesTwoSqls() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p34_vol2", (conn, schema) -> {
            DataSource rawDs = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            AtomicInteger sqlCount = new AtomicInteger(0);
            JdbcTemplate rawJdbc = new JdbcTemplate(rawDs);
            JdbcTemplate countingJdbc = new JdbcTemplate(Phase34DbTestFixtures.countingDataSource(rawDs, sqlCount));

            UUID sec = Phase34DbTestFixtures.seedSection(rawJdbc, "vol2");
            UUID pm = Phase34DbTestFixtures.seedUser(rawJdbc, sec, "vol2");
            UUID vOp = Phase34DbTestFixtures.seedOperation(rawJdbc, sec, "VOP", "VENDOR");
            UUID vendor = Phase34DbTestFixtures.seedVendor(rawJdbc, "V2", "Beta", true);
            UUID sc = Phase34DbTestFixtures.seedSc(rawJdbc, pm, "SC-VOL2", "ACTIVE");
            for (int p = 0; p < 4; p++) {
                UUID prod = Phase34DbTestFixtures.seedScProduct(rawJdbc, sc, "Shaft-" + p, 125);
                UUID step = Phase34DbTestFixtures.seedStep(rawJdbc, sc, prod, 1, vOp, null);
                for (int i = 1; i <= 125; i++) {
                    rawJdbc.update(
                            "INSERT INTO vendor_dc_trackers (id, sc_id, sc_product_id, snapshot_step_id, vendor_id, dc_number, quantity_sent, quantity_received, status, source) VALUES (?, ?, ?, ?, ?, ?, 1, 0, 'OPEN', 'MANUAL')",
                            UUID.randomUUID(), sc, prod, step, vendor, "DC-500-" + p + "-" + i);
                }
            }

            var auth = new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                    Phase34DbTestFixtures.pmActor(pm), null,
                    java.util.List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("VENDOR_TRACKING_VIEW")));
            org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(auth);
            var readSvc = Phase34DbTestFixtures.vendorDcReadService(countingJdbc);
            sqlCount.set(0);
            var page = readSvc.listVendorDcs(sc, null, vendor, null, null, 0, 50);
            assertEquals(2, sqlCount.get());
            assertEquals(500L, page.totalElements());
            assertEquals(50, page.items().size());
        });
    }
}
