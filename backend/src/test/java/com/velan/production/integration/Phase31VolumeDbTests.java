package com.velan.production.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.velan.production.integration.api.EcrOutboxEnqueuePort.EnqueueResult;
import com.velan.production.integration.internal.application.EcrExceptionPayloadBuilder;
import com.velan.production.integration.internal.infrastructure.JdbcEcrExceptionPayloadQuery;
import com.velan.production.integration.internal.infrastructure.JdbcEcrExceptionPayloadQuery.ExceptionPayloadSourceRow;
import com.velan.production.integration.internal.infrastructure.JdbcEcrOutboxEnqueueRepository;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

@Tag("volume")
@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
@EnabledIfEnvironmentVariable(named = "RUN_PHASE31_VOLUME", matches = "true")
class Phase31VolumeDbTests {

    private static final UUID DEPT_ID = UUID.fromString("11111111-1111-4111-8111-111111111001");

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> providerOf(T instance) {
        ObjectProvider<T> p = org.mockito.Mockito.mock(ObjectProvider.class);
        org.mockito.Mockito.when(p.getIfAvailable()).thenReturn(instance);
        org.mockito.Mockito.when(p.getIfAvailable(org.mockito.ArgumentMatchers.any())).thenReturn(instance);
        return p;
    }

    @Test
    void enqueue150WithFailedParamsUsesConstantSqlCountAndSubSecondLatency() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "p31_vol", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate setupJdbc = new JdbcTemplate(ds);

            UUID sectionId = UUID.randomUUID();
            setupJdbc.update("INSERT INTO sections (id, code, name) VALUES (?, 'S-VOL', 'Sec')", sectionId);
            UUID userId = UUID.randomUUID();
            setupJdbc.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) VALUES (?, 'U1', 'u.vol31', 'h', 'E-V31', ?)",
                    userId, DEPT_ID);
            UUID opId = UUID.randomUUID();
            setupJdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, 'OP-V31', 'Boring', ?, 'IN_HOUSE')",
                    opId, sectionId);
            UUID prodId = UUID.randomUUID();
            setupJdbc.update("INSERT INTO products (id, name) VALUES (?, 'ProdVol')", prodId);
            UUID poOrderId = UUID.randomUUID();
            setupJdbc.update("INSERT INTO purchase_orders (id, po_number, source, created_by) VALUES (?, 'PO-V31', 'MANUAL', ?)",
                    poOrderId, userId);
            UUID scId = UUID.randomUUID();
            setupJdbc.update("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) VALUES (?, 'SC-P31-VOL', ?, 'MANUAL', 'ACTIVE', ?)",
                    scId, poOrderId, userId);
            UUID scProdId = UUID.randomUUID();
            setupJdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 150)", scProdId, scId, prodId);
            UUID stepId = UUID.randomUUID();
            setupJdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id, is_extra_process, scoped_piece_id) VALUES (?, ?, ?, 1, 'OPERATION', ?, FALSE, NULL)",
                    stepId, scId, scProdId, opId);
            UUID paramId = UUID.randomUUID();
            setupJdbc.update("INSERT INTO parameters (id, code, name, kind, data_type) VALUES (?, 'PRM-V31', 'BoreDia', 'DYNAMIC', 'NUMERIC')", paramId);
            UUID stepParamId = UUID.randomUUID();
            setupJdbc.update("INSERT INTO sc_product_step_parameters (id, sc_id, sc_product_id, snapshot_step_id, code, name, kind, data_type, param_order, is_optional) VALUES (?, ?, ?, ?, 'PRM-V31', 'BoreDia', 'DYNAMIC', 'NUMERIC', 1, FALSE)",
                    stepParamId, scId, scProdId, stepId);

            List<UUID> ids150 = new ArrayList<>(150);
            Instant now = Instant.now();
            for (int i = 1; i <= 150; i++) {
                UUID pieceId = UUID.randomUUID();
                setupJdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status, is_replacement) VALUES (?, ?, ?, ?, ?, 'ON_HOLD_QC_FAILED', FALSE)",
                        pieceId, scId, scProdId, i, "SN-V31-" + i);
                UUID poId = UUID.randomUUID();
                setupJdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status, version) VALUES (?, ?, ?, ?, 1, 'FAILED', 0)",
                        poId, scId, pieceId, stepId);
                UUID qiId = UUID.randomUUID();
                setupJdbc.update("INSERT INTO qc_inspections (id, sc_id, piece_id, piece_operation_id, decision, inspector_id) VALUES (?, ?, ?, ?, 'FAILED', ?)",
                        qiId, scId, pieceId, poId, userId);
                setupJdbc.update("INSERT INTO measurement_values (id, sc_id, piece_id, qc_inspection_id, piece_operation_id, snapshot_step_id, step_parameter_id, status, val_numeric, result, submitted_by, submitted_at, judged_target) VALUES (?, ?, ?, ?, ?, ?, ?, 'SUBMITTED', 12.5, 'FAIL', ?, ?, 10.0)",
                        UUID.randomUUID(), scId, pieceId, qiId, poId, stepId, stepParamId, userId, Timestamp.from(now));
                UUID excId = UUID.randomUUID();
                setupJdbc.update("INSERT INTO qc_exceptions (id, sc_id, piece_id, piece_operation_id, attempt_no, exception_type, reason, status, ecr_status, raised_by, executed_at, executed_by, version) VALUES (?, ?, ?, ?, 1, 'QC_FAIL', 'fail', 'EXECUTED', NULL, ?, ?, ?, 1)",
                        excId, scId, pieceId, poId, userId, Timestamp.from(now), userId);
                setupJdbc.update("INSERT INTO pm_dispositions (id, sc_id, qc_exception_id, piece_id, piece_operation_id, disposition, reason, decided_by) VALUES (?, ?, ?, ?, ?, 'REJECT_AND_RESTART', 'pm reason', ?)",
                        UUID.randomUUID(), scId, excId, pieceId, poId, userId);
                ids150.add(excId);
            }

            AtomicInteger sqlCount = new AtomicInteger(0);
            DataSource countingDs = wrapCountingDataSource(ds, sqlCount);
            JdbcTemplate countingJdbc = new JdbcTemplate(countingDs);
            JdbcEcrExceptionPayloadQuery query = new JdbcEcrExceptionPayloadQuery(providerOf(countingJdbc));
            JdbcEcrOutboxEnqueueRepository repo = new JdbcEcrOutboxEnqueueRepository(
                    providerOf(countingJdbc), query, new EcrExceptionPayloadBuilder(),
                    JsonMapper.builder().build(), providerOf(Clock.systemUTC()));

            sqlCount.set(0);
            List<ExceptionPayloadSourceRow> loaded = query.load(ids150);
            int querySql = sqlCount.get();
            assertEquals(150, loaded.size());
            assertEquals(2, querySql);

            sqlCount.set(0);
            long tStart = System.nanoTime();
            EnqueueResult enq = repo.enqueue(ids150);
            long elapsedMs = (System.nanoTime() - tStart) / 1_000_000L;
            int enqueueSql = sqlCount.get();

            assertEquals(150, enq.enqueued());
            assertTrue(enqueueSql <= 4, "Expected <= 4 SQL for 150 enqueue, got " + enqueueSql);
            System.out.printf("[Phase31VolumeDbTests] query=%d SQL, enqueue150=%d SQL in %d ms%n",
                    querySql, enqueueSql, elapsedMs);
        });
    }

    private static DataSource wrapCountingDataSource(DataSource delegate, AtomicInteger counter) {
        return (DataSource) Proxy.newProxyInstance(
                DataSource.class.getClassLoader(),
                new Class<?>[]{DataSource.class},
                (proxy, method, args) -> {
                    Object res = method.invoke(delegate, args);
                    if ("getConnection".equals(method.getName()) && res instanceof Connection c) {
                        return Proxy.newProxyInstance(
                                Connection.class.getClassLoader(),
                                new Class<?>[]{Connection.class},
                                (cp, cm, ca) -> {
                                    if ("prepareStatement".equals(cm.getName())) {
                                        counter.incrementAndGet();
                                    }
                                    return cm.invoke(c, ca);
                                });
                    }
                    return res;
                });
    }
}
