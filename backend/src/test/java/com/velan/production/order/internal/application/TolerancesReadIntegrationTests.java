package com.velan.production.order.internal.application;

import com.velan.production.order.api.PieceOperationTolerancesResponse;
import com.velan.production.order.api.ProductTolerancesResponse;
import com.velan.production.order.api.ToleranceParameterResponse;
import com.velan.production.order.internal.infrastructure.JdbcOrderRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * DB-backed integration tests for Phase 21.2 tolerance read API.
 * Written in Phase 21.2; executed in Phase 21 gate when REQUIRE_DB_TESTS=true.
 */
class TolerancesReadIntegrationTests {

    @Test
    void readsCommittedMixedTolerancesMissingValuesPieceOpCancelledSc404AndSqlCounts() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p21_tol_read", (conn, schema) -> {
            AtomicInteger sqlCount = new AtomicInteger();
            DataSource countingDs = wrapCountingDataSource(
                    DatabaseTestSupport.getSharedDataSource(cfg, schema), sqlCount);
            JdbcTemplate jdbc = new JdbcTemplate(countingDs);
            OrderRepository repo = new JdbcOrderRepository(providerOf(jdbc));
            TolerancesReadService service = new TolerancesReadService(repo);

            UUID deptId = UUID.fromString("11111111-1111-4111-8111-111111111001");
            UUID secId = UUID.randomUUID();
            UUID opId = UUID.randomUUID();
            UUID prodId = UUID.randomUUID();
            UUID scActiveId = UUID.randomUUID();
            UUID spCommittedId = UUID.randomUUID();
            UUID spMissingId = UUID.randomUUID();
            UUID scCancelledId = UUID.randomUUID();
            UUID spCancelledId = UUID.randomUUID();

            jdbc.update("INSERT INTO sections (id, code, name, department_id) VALUES (?, 'SEC-21', 'Machining', ?)", secId, deptId);
            jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, 'OP-21', 'Grind', ?, 'IN_HOUSE')", opId, secId);
            jdbc.update("INSERT INTO products (id, name, active) VALUES (?, 'Spindle', TRUE)", prodId);

            jdbc.update("INSERT INTO sc_headers (id, sc_number, source, status, created_by) VALUES (?, 'SC-21-ACT', 'MANUAL', 'ACTIVE', ?)",
                    scActiveId, AuditService.SYSTEM_ACTOR_ID);
            jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 5)",
                    spCommittedId, scActiveId, prodId);

            // Product 1: DESIGN COMPLETED, 1 static + 1 committed dynamic
            UUID designStep1 = UUID.randomUUID();
            UUID opStep1 = UUID.randomUUID();
            UUID staticParam1 = UUID.randomUUID();
            UUID dynParam1 = UUID.randomUUID();
            jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, is_extra_process) VALUES (?, ?, ?, 1, 'DESIGN', FALSE)",
                    designStep1, scActiveId, spCommittedId);
            jdbc.update("INSERT INTO sc_product_node_statuses (id, sc_id, sc_product_id, snapshot_step_id, node_status, updated_by) VALUES (?, ?, ?, ?, 'COMPLETED', ?)",
                    UUID.randomUUID(), scActiveId, spCommittedId, designStep1, AuditService.SYSTEM_ACTOR_ID);
            jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id, is_extra_process) VALUES (?, ?, ?, 2, 'OPERATION', ?, FALSE)",
                    opStep1, scActiveId, spCommittedId, opId);
            jdbc.update("INSERT INTO sc_product_step_parameters (id, sc_id, sc_product_id, snapshot_step_id, code, name, kind, data_type, unit, expected_numeric, param_order) VALUES (?, ?, ?, ?, 'LEN', 'Length', 'STATIC', 'NUMERIC', 'mm', 50.2500, 1)",
                    staticParam1, scActiveId, spCommittedId, opStep1);
            jdbc.update("INSERT INTO sc_product_step_parameters (id, sc_id, sc_product_id, snapshot_step_id, code, name, kind, data_type, unit, param_order) VALUES (?, ?, ?, ?, 'OD', 'Outer Dia', 'DYNAMIC', 'NUMERIC', 'mm', 2)",
                    dynParam1, scActiveId, spCommittedId, opStep1);
            jdbc.update("INSERT INTO sc_product_dynamic_values (id, sc_id, sc_product_id, snapshot_step_id, step_parameter_id, min_value, target_value, max_value, updated_by) VALUES (?, ?, ?, ?, ?, 19.9500, 20.0000, 20.0500, ?)",
                    UUID.randomUUID(), scActiveId, spCommittedId, opStep1, dynParam1, AuditService.SYSTEM_ACTOR_ID);

            UUID pieceId = UUID.randomUUID();
            UUID pieceOpId = UUID.randomUUID();
            jdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status) VALUES (?, ?, ?, 1, 'SC-21-ACT/Spindle/001', 'IN_PRODUCTION')",
                    pieceId, scActiveId, spCommittedId);
            jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) VALUES (?, ?, ?, ?, 1, 'READY')",
                    pieceOpId, scActiveId, pieceId, opStep1);

            // Product 2: no dynamic values uploaded yet (missing=true, designStatus=PENDING)
            UUID prod2Id = UUID.randomUUID();
            UUID opStep2 = UUID.randomUUID();
            jdbc.update("INSERT INTO products (id, name, active) VALUES (?, 'Collar', TRUE)", prod2Id);
            jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 3)",
                    spMissingId, scActiveId, prod2Id);
            jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id, is_extra_process) VALUES (?, ?, ?, 1, 'OPERATION', ?, FALSE)",
                    opStep2, scActiveId, spMissingId, opId);
            jdbc.update("INSERT INTO sc_product_step_parameters (id, sc_id, sc_product_id, snapshot_step_id, code, name, kind, data_type, unit, param_order) VALUES (?, ?, ?, ?, 'ID', 'Inner Dia', 'DYNAMIC', 'NUMERIC', 'mm', 1)",
                    UUID.randomUUID(), scActiveId, spMissingId, opStep2);

            // Cancelled SC: must remain readable
            jdbc.update("INSERT INTO sc_headers (id, sc_number, source, status, created_by) VALUES (?, 'SC-21-CAN', 'MANUAL', 'CANCELLED', ?)",
                    scCancelledId, AuditService.SYSTEM_ACTOR_ID);
            jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 2)",
                    spCancelledId, scCancelledId, prodId);

            sqlCount.set(0);
            ProductTolerancesResponse committed = service.getProductTolerances(scActiveId, spCommittedId);
            assertTrue(sqlCount.get() <= 3, "Product tolerances must execute at most 3 SQL statements");
            assertEquals("COMPLETED", committed.designStatus());
            assertEquals(0, committed.missingDynamicCount());
            assertEquals(1, committed.steps().size());
            ToleranceParameterResponse pStatic = committed.steps().get(0).parameters().get(0);
            ToleranceParameterResponse pDyn = committed.steps().get(0).parameters().get(1);
            assertEquals("50.2500", pStatic.staticValue().toPlainString());
            assertEquals("19.9500", pDyn.min().toPlainString());
            assertEquals("20.0000", pDyn.target().toPlainString());
            assertEquals("20.0500", pDyn.max().toPlainString());
            assertFalse(pDyn.missing());

            ProductTolerancesResponse missing = service.getProductTolerances(scActiveId, spMissingId);
            assertEquals("PENDING", missing.designStatus());
            assertEquals(1, missing.missingDynamicCount());
            assertNull(missing.steps().get(0).parameters().get(0).target());
            assertTrue(missing.steps().get(0).parameters().get(0).missing());

            sqlCount.set(0);
            PieceOperationTolerancesResponse poResp = service.getPieceOperationTolerances(pieceOpId);
            assertTrue(sqlCount.get() <= 2, "Piece-operation tolerances must execute at most 2 SQL statements");
            assertEquals("SC-21-ACT/Spindle/001", poResp.serialNumber());
            assertEquals(2, poResp.parameters().size());

            ProductTolerancesResponse cancelled = service.getProductTolerances(scCancelledId, spCancelledId);
            assertEquals(spCancelledId, cancelled.scProductId());

            assertThrows(NotFoundException.class,
                    () -> service.getProductTolerances(scCancelledId, spCommittedId));
            assertThrows(NotFoundException.class,
                    () -> service.getPieceOperationTolerances(UUID.randomUUID()));
        });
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

    private static <T> ObjectProvider<T> providerOf(T instance) {
        return new ObjectProvider<>() {
            @Override public T getObject() { return instance; }
            @Override public T getObject(Object... args) { return instance; }
            @Override public T getIfAvailable() { return instance; }
            @Override public T getIfUnique() { return instance; }
        };
    }
}
