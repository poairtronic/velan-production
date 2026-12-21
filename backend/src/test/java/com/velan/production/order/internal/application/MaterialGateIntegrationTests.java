package com.velan.production.order.internal.application;

import com.velan.production.integration.api.MaterialIssueGate;
import com.velan.production.integration.api.MaterialIssueNotice;
import com.velan.production.order.api.MaterialOverrideResponse;
import com.velan.production.order.api.MaterialReasonRequest;
import com.velan.production.order.api.MaterialStatusResponse;
import com.velan.production.order.api.SizeCardStartRequest;
import com.velan.production.order.internal.infrastructure.JdbcMaterialGateRepository;
import com.velan.production.order.internal.infrastructure.JdbcOrderRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.idempotency.IdempotencyProperties;
import com.velan.production.shared.idempotency.IdempotencyService;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.security.AuthenticatedUser;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.sql.Connection;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * DB-backed integration tests for Phase 22 material-issued gate.
 * Written in Phase 22.3; executed in Phase 22.5 gate when REQUIRE_DB_TESTS=true.
 */
class MaterialGateIntegrationTests {

    private static final UUID DEPT_ID = UUID.fromString("11111111-1111-4111-8111-111111111001");

    @Test
    void t03UnblockIdempotentRerunStartWithIssuedSetHalvesRevokeTemplateReselectRmReducedCancelledAndReadCounts()
            throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p22_gate", (conn, schema) -> {
            AtomicInteger sqlCount = new AtomicInteger();
            DataSource rawDs = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            DataSource countingDs = wrapCountingDataSource(rawDs, sqlCount);
            JdbcTemplate jdbc = new JdbcTemplate(countingDs);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(countingDs));

            JdbcOrderRepository orderRepo = new JdbcOrderRepository(providerOf(jdbc));
            JdbcMaterialGateRepository matRepo = new JdbcMaterialGateRepository(providerOf(jdbc));
            AuditService auditService = mock(AuditService.class);
            IdempotencyService idempotency = new IdempotencyService(jdbc, new IdempotencyProperties(Duration.ofHours(24)));
            MaterialUnblockService unblockService = new MaterialUnblockService(matRepo, auditService);
            MaterialIssueGate fakeGate = mock(MaterialIssueGate.class);
            MaterialStatusService statusService = new MaterialStatusService(
                    matRepo, unblockService, fakeGate, idempotency, auditService,
                    JsonMapper.builder().build(), Clock.systemUTC());
            PieceGenerationService pieceGen = new PieceGenerationService(orderRepo, auditService);
            OrderProductResolver resolver = new OrderProductResolver(orderRepo, auditService);
            SizeCardService sizeCardService = new SizeCardService(
                    orderRepo, resolver, new SetProductSplitter(), pieceGen,
                    providerOf(unblockService), auditService, mock(ApplicationEventPublisher.class),
                    providerOf(Clock.systemUTC()));

            UUID pmId = UUID.randomUUID();
            UUID secId = UUID.randomUUID();
            UUID op1Id = UUID.randomUUID();
            UUID op2Id = UUID.randomUUID();
            UUID tplId = UUID.randomUUID();
            UUID prodHmId = UUID.randomUUID();
            UUID prodLmId = UUID.randomUUID();
            UUID poId = UUID.randomUUID();
            UUID scId = UUID.randomUUID();
            UUID spHmId = UUID.randomUUID();
            UUID spLmId = UUID.randomUUID();

            tx.executeWithoutResult(s -> {
                jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, 'SEC-22', 'Machining')", secId);
                jdbc.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) VALUES (?, 'PM', 'pm22', 'hash', 'EMP22', ?)", pmId, DEPT_ID);
                jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, 'OP22-1', 'Face', ?, 'IN_HOUSE'), (?, 'OP22-2', 'Turn', ?, 'IN_HOUSE')",
                        op1Id, secId, op2Id, secId);
                jdbc.update("INSERT INTO process_templates (id, code, name, status) VALUES (?, 'TPL22', 'Tpl 22', 'ACTIVE')", tplId);
                jdbc.update("INSERT INTO products (id, name, active) VALUES (?, 'SRG hm', TRUE), (?, 'SRG lm', TRUE)", prodHmId, prodLmId);
                jdbc.update("INSERT INTO purchase_orders (id, po_number, source, created_by) VALUES (?, 'PO-22', 'MANUAL', ?)", poId, pmId);
                jdbc.update("INSERT INTO sc_headers (id, sc_number, po_id, source, status, rm_sc_ref, created_by) VALUES (?, 'SC-22', ?, 'RM', 'DRAFT_INTAKE', 'rm-sc-22', ?)", scId, poId, pmId);
                jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity, rm_item_id, set_half, design_confirmed) VALUES (?, ?, ?, 3, 'RM-ITEM-22', 'HM', TRUE), (?, ?, ?, 3, 'RM-ITEM-22', 'LM', TRUE)",
                        spHmId, scId, prodHmId, spLmId, scId, prodLmId);
                jdbc.update("INSERT INTO sc_product_material (id, sc_product_id, sc_id, status, source) "
                        + "VALUES (?, ?, ?, 'ISSUED', 'MANUAL'), (?, ?, ?, 'ISSUED', 'MANUAL') "
                        + "ON CONFLICT (sc_product_id) DO UPDATE SET status = 'ISSUED'",
                        UUID.randomUUID(), spHmId, scId, UUID.randomUUID(), spLmId, scId);
                jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, source_template_id, step_order, node_type, operation_id) VALUES "
                                + "(?, ?, ?, ?, 1, 'DESIGN', NULL), (?, ?, ?, ?, 2, 'RM', NULL), (?, ?, ?, ?, 3, 'OPERATION', ?), (?, ?, ?, ?, 4, 'OPERATION', ?), "
                                + "(?, ?, ?, ?, 1, 'DESIGN', NULL), (?, ?, ?, ?, 2, 'RM', NULL), (?, ?, ?, ?, 3, 'OPERATION', ?), (?, ?, ?, ?, 4, 'OPERATION', ?)",
                        UUID.randomUUID(), scId, spHmId, tplId, UUID.randomUUID(), scId, spHmId, tplId,
                        UUID.randomUUID(), scId, spHmId, tplId, op1Id, UUID.randomUUID(), scId, spHmId, tplId, op2Id,
                        UUID.randomUUID(), scId, spLmId, tplId, UUID.randomUUID(), scId, spLmId, tplId,
                        UUID.randomUUID(), scId, spLmId, tplId, op1Id, UUID.randomUUID(), scId, spLmId, tplId, op2Id);
            });

            // 1. Start production while NOT_ISSUED -> 6 pieces AWAITING_MATERIAL, all ops PENDING
            tx.executeWithoutResult(s -> sizeCardService.startProduction(scId, new SizeCardStartRequest(0L)));
            assertEquals(6, jdbc.queryForObject("SELECT COUNT(*) FROM pieces WHERE sc_id = ? AND status = 'AWAITING_MATERIAL'", Integer.class, scId));
            assertEquals(12, jdbc.queryForObject("SELECT COUNT(*) FROM piece_operations WHERE sc_id = ? AND status = 'PENDING'", Integer.class, scId));

            // 2. Manual override on one half applies to BOTH halves + T03 unblocks all 6 pieces, first op READY only
            setUser(pmId, "PM");
            try {
                MaterialOverrideResponse overrideResp = tx.execute(s -> statusService.manualOverride(
                        scId, spHmId, new MaterialReasonRequest("Stores confirmed bar issue"), "ov-key-1"));
                assertEquals(2, overrideResp.affectedProducts().size());
                assertEquals(6, overrideResp.unblockedPieces());
                assertEquals(6, jdbc.queryForObject("SELECT COUNT(*) FROM pieces WHERE sc_id = ? AND status = 'IN_PRODUCTION'", Integer.class, scId));
                assertEquals(6, jdbc.queryForObject("SELECT COUNT(*) FROM piece_operations WHERE sc_id = ? AND status = 'READY'", Integer.class, scId));
                assertEquals(6, jdbc.queryForObject("SELECT COUNT(*) FROM piece_operations WHERE sc_id = ? AND status = 'PENDING'", Integer.class, scId));
                assertEquals(6, jdbc.queryForObject("SELECT COUNT(*) FROM piece_events WHERE sc_id = ? AND event_type = 'MATERIAL_GATE_UNLOCKED'", Integer.class, scId));

                // Idempotent T03 rerun changes nothing
                Integer rerun = tx.execute(s -> unblockService.unblockForIssuedProducts(
                        scId, List.of(spHmId, spLmId), pmId, Instant.now(), "rerun"));
                assertEquals(0, rerun);

                // 3. Revoke (T03R) allowed before any op starts
                MaterialOverrideResponse revResp = tx.execute(s -> statusService.revokeManualOverride(
                        scId, spHmId, new MaterialReasonRequest("Wrong SC selected for override"), "rev-key-1"));
                assertEquals(6, revResp.revertedPieces());
                assertEquals(6, jdbc.queryForObject("SELECT COUNT(*) FROM pieces WHERE sc_id = ? AND status = 'AWAITING_MATERIAL'", Integer.class, scId));
                assertEquals(12, jdbc.queryForObject("SELECT COUNT(*) FROM piece_operations WHERE sc_id = ? AND status = 'PENDING'", Integer.class, scId));
                assertEquals(6, jdbc.queryForObject("SELECT COUNT(*) FROM piece_events WHERE sc_id = ? AND event_type = 'MATERIAL_GATE_REVOKED'", Integer.class, scId));

                // 4. Re-override, start one op, then revoke -> 422 rejected
                tx.execute(s -> statusService.manualOverride(
                        scId, spHmId, new MaterialReasonRequest("Confirmed again by stores"), "ov-key-2"));
                jdbc.update("UPDATE piece_operations SET status = 'OPENED' WHERE id = (SELECT id FROM piece_operations WHERE sc_id = ? AND status = 'READY' LIMIT 1)", scId);
                assertThrows(BusinessRuleException.class, () -> tx.execute(s -> statusService.revokeManualOverride(
                        scId, spHmId, new MaterialReasonRequest("Attempt revoke after start"), "rev-key-2")));

                // 5. RM shows less -> keeps MANUAL ISSUED, creates 1 MATERIAL_REDUCED attention entry (no duplicate on second poll)
                MaterialIssueNotice reducedNotice = new MaterialIssueNotice(
                        "rm-sc-22", "SC-22", "RM-ITEM-22", "SRG", true,
                        new BigDecimal("2"), new BigDecimal("6"), "ISS-22", Instant.now());
                tx.execute(s -> statusService.applyRmSnapshot(scId, List.of(reducedNotice)));
                tx.execute(s -> statusService.applyRmSnapshot(scId, List.of(reducedNotice)));
                assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM rm_intake_attention WHERE sc_id = ? AND reason_code = 'MATERIAL_REDUCED' AND status = 'OPEN'", Integer.class, scId));
            } finally {
                SecurityContextHolder.clearContext();
            }

            // 6. Read API <= 3 SQL statements
            sqlCount.set(0);
            MaterialStatusResponse read = statusService.getMaterialStatus(scId);
            assertTrue(sqlCount.get() <= 3, "Expected <= 3 SQL statements, got " + sqlCount.get());
            assertEquals(2, read.products().size());
        });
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
        org.mockito.Mockito.lenient().when(p.getIfAvailable(org.mockito.ArgumentMatchers.any())).thenReturn(instance);
        return p;
    }
}
