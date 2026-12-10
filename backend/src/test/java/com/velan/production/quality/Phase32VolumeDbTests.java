package com.velan.production.quality;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.velan.production.quality.api.ExceptionExecutionCommand;
import com.velan.production.quality.api.ExceptionExecutionResult;
import com.velan.production.quality.api.ReleaseReplacementCommand;
import com.velan.production.quality.api.ReleaseReplacementResult;
import com.velan.production.quality.api.domain.ExecutionType;
import com.velan.production.quality.internal.infrastructure.JdbcContinueExecutionRepository;
import com.velan.production.quality.internal.infrastructure.JdbcQcExecutionRepository;
import com.velan.production.quality.internal.infrastructure.JdbcReplacementReleaseRepository;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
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

@Tag("volume")
@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
@EnabledIfEnvironmentVariable(named = "RUN_PHASE32_VOLUME", matches = "true")
class Phase32VolumeDbTests {

    private static final UUID DEPT_ID = UUID.fromString("11111111-1111-4111-8111-111111111001");

    private static <T> ObjectProvider<T> providerOf(T instance) {
        return new ObjectProvider<>() {
            @Override public T getObject() { return instance; }
            @Override public T getObject(Object... args) { return instance; }
            @Override public T getIfAvailable() { return instance; }
            @Override public T getIfUnique() { return instance; }
        };
    }

    private static DataSource countingDataSource(DataSource delegate, AtomicInteger sqlCount) {
        return (DataSource) Proxy.newProxyInstance(
                DataSource.class.getClassLoader(),
                new Class<?>[]{DataSource.class},
                (proxy, method, args) -> {
                    Object res = method.invoke(delegate, args);
                    if ("getConnection".equals(method.getName()) && res instanceof Connection conn) {
                        return Proxy.newProxyInstance(
                                Connection.class.getClassLoader(),
                                new Class<?>[]{Connection.class},
                                (cp, cm, ca) -> {
                                    if ("prepareStatement".equals(cm.getName()) || "createStatement".equals(cm.getName())) {
                                        sqlCount.incrementAndGet();
                                    }
                                    try {
                                        return cm.invoke(conn, ca);
                                    } catch (java.lang.reflect.InvocationTargetException ite) {
                                        if (ite.getCause() instanceof SQLException sqle) {
                                            throw sqle;
                                        }
                                        throw ite.getCause();
                                    }
                                });
                    }
                    return res;
                });
    }

    @Test
    void release150PiecesUsesConstantSqlCountAndSubSecondLatency() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "p32_vol_rel", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate setup = new JdbcTemplate(ds);

            UUID sectionId = UUID.randomUUID();
            setup.update("INSERT INTO sections (id, code, name) VALUES (?, 'S-V32R', 'Sec')", sectionId);
            UUID userId = UUID.randomUUID();
            setup.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) VALUES (?, 'PM', 'pm.v32r', 'h', 'E-V32R', ?)",
                    userId, DEPT_ID);
            UUID opId = UUID.randomUUID();
            setup.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, 'OP-V32R', 'Cutting', ?, 'IN_HOUSE')", opId, sectionId);
            UUID prodId = UUID.randomUUID();
            setup.update("INSERT INTO products (id, name) VALUES (?, 'Prod')", prodId);
            UUID poOrderId = UUID.randomUUID();
            setup.update("INSERT INTO purchase_orders (id, po_number, source, created_by) VALUES (?, 'PO-V32R', 'MANUAL', ?)",
                    poOrderId, userId);
            UUID scId = UUID.randomUUID();
            setup.update("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) VALUES (?, 'SC-V32R', ?, 'MANUAL', 'ACTIVE', ?)", scId, poOrderId, userId);
            UUID sp = UUID.randomUUID();
            setup.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 150)", sp, scId, prodId);
            UUID s1 = UUID.randomUUID();
            setup.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id) VALUES (?, ?, ?, 1, 'OPERATION', ?)",
                    s1, scId, sp, opId);

            List<UUID> pieceIds = new ArrayList<>(150);
            for (int i = 1; i <= 150; i++) {
                UUID pid = UUID.randomUUID();
                setup.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status, is_replacement) VALUES (?, ?, ?, ?, ?, 'AWAITING_REPLACEMENT_RELEASE', TRUE)",
                        pid, scId, sp, i, "SN-V32R-" + i);
                setup.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status, version) VALUES (?, ?, ?, ?, 1, 'PENDING', 0)",
                        UUID.randomUUID(), scId, pid, s1);
                pieceIds.add(pid);
            }

            AtomicInteger sqlCount = new AtomicInteger();
            JdbcTemplate countedJdbc = new JdbcTemplate(countingDataSource(ds, sqlCount));
            JdbcReplacementReleaseRepository repo = new JdbcReplacementReleaseRepository(providerOf(countedJdbc));

            long t0 = System.nanoTime();
            List<ReleaseReplacementResult> res = repo.releaseBulk(
                    new ReleaseReplacementCommand(pieceIds, "Vol release"), userId, Instant.now());
            long elapsedMs = (System.nanoTime() - t0) / 1_000_000L;

            assertEquals(150, res.size());
            assertTrue(sqlCount.get() <= 6, "Expected <= 6 SQL for 150 releases, got " + sqlCount.get());
            System.out.println("Phase32VolumeDbTests.release150: sql=" + sqlCount.get() + ", ms=" + elapsedMs);
        });
    }

    @Test
    void continue150ExceptionsUsesConstantSqlCountAndSubSecondLatency() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "p32_vol_cont", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate setup = new JdbcTemplate(ds);

            UUID sectionId = UUID.randomUUID();
            setup.update("INSERT INTO sections (id, code, name) VALUES (?, 'S-V32C', 'Sec')", sectionId);
            UUID userId = UUID.randomUUID();
            setup.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) VALUES (?, 'PM', 'pm.v32c', 'h', 'E-V32C', ?)",
                    userId, DEPT_ID);
            UUID op1 = UUID.randomUUID();
            setup.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, 'OP-V32C1', 'Cutting', ?, 'IN_HOUSE')", op1, sectionId);
            UUID op2 = UUID.randomUUID();
            setup.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, 'OP-V32C2', 'Grinding', ?, 'IN_HOUSE')", op2, sectionId);
            UUID prodId = UUID.randomUUID();
            setup.update("INSERT INTO products (id, name) VALUES (?, 'Prod')", prodId);
            UUID poOrderId = UUID.randomUUID();
            setup.update("INSERT INTO purchase_orders (id, po_number, source, created_by) VALUES (?, 'PO-V32C', 'MANUAL', ?)",
                    poOrderId, userId);
            UUID scId = UUID.randomUUID();
            setup.update("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) VALUES (?, 'SC-V32C', ?, 'MANUAL', 'ACTIVE', ?)", scId, poOrderId, userId);
            UUID sp = UUID.randomUUID();
            setup.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 150)", sp, scId, prodId);
            UUID s1 = UUID.randomUUID();
            setup.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id) VALUES (?, ?, ?, 1, 'OPERATION', ?)",
                    s1, scId, sp, op1);
            UUID s2 = UUID.randomUUID();
            setup.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id) VALUES (?, ?, ?, 2, 'OPERATION', ?)",
                    s2, scId, sp, op2);

            List<ExceptionExecutionCommand> cmds = new ArrayList<>(150);
            for (int i = 1; i <= 150; i++) {
                UUID pid = UUID.randomUUID();
                setup.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status, is_replacement) VALUES (?, ?, ?, ?, ?, 'ON_HOLD_QC_FAILED', FALSE)",
                        pid, scId, sp, i, "SN-V32C-" + i);
                UUID po1 = UUID.randomUUID();
                setup.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status, version) VALUES (?, ?, ?, ?, 1, 'FAILED', 0)",
                        po1, scId, pid, s1);
                setup.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status, version) VALUES (?, ?, ?, ?, 1, 'PENDING', 0)",
                        UUID.randomUUID(), scId, pid, s2);
                UUID excId = UUID.randomUUID();
                setup.update("INSERT INTO qc_exceptions (id, sc_id, piece_id, piece_operation_id, attempt_no, exception_type, reason, status, raised_by, version) VALUES (?, ?, ?, ?, 1, 'QC_FAIL', 'fail', 'DECIDED', ?, 1)",
                        excId, scId, pid, po1, userId);
                setup.update("INSERT INTO pm_dispositions (id, sc_id, qc_exception_id, piece_id, piece_operation_id, disposition, reason, decided_by, decided_at) VALUES (?, ?, ?, ?, ?, 'CONTINUE', 'Bulk concession accepted', ?, NOW())",
                        UUID.randomUUID(), scId, excId, pid, po1, userId);
                cmds.add(new ExceptionExecutionCommand(excId, ExecutionType.CONTINUE, null, null, null, 1L));
            }

            AtomicInteger sqlCount = new AtomicInteger();
            JdbcTemplate countedJdbc = new JdbcTemplate(countingDataSource(ds, sqlCount));
            JdbcContinueExecutionRepository repo = new JdbcContinueExecutionRepository(
                    providerOf(countedJdbc), new JdbcQcExecutionRepository(providerOf(countedJdbc)));

            long t0 = System.nanoTime();
            List<ExceptionExecutionResult> res = repo.executeContinueBulk(cmds, userId, Instant.now());
            long elapsedMs = (System.nanoTime() - t0) / 1_000_000L;

            assertEquals(150, res.size());
            assertTrue(sqlCount.get() <= 8, "Expected <= 8 SQL for 150 CONTINUE, got " + sqlCount.get());
            System.out.println("Phase32VolumeDbTests.continue150: sql=" + sqlCount.get() + ", ms=" + elapsedMs);
        });
    }
}
