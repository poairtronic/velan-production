package com.velan.production.vendor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.velan.production.quality.internal.infrastructure.JdbcQcExecutionRepository;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;

@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class Q34TenReadinessDbTests {

    @Test
    void outOfOrderVendorPassReadiesNothing() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p34_q10a", (conn, schema) -> {
            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            var qcRepo = new JdbcQcExecutionRepository(Phase34DbTestFixtures.providerOf(jdbc));
            var f = seedThreeStepPiece(jdbc, "READY", "PASSED", "PENDING");

            var candidates = qcRepo.findNextPendingOperationsForPieces(List.of(f.pieceId));
            // Step 1 is READY (not resolved), so step 3 IN_HOUSE must NOT be returned
            assertTrue(candidates.isEmpty());
        });
    }

    @Test
    void laterInOrderPassReadiesStepAfterVendor() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p34_q10b", (conn, schema) -> {
            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            var qcRepo = new JdbcQcExecutionRepository(Phase34DbTestFixtures.providerOf(jdbc));
            var f = seedThreeStepPiece(jdbc, "PASSED", "PASSED", "PENDING");

            var candidates = qcRepo.findNextPendingOperationsForPieces(List.of(f.pieceId));
            assertEquals(1, candidates.size());
            assertEquals(f.op3Id, candidates.getFirst().nextPieceOperationId());
        });
    }

    @Test
    void earlierPendingVendorBlocksFollowingInHouseStep() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p34_q10c", (conn, schema) -> {
            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            var qcRepo = new JdbcQcExecutionRepository(Phase34DbTestFixtures.providerOf(jdbc));
            var f = seedThreeStepPiece(jdbc, "PASSED", "PENDING", "PENDING");

            var candidates = qcRepo.findNextPendingOperationsForPieces(List.of(f.pieceId));
            // Returns step 2 VENDOR (which stays PENDING), never step 3 IN_HOUSE
            assertEquals(1, candidates.size());
            assertEquals("VENDOR", candidates.getFirst().nextOperationKind());
        });
    }

    private record ThreeStepFixture(UUID pieceId, UUID op3Id) {
    }

    private ThreeStepFixture seedThreeStepPiece(JdbcTemplate jdbc, String st1, String st2, String st3) {
        UUID sec = Phase34DbTestFixtures.seedSection(jdbc, "q10");
        UUID pm = Phase34DbTestFixtures.seedUser(jdbc, sec, "q10");
        UUID ih1 = Phase34DbTestFixtures.seedOperation(jdbc, sec, "IH1", "IN_HOUSE");
        UUID v2 = Phase34DbTestFixtures.seedOperation(jdbc, sec, "V2", "VENDOR");
        UUID ih3 = Phase34DbTestFixtures.seedOperation(jdbc, sec, "IH3", "IN_HOUSE");
        UUID sc = Phase34DbTestFixtures.seedSc(jdbc, pm, "SC-Q10-" + UUID.randomUUID().toString().substring(0, 4), "ACTIVE");
        UUID prod = Phase34DbTestFixtures.seedScProduct(jdbc, sc, "Shaft", 1);
        UUID s1 = Phase34DbTestFixtures.seedStep(jdbc, sc, prod, 1, ih1, null);
        UUID s2 = Phase34DbTestFixtures.seedStep(jdbc, sc, prod, 2, v2, null);
        UUID s3 = Phase34DbTestFixtures.seedStep(jdbc, sc, prod, 3, ih3, null);
        UUID pc = Phase34DbTestFixtures.seedPiece(jdbc, sc, prod, 1, "IN_PRODUCTION");
        Phase34DbTestFixtures.seedPieceOp(jdbc, sc, pc, s1, 1, st1);
        Phase34DbTestFixtures.seedPieceOp(jdbc, sc, pc, s2, 1, st2);
        UUID op3 = Phase34DbTestFixtures.seedPieceOp(jdbc, sc, pc, s3, 1, st3);
        return new ThreeStepFixture(pc, op3);
    }
}
