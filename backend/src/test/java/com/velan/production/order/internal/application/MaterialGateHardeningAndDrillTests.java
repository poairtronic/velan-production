package com.velan.production.order.internal.application;

import com.velan.production.integration.api.MaterialIssueGate;
import com.velan.production.integration.api.MaterialIssueNotice;
import com.velan.production.order.api.MaterialOverrideResponse;
import com.velan.production.order.api.MaterialReasonRequest;
import com.velan.production.order.api.MaterialStatusResponse;
import com.velan.production.order.api.SizeCardStartRequest;
import com.velan.production.order.internal.infrastructure.JdbcMaterialGateRepository;
import com.velan.production.order.internal.infrastructure.JdbcOrderRepository;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.idempotency.IdempotencyProperties;
import com.velan.production.shared.idempotency.IdempotencyService;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.security.AuthenticatedUser;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

/**
 * Phase 22.4 hardening drills (isolated Neon schemas, REQUIRE_DB_TESTS=true).
 */
class MaterialGateHardeningAndDrillTests {

    private static final UUID DEPT_ID = UUID.fromString("11111111-1111-4111-8111-111111111001");

    @Test
    void t03AtScale2400Pieces36000OpsAndIdempotentRerun() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p22_scale", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
            Fixture fx = seedScaleFixture(jdbc, tx, 16, 150, 15, true);

            JdbcMaterialGateRepository matRepo = new JdbcMaterialGateRepository(providerOf(jdbc));
            MaterialUnblockService unblock = new MaterialUnblockService(matRepo, mock(AuditService.class));

            Integer first = tx.execute(s -> unblock.unblockForIssuedProducts(
                    fx.scId, fx.scProductIds, AuditService.SYSTEM_ACTOR_ID, Instant.now(), "scale unblock"));
            assertEquals(2400, first);
            assertEquals(2400, jdbc.queryForObject("SELECT COUNT(*) FROM pieces WHERE sc_id = ? AND status = 'IN_PRODUCTION'", Integer.class, fx.scId));
            assertEquals(2400, jdbc.queryForObject("SELECT COUNT(*) FROM piece_operations WHERE sc_id = ? AND status = 'READY'", Integer.class, fx.scId));
            assertEquals(33600, jdbc.queryForObject("SELECT COUNT(*) FROM piece_operations WHERE sc_id = ? AND status = 'PENDING'", Integer.class, fx.scId));
            assertEquals(2400, jdbc.queryForObject("SELECT COUNT(*) FROM piece_events WHERE sc_id = ? AND event_type = 'MATERIAL_GATE_UNLOCKED'", Integer.class, fx.scId));

            Integer second = tx.execute(s -> unblock.unblockForIssuedProducts(
                    fx.scId, fx.scProductIds, AuditService.SYSTEM_ACTOR_ID, Instant.now(), "rerun"));
            assertEquals(0, second);
            assertEquals(2400, jdbc.queryForObject("SELECT COUNT(*) FROM piece_events WHERE sc_id = ? AND event_type = 'MATERIAL_GATE_UNLOCKED'", Integer.class, fx.scId));
        });
    }

    @Test
    void startProductionWithIssuedProductsRollsBackAtomicallyOnInjectedFailure() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p22_rollback", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
            Fixture fx = seedScaleFixture(jdbc, tx, 1, 3, 2, false);
            jdbc.update("UPDATE sc_products SET design_confirmed = TRUE WHERE sc_id = ?", fx.scId);
            jdbc.update("INSERT INTO sc_product_material (id, sc_product_id, sc_id, status, source) "
                    + "SELECT gen_random_uuid(), id, sc_id, 'ISSUED', 'MANUAL' FROM sc_products WHERE sc_id = ? "
                    + "ON CONFLICT (sc_product_id) DO UPDATE SET status = 'ISSUED'", fx.scId);

            JdbcOrderRepository orderRepo = new JdbcOrderRepository(providerOf(jdbc));
            AuditService audit = mock(AuditService.class);
            MaterialUnblockService failingUnblock = new MaterialUnblockService(
                    new JdbcMaterialGateRepository(providerOf(jdbc)), audit) {
                @Override
                public int unblockIssuedProductsAtStart(UUID scId, UUID actorId, Instant now) {
                    throw new IllegalStateException("Injected unblock failure");
                }
            };
            SizeCardService scService = new SizeCardService(
                    orderRepo, new OrderProductResolver(orderRepo, audit), new SetProductSplitter(),
                    new PieceGenerationService(orderRepo, audit), providerOf(failingUnblock),
                    audit, mock(ApplicationEventPublisher.class), providerOf(Clock.systemUTC()));

            assertThrows(IllegalStateException.class, () -> tx.executeWithoutResult(
                    s -> scService.startProduction(fx.scId, new SizeCardStartRequest(0L))));
            assertEquals("DRAFT_INTAKE", jdbc.queryForObject("SELECT status FROM sc_headers WHERE id = ?", String.class, fx.scId));
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM pieces WHERE sc_id = ?", Integer.class, fx.scId));
        });
    }

    @Test
    void concurrentDrillsPollVsOverrideDoubleOverrideRevokeVsOpStartAndStartVsOverride() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p22_conc", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
            Fixture fx = seedScaleFixture(jdbc, tx, 2, 2, 2, true);

            JdbcMaterialGateRepository matRepo = new JdbcMaterialGateRepository(providerOf(jdbc));
            AuditService audit = mock(AuditService.class);
            IdempotencyService idemp = new IdempotencyService(jdbc, new IdempotencyProperties(Duration.ofHours(24)));
            MaterialUnblockService unblock = new MaterialUnblockService(matRepo, audit);
            MaterialStatusService svc = new MaterialStatusService(
                    matRepo, unblock, mock(MaterialIssueGate.class), idemp, audit,
                    JsonMapper.builder().build(), Clock.systemUTC());

            UUID sp0 = fx.scProductIds.get(0);
            UUID sp1 = fx.scProductIds.get(1);
            ExecutorService pool = Executors.newFixedThreadPool(2);
            try {
                // (a) RM poll ISSUED vs manual override on same product
                CountDownLatch goA = new CountDownLatch(1);
                Future<?> fPoll = pool.submit(() -> {
                    goA.await();
                    return tx.execute(s -> svc.applyRmSnapshot(fx.scId, List.of(
                            new MaterialIssueNotice("rm-" + fx.scId, "SC-DRILL", fx.rmItemIds.get(0), "Prod-0",
                                    true, new BigDecimal("2"), new BigDecimal("2"), "ISS-A", Instant.now()))));
                });
                Future<?> fOv = pool.submit(() -> {
                    goA.await();
                    setUser(fx.actorId, "PM");
                    try {
                        return tx.execute(s -> svc.manualOverride(
                                fx.scId, sp0, new MaterialReasonRequest("Concurrent manual override"), "conc-ov-1"));
                    } finally {
                        SecurityContextHolder.clearContext();
                    }
                });
                goA.countDown();
                fPoll.get();
                fOv.get();
                assertEquals("ISSUED", jdbc.queryForObject("SELECT status FROM sc_product_material WHERE sc_product_id = ?", String.class, sp0));
                assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM pieces WHERE sc_product_id = ? AND status = 'IN_PRODUCTION'", Integer.class, sp0));

                // (b) Two manual overrides at once on sp1
                CountDownLatch goB = new CountDownLatch(1);
                Future<?> fOv1 = pool.submit(() -> {
                    goB.await();
                    setUser(fx.actorId, "PM");
                    try {
                        return tx.execute(s -> svc.manualOverride(
                                fx.scId, sp1, new MaterialReasonRequest("Manual override race 1"), "conc-ov-2a"));
                    } finally {
                        SecurityContextHolder.clearContext();
                    }
                });
                Future<?> fOv2 = pool.submit(() -> {
                    goB.await();
                    setUser(fx.actorId, "PM");
                    try {
                        return tx.execute(s -> svc.manualOverride(
                                fx.scId, sp1, new MaterialReasonRequest("Manual override race 2"), "conc-ov-2b"));
                    } finally {
                        SecurityContextHolder.clearContext();
                    }
                });
                goB.countDown();
                fOv1.get();
                fOv2.get();
                assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM piece_events WHERE sc_id = ? AND event_type = 'MATERIAL_GATE_UNLOCKED' AND piece_id IN (SELECT id FROM pieces WHERE sc_product_id = ?)", Integer.class, fx.scId, sp1));

                // (c) Revoke vs simulated operation start under sc_products lock
                CountDownLatch goC = new CountDownLatch(1);
                Future<Boolean> fRev = pool.submit(() -> {
                    goC.await();
                    setUser(fx.actorId, "PM");
                    try {
                        tx.execute(s -> svc.revokeManualOverride(
                                fx.scId, sp1, new MaterialReasonRequest("Revoke race test reason"), "conc-rev-1"));
                        return true;
                    } catch (BusinessRuleException ex) {
                        return false;
                    } finally {
                        SecurityContextHolder.clearContext();
                    }
                });
                Future<Boolean> fStartOp = pool.submit(() -> {
                    goC.await();
                    return Boolean.TRUE.equals(tx.execute(s -> {
                        matRepo.lockScProductsByIdOrder(fx.scId);
                        int upd = jdbc.update("UPDATE piece_operations SET status = 'OPENED' WHERE id = (SELECT po.id FROM piece_operations po JOIN pieces p ON p.id = po.piece_id WHERE p.sc_product_id = ? AND po.status = 'READY' LIMIT 1)", sp1);
                        return upd > 0;
                    }));
                });
                goC.countDown();
                boolean revOk = fRev.get();
                boolean opOk = fStartOp.get();
                assertTrue(revOk ^ opOk || (!revOk && opOk), "Revoke and op start must serialize cleanly");
            } finally {
                pool.shutdownNow();
            }
        });
    }

    @Test
    void behaviourDrillsCancelledArchivedTemplateReselectIdempotencyAndRead404() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p22_beh", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            AtomicInteger sqlCount = new AtomicInteger();
            DataSource countingDs = wrapCountingDataSource(ds, sqlCount);
            JdbcTemplate jdbc = new JdbcTemplate(countingDs);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(countingDs));

            UUID pmId = UUID.randomUUID();
            UUID secId = UUID.randomUUID();
            UUID opId = UUID.randomUUID();
            UUID tplId = UUID.randomUUID();
            UUID prodId = UUID.randomUUID();
            UUID scCanId = UUID.randomUUID();
            UUID spCanId = UUID.randomUUID();
            UUID scDraftId = UUID.randomUUID();
            UUID spDraftId = UUID.randomUUID();

            tx.executeWithoutResult(s -> {
                jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, 'SEC-B22', 'Sec B22')", secId);
                jdbc.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) VALUES (?, 'PM B', 'pmb22', 'hash', 'EMPB22', ?)", pmId, DEPT_ID);
                jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, 'OP-B22', 'Op B22', ?, 'IN_HOUSE')", opId, secId);
                jdbc.update("INSERT INTO process_templates (id, code, name, status) VALUES (?, 'TPL-B22', 'Tpl B22', 'ACTIVE')", tplId);
                jdbc.update("INSERT INTO products (id, name, active) VALUES (?, 'Prod-B22', TRUE)", prodId);
                jdbc.update("INSERT INTO sc_headers (id, sc_number, source, status, created_by, cancel_reason, cancelled_by, cancelled_at) VALUES (?, 'SC-CAN-22', 'MANUAL', 'CANCELLED', ?, 'Cancelled test reason', ?, NOW())",
                        scCanId, pmId, pmId);
                jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity, rm_item_id) VALUES (?, ?, ?, 2, 'RM-CAN')", spCanId, scCanId, prodId);
                jdbc.update("INSERT INTO sc_headers (id, sc_number, source, status, created_by) VALUES (?, 'SC-DRF-22', 'MANUAL', 'DRAFT_INTAKE', ?)", scDraftId, pmId);
                jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity, rm_item_id) VALUES (?, ?, ?, 2, 'RM-DRF')", spDraftId, scDraftId, prodId);
                jdbc.update("INSERT INTO sc_product_material (id, sc_product_id, sc_id, status, source, issued_at, override_by, override_reason) VALUES (?, ?, ?, 'ISSUED', 'MANUAL', NOW(), ?, 'Pre-issued in draft')",
                        UUID.randomUUID(), spDraftId, scDraftId, pmId);
            });

            JdbcOrderRepository orderRepo = new JdbcOrderRepository(providerOf(jdbc));
            JdbcMaterialGateRepository matRepo = new JdbcMaterialGateRepository(providerOf(jdbc));
            AuditService audit = mock(AuditService.class);
            AtomicInteger auditCount = new AtomicInteger();
            doAnswer(inv -> {
                auditCount.incrementAndGet();
                return null;
            }).when(audit).record(any(AuditEvent.class));

            IdempotencyService idemp = new IdempotencyService(jdbc, new IdempotencyProperties(Duration.ofHours(24)));
            MaterialStatusService statusSvc = new MaterialStatusService(
                    matRepo, new MaterialUnblockService(matRepo, audit), mock(MaterialIssueGate.class),
                    idemp, audit, JsonMapper.builder().build(), Clock.systemUTC());

            // 1. CANCELLED SC ignored by poller and rejects override/revoke
            var canSnap = tx.execute(s -> statusSvc.applyRmSnapshot(scCanId, List.of(
                    new MaterialIssueNotice(null, "SC-CAN-22", "RM-CAN", "Prod-B22", true, BigDecimal.ONE, BigDecimal.TEN, "I1", Instant.now()))));
            assertEquals(0, canSnap.updatedProducts());
            setUser(pmId, "PM");
            try {
                assertThrows(BusinessRuleException.class, () -> tx.execute(s -> statusSvc.manualOverride(
                        scCanId, spCanId, new MaterialReasonRequest("Override on cancelled SC"), "can-ov-1")));

                // 2. Template re-selection in DRAFT_INTAKE keeps RM node COMPLETED when material is ISSUED
                UUID rmStepId = UUID.randomUUID();
                tx.executeWithoutResult(s -> orderRepo.replaceProductTemplateSteps(
                        scDraftId, spDraftId,
                        List.of(
                                new OrderRepository.SnapshotStepInsert(UUID.randomUUID(), 1, "DESIGN", null, null, null),
                                new OrderRepository.SnapshotStepInsert(rmStepId, 2, "RM", null, null, null)),
                        pmId, Instant.now()));
                assertEquals("COMPLETED", jdbc.queryForObject(
                        "SELECT node_status FROM sc_product_node_statuses WHERE snapshot_step_id = ?", String.class, rmStepId));

                // 3. Idempotency replay, mismatch, missing key
                auditCount.set(0);
                MaterialOverrideResponse r1 = tx.execute(s -> statusSvc.manualOverride(
                        scDraftId, spDraftId, new MaterialReasonRequest("Idempotency test reason"), "idem-22-1"));
                int auditsAfterFirst = auditCount.get();
                MaterialOverrideResponse r2 = tx.execute(s -> statusSvc.manualOverride(
                        scDraftId, spDraftId, new MaterialReasonRequest("Idempotency test reason"), "idem-22-1"));
                assertEquals(r1.affectedProducts().size(), r2.affectedProducts().size());
                assertEquals(auditsAfterFirst, auditCount.get());
                assertThrows(ConflictException.class, () -> tx.execute(s -> statusSvc.manualOverride(
                        scDraftId, spDraftId, new MaterialReasonRequest("Different body reason"), "idem-22-1")));
                assertThrows(ValidationException.class, () -> statusSvc.manualOverride(
                        scDraftId, spDraftId, new MaterialReasonRequest("Missing key reason"), null));
            } finally {
                SecurityContextHolder.clearContext();
            }

            // 4. Read API 404 & <= 3 SQL statements
            assertThrows(NotFoundException.class, () -> statusSvc.getMaterialStatus(UUID.randomUUID()));
            sqlCount.set(0);
            MaterialStatusResponse read = statusSvc.getMaterialStatus(scDraftId);
            assertTrue(sqlCount.get() <= 3);
            assertEquals("ISSUED", read.products().getFirst().status());
        });
    }

    @Test
    void verifiesSixRolePermissionGrantsInMigratedDatabase() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p22_perms", (conn, schema) -> {
            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            for (String role : List.of("ADMIN", "PM")) {
                assertEquals(1, jdbc.queryForObject(
                        "SELECT COUNT(*) FROM role_permissions rp JOIN roles r ON r.id = rp.role_id WHERE r.name = ? AND rp.permission = 'MATERIAL_ISSUED_SET_MANUAL'",
                        Integer.class, role));
            }
            for (String role : List.of("DESIGNER", "OPERATOR", "QC", "MANAGEMENT")) {
                assertEquals(0, jdbc.queryForObject(
                        "SELECT COUNT(*) FROM role_permissions rp JOIN roles r ON r.id = rp.role_id WHERE r.name = ? AND rp.permission = 'MATERIAL_ISSUED_SET_MANUAL'",
                        Integer.class, role));
            }
            for (String role : List.of("ADMIN", "PM", "DESIGNER", "OPERATOR", "QC", "MANAGEMENT")) {
                assertEquals(1, jdbc.queryForObject(
                        "SELECT COUNT(*) FROM role_permissions rp JOIN roles r ON r.id = rp.role_id WHERE r.name = ? AND rp.permission = 'RM_MATERIAL_STATUS_VIEW'",
                        Integer.class, role));
            }
        });
    }

    private record Fixture(UUID scId, UUID actorId, List<UUID> scProductIds, List<String> rmItemIds) {
    }

    private static Fixture seedScaleFixture(
            JdbcTemplate jdbc, TransactionTemplate tx, int numProducts, int qtyPerProduct, int opsPerProduct, boolean activeWithPieces) {
        UUID actorId = UUID.randomUUID();
        UUID secId = UUID.randomUUID();
        UUID tplId = UUID.randomUUID();
        UUID poId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();

        List<UUID> opIds = new ArrayList<>(opsPerProduct);
        for (int i = 0; i < opsPerProduct; i++) {
            opIds.add(UUID.randomUUID());
        }
        List<UUID> prodIds = new ArrayList<>(numProducts);
        List<UUID> scProdIds = new ArrayList<>(numProducts);
        List<String> rmItemIds = new ArrayList<>(numProducts);
        for (int p = 0; p < numProducts; p++) {
            prodIds.add(UUID.randomUUID());
            scProdIds.add(UUID.randomUUID());
            rmItemIds.add("RM-ITEM-" + p);
        }

        tx.executeWithoutResult(s -> {
            jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, ?, 'Sec')", secId, "SEC-" + scId.toString().substring(0, 8));
            jdbc.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) VALUES (?, 'Actor', ?, 'hash', ?, ?)",
                    actorId, "u_" + actorId.toString().substring(0, 8), "E_" + actorId.toString().substring(0, 8), DEPT_ID);
            jdbc.batchUpdate("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, ?, ?, ?, 'IN_HOUSE')",
                    new BatchPreparedStatementSetter() {
                        @Override public void setValues(PreparedStatement ps, int i) throws SQLException {
                            ps.setObject(1, opIds.get(i));
                            ps.setString(2, "OP-" + i + "-" + scId.toString().substring(0, 4));
                            ps.setString(3, "Op " + i);
                            ps.setObject(4, secId);
                        }
                        @Override public int getBatchSize() { return opsPerProduct; }
                    });
            jdbc.update("INSERT INTO process_templates (id, code, name, status) VALUES (?, ?, 'Tpl', 'ACTIVE')", tplId, "TPL-" + scId.toString().substring(0, 8));
            jdbc.batchUpdate("INSERT INTO products (id, name, active) VALUES (?, ?, TRUE)",
                    new BatchPreparedStatementSetter() {
                        @Override public void setValues(PreparedStatement ps, int i) throws SQLException {
                            ps.setObject(1, prodIds.get(i));
                            ps.setString(2, "Prod-" + i + "-" + scId.toString().substring(0, 4));
                        }
                        @Override public int getBatchSize() { return numProducts; }
                    });
            jdbc.update("INSERT INTO purchase_orders (id, po_number, source, created_by) VALUES (?, ?, 'MANUAL', ?)",
                    poId, "PO-" + scId.toString().substring(0, 8), actorId);
            jdbc.update("INSERT INTO sc_headers (id, sc_number, po_id, source, status, rm_sc_ref, created_by) VALUES (?, 'SC-DRILL', ?, 'RM', ?, ?, ?)",
                    scId, poId, activeWithPieces ? "ACTIVE" : "DRAFT_INTAKE", "rm-" + scId, actorId);
            jdbc.batchUpdate("INSERT INTO sc_products (id, sc_id, product_id, quantity, rm_item_id) VALUES (?, ?, ?, ?, ?)",
                    new BatchPreparedStatementSetter() {
                        @Override public void setValues(PreparedStatement ps, int i) throws SQLException {
                            ps.setObject(1, scProdIds.get(i));
                            ps.setObject(2, scId);
                            ps.setObject(3, prodIds.get(i));
                            ps.setInt(4, qtyPerProduct);
                            ps.setString(5, rmItemIds.get(i));
                        }
                        @Override public int getBatchSize() { return numProducts; }
                    });

            List<Object[]> stepRows = new ArrayList<>();
            List<UUID> firstOpSteps = new ArrayList<>();
            for (int p = 0; p < numProducts; p++) {
                UUID spId = scProdIds.get(p);
                stepRows.add(new Object[]{UUID.randomUUID(), spId, 1, "DESIGN", null});
                stepRows.add(new Object[]{UUID.randomUUID(), spId, 2, "RM", null});
                for (int o = 0; o < opsPerProduct; o++) {
                    UUID stepId = UUID.randomUUID();
                    stepRows.add(new Object[]{stepId, spId, o + 3, "OPERATION", opIds.get(o)});
                    if (o == 0) {
                        firstOpSteps.add(stepId);
                    }
                }
            }
            jdbc.batchUpdate("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, source_template_id, step_order, node_type, operation_id) VALUES (?, ?, ?, ?, ?, ?, ?)",
                    new BatchPreparedStatementSetter() {
                        @Override public void setValues(PreparedStatement ps, int i) throws SQLException {
                            Object[] r = stepRows.get(i);
                            ps.setObject(1, r[0]);
                            ps.setObject(2, scId);
                            ps.setObject(3, r[1]);
                            ps.setObject(4, tplId);
                            ps.setInt(5, (Integer) r[2]);
                            ps.setString(6, (String) r[3]);
                            ps.setObject(7, r[4]);
                        }
                        @Override public int getBatchSize() { return stepRows.size(); }
                    });

            if (activeWithPieces) {
                JdbcOrderRepository orderRepo = new JdbcOrderRepository(providerOf(jdbc));
                new PieceGenerationService(orderRepo, mock(AuditService.class))
                        .generateForSizeCard(scId, actorId, Instant.now());
            }
        });
        return new Fixture(scId, actorId, scProdIds, rmItemIds);
    }

    private static void setUser(UUID userId, String role) {
        AuthenticatedUser principal = new AuthenticatedUser(userId, "EMP-" + role, List.of(role), false);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, List.of()));
    }

    private static DataSource wrapCountingDataSource(DataSource delegate, AtomicInteger counter) {
        return (DataSource) Proxy.newProxyInstance(
                DataSource.class.getClassLoader(),
                new Class<?>[]{DataSource.class},
                (proxy, method, args) -> {
                    Object result = method.invoke(delegate, args);
                    if ("getConnection".equals(method.getName()) && result instanceof Connection conn) {
                        return Proxy.newProxyInstance(
                                Connection.class.getClassLoader(),
                                new Class<?>[]{Connection.class},
                                (cProxy, cMethod, cArgs) -> {
                                    if ("prepareStatement".equals(cMethod.getName())
                                            || "createStatement".equals(cMethod.getName())) {
                                        counter.incrementAndGet();
                                    }
                                    return cMethod.invoke(conn, cArgs);
                                });
                    }
                    return result;
                });
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> providerOf(T instance) {
        ObjectProvider<T> p = mock(ObjectProvider.class);
        org.mockito.Mockito.lenient().when(p.getIfAvailable()).thenReturn(instance);
        org.mockito.Mockito.lenient().when(p.getIfAvailable(any())).thenReturn(instance);
        return p;
    }
}
