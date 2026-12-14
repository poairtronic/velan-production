package com.velan.production.vendor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.vendor.api.domain.VendorDcStatus;
import com.velan.production.vendor.internal.domain.CreateDcCommand;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class VendorDcCreateDbTests {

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
    void createManualDcSucceeds() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p34_cr1", (conn, schema) -> {
            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            var f = seedCreateFixture(jdbc, 4);
            var svc = Phase34DbTestFixtures.vendorDcService(jdbc, false);

            var dc = svc.create(new CreateDcCommand(f.sc, f.prod, f.step, f.vendor, "DC-101", 2), f.actor);
            assertEquals(VendorDcStatus.OPEN, dc.status());
            assertEquals(2, dc.quantitySent());
        });
    }

    @Test
    void createWhenCapacityExceededThrows409() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p34_cr2", (conn, schema) -> {
            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            var f = seedCreateFixture(jdbc, 2);
            var svc = Phase34DbTestFixtures.vendorDcService(jdbc, false);

            assertThrows(ConflictException.class, () ->
                    svc.create(new CreateDcCommand(f.sc, f.prod, f.step, f.vendor, "DC-102", 3), f.actor));
        });
    }

    @Test
    void createSecondDcUsesRemainingCapacity() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p34_cr3", (conn, schema) -> {
            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            var f = seedCreateFixture(jdbc, 5);
            var svc = Phase34DbTestFixtures.vendorDcService(jdbc, false);

            svc.create(new CreateDcCommand(f.sc, f.prod, f.step, f.vendor, "DC-103A", 3), f.actor);
            var second = svc.create(new CreateDcCommand(f.sc, f.prod, f.step, f.vendor, "DC-103B", 2), f.actor);
            assertEquals(2, second.quantitySent());
            assertThrows(ConflictException.class, () ->
                    svc.create(new CreateDcCommand(f.sc, f.prod, f.step, f.vendor, "DC-103C", 1), f.actor));
        });
    }

    @Test
    void createDuplicateVendorDcNumberThrows409() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p34_cr4", (conn, schema) -> {
            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            var f = seedCreateFixture(jdbc, 4);
            var svc = Phase34DbTestFixtures.vendorDcService(jdbc, false);

            svc.create(new CreateDcCommand(f.sc, f.prod, f.step, f.vendor, "DC-DUP", 1), f.actor);
            assertThrows(ConflictException.class, () ->
                    svc.create(new CreateDcCommand(f.sc, f.prod, f.step, f.vendor, "DC-DUP", 1), f.actor));
        });
    }

    @Test
    void concurrentCreatesOnSameProductStepSerializeOnScProductsLock() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p34_cr5", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            var tx = Phase34DbTestFixtures.txManager(ds);
            var f = seedCreateFixture(jdbc, 1);

            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch start = new CountDownLatch(1);
            AtomicInteger successCount = new AtomicInteger(0);
            AtomicInteger conflictCount = new AtomicInteger(0);

            try (var pool = Executors.newFixedThreadPool(2)) {
                var futures = List.of(1, 2).stream().map(idx -> pool.submit(() -> {
                    var svc = Phase34DbTestFixtures.vendorDcService(new JdbcTemplate(ds), false);
                    ready.countDown();
                    start.await();
                    try {
                        var auth = new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                                f.actor, null, java.util.List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("VENDOR_DC_MANAGE")));
                        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(auth);
                        new TransactionTemplate(tx).executeWithoutResult(status ->
                                svc.create(new CreateDcCommand(f.sc, f.prod, f.step, f.vendor, "DC-C-" + idx, 1), f.actor));
                        successCount.incrementAndGet();
                    } catch (ConflictException ex) {
                        conflictCount.incrementAndGet();
                    } finally {
                        org.springframework.security.core.context.SecurityContextHolder.clearContext();
                    }
                    return null;
                })).toList();
                ready.await();
                start.countDown();
                for (Future<?> fut : futures) {
                    fut.get();
                }
            }
            assertEquals(1, successCount.get());
            assertEquals(1, conflictCount.get());
        });
    }

    private record CreateFixture(
            UUID sc, UUID prod, UUID step, UUID vendor,
            com.velan.production.shared.security.AuthenticatedUser actor) {
    }

    private CreateFixture seedCreateFixture(JdbcTemplate jdbc, int pieceCount) {
        UUID sec = Phase34DbTestFixtures.seedSection(jdbc, UUID.randomUUID().toString().substring(0, 6));
        UUID pm = Phase34DbTestFixtures.seedUser(jdbc, sec, UUID.randomUUID().toString().substring(0, 6));
        UUID vOp = Phase34DbTestFixtures.seedOperation(jdbc, sec, "VOP", "VENDOR");
        UUID vendor = Phase34DbTestFixtures.seedVendor(jdbc, "V1", "Acme", true);
        UUID sc = Phase34DbTestFixtures.seedSc(jdbc, pm, "SC-" + UUID.randomUUID().toString().substring(0, 5), "ACTIVE");
        UUID prod = Phase34DbTestFixtures.seedScProduct(jdbc, sc, "Shaft", pieceCount);
        UUID step = Phase34DbTestFixtures.seedStep(jdbc, sc, prod, 1, vOp, null);
        for (int i = 1; i <= pieceCount; i++) {
            UUID pc = Phase34DbTestFixtures.seedPiece(jdbc, sc, prod, i, "IN_PRODUCTION");
            Phase34DbTestFixtures.seedPieceOp(jdbc, sc, pc, step, 1, "PENDING");
        }
        return new CreateFixture(sc, prod, step, vendor, Phase34DbTestFixtures.pmActor(pm));
    }
}
