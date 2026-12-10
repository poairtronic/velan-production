package com.velan.production.quality;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.velan.production.quality.api.ExceptionExecutionCommand;
import com.velan.production.quality.api.domain.ExecutionType;
import com.velan.production.quality.internal.domain.ExceptionExecutionRepository.RejectAndRestartOutcome;
import com.velan.production.quality.internal.infrastructure.JdbcExceptionExecutionRepository;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import java.io.PrintWriter;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;
import javax.sql.DataSource;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Tag("volume")
@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
@EnabledIfEnvironmentVariable(named = "RUN_PHASE30_VOLUME", matches = "true")
class Phase30VolumeDbTests {

    private static final UUID DEPT_ID = UUID.fromString("11111111-1111-4111-8111-111111111001");

    private static <T> ObjectProvider<T> providerOf(T instance) {
        return new ObjectProvider<>() {
            @Override public T getObject() { return instance; }
            @Override public T getObject(Object... args) { return instance; }
            @Override public T getIfAvailable() { return instance; }
            @Override public T getIfUnique() { return instance; }
        };
    }

    @Test
    void bulkRejectAndRestartOneVs150HasConstant10SqlCount() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "p30_vol", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate setupJdbc = new JdbcTemplate(ds);

            UUID sectionId = insertSection(setupJdbc);
            UUID userId = insertUser(setupJdbc);
            UUID opInHouseId = insertOperation(setupJdbc, sectionId, "IN_HOUSE");
            UUID opQcId = insertOperation(setupJdbc, sectionId, "QC");
            UUID prod1Id = insertProduct(setupJdbc);
            UUID prod2Id = insertProduct(setupJdbc);
            UUID scId = insertScHeader(setupJdbc, userId, "SC-P30-VOL");
            UUID scProdOne = insertScProduct(setupJdbc, scId, prod1Id, 10);
            UUID scProd150 = insertScProduct(setupJdbc, scId, prod2Id, 150);

            List<ExceptionExecutionCommand> oneCmd = seedDecidedExceptions(
                    setupJdbc, userId, scId, scProdOne, opInHouseId, opQcId, "SC-P30-VOL-ONE", 1);
            List<ExceptionExecutionCommand> bulkCmds = seedDecidedExceptions(
                    setupJdbc, userId, scId, scProd150, opInHouseId, opQcId, "SC-P30-VOL-150", 150);

            AtomicInteger sqlCount = new AtomicInteger(0);
            DataSource countingDs = wrapCountingDataSource(ds, sqlCount);
            JdbcExceptionExecutionRepository repo = new JdbcExceptionExecutionRepository(providerOf(new JdbcTemplate(countingDs)));
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(countingDs));

            Instant now = Instant.parse("2026-12-09T10:00:00Z");

            sqlCount.set(0);
            long t1Start = System.nanoTime();
            List<RejectAndRestartOutcome> oneOut = tx.execute(status ->
                    repo.executeRejectAndRestartBulkWithContext(oneCmd, userId, now));
            long t1Ms = (System.nanoTime() - t1Start) / 1_000_000L;
            int sqlForOne = sqlCount.get();
            assertEquals(1, oneOut.size());

            sqlCount.set(0);
            long t150Start = System.nanoTime();
            List<RejectAndRestartOutcome> bulkOut = tx.execute(status ->
                    repo.executeRejectAndRestartBulkWithContext(bulkCmds, userId, now));
            long t150Ms = (System.nanoTime() - t150Start) / 1_000_000L;
            int sqlFor150 = sqlCount.get();
            assertEquals(150, bulkOut.size());

            System.out.printf(
                    "[Phase30VolumeDbTests] N=1: %d SQL, %d ms | N=150: %d SQL, %d ms%n",
                    sqlForOne, t1Ms, sqlFor150, t150Ms);

            assertEquals(11, sqlForOne);
            assertEquals(11, sqlFor150);
            assertEquals(sqlForOne, sqlFor150);
        });
    }

    private static List<ExceptionExecutionCommand> seedDecidedExceptions(
            JdbcTemplate jdbc,
            UUID userId,
            UUID scId,
            UUID scProductId,
            UUID opInHouseId,
            UUID opQcId,
            String prefix,
            int count) {
        UUID stepOp = insertSnapshotStep(jdbc, scId, scProductId, 1, "OPERATION", opInHouseId);
        UUID stepQc = insertSnapshotStep(jdbc, scId, scProductId, 2, "QC", opQcId);
        List<ExceptionExecutionCommand> cmds = new ArrayList<>(count);
        for (int i = 1; i <= count; i++) {
            UUID pieceId = UUID.randomUUID();
            String serialNumber = prefix + "-P" + String.format("%03d", i);
            jdbc.update("""
                    INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status, is_replacement)
                    VALUES (?, ?, ?, ?, ?, 'ON_HOLD_QC_FAILED', FALSE)
                    """, pieceId, scId, scProductId, i, serialNumber);
            UUID op1 = UUID.randomUUID();
            UUID op2 = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO piece_operations
                      (id, sc_id, piece_id, snapshot_step_id, attempt_no, status, version)
                    VALUES (?, ?, ?, ?, 1, 'FAILED', 0)
                    """, op1, scId, pieceId, stepOp);
            jdbc.update("""
                    INSERT INTO piece_operations
                      (id, sc_id, piece_id, snapshot_step_id, attempt_no, status, version)
                    VALUES (?, ?, ?, ?, 1, 'PENDING', 0)
                    """, op2, scId, pieceId, stepQc);
            UUID excId = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO qc_exceptions
                      (id, sc_id, piece_id, piece_operation_id, attempt_no, exception_type, reason, status, ecr_status, raised_by, version)
                    VALUES (?, ?, ?, ?, 1, 'QC_FAIL', 'volume fail', 'DECIDED', 'PENDING', ?, 0)
                    """, excId, scId, pieceId, op1, userId);
            jdbc.update("""
                    INSERT INTO pm_dispositions
                      (id, sc_id, qc_exception_id, piece_id, piece_operation_id, disposition, reason, decided_by)
                    VALUES (?, ?, ?, ?, ?, 'REJECT_AND_RESTART', 'volume decision', ?)
                    """, UUID.randomUUID(), scId, excId, pieceId, op1, userId);

            cmds.add(new ExceptionExecutionCommand(
                    excId,
                    ExecutionType.REJECT_AND_RESTART,
                    null,
                    null,
                    null,
                    0L));
        }
        return cmds;
    }

    private static DataSource wrapCountingDataSource(DataSource delegate, AtomicInteger counter) {
        return new DataSource() {
            @Override
            public Connection getConnection() throws SQLException {
                return wrapConnection(delegate.getConnection(), counter);
            }

            @Override
            public Connection getConnection(String username, String password) throws SQLException {
                return wrapConnection(delegate.getConnection(username, password), counter);
            }

            @Override public PrintWriter getLogWriter() throws SQLException { return delegate.getLogWriter(); }
            @Override public void setLogWriter(PrintWriter out) throws SQLException { delegate.setLogWriter(out); }
            @Override public void setLoginTimeout(int seconds) throws SQLException { delegate.setLoginTimeout(seconds); }
            @Override public int getLoginTimeout() throws SQLException { return delegate.getLoginTimeout(); }
            @Override public Logger getParentLogger() { return Logger.getLogger(Logger.GLOBAL_LOGGER_NAME); }
            @Override public <T> T unwrap(Class<T> iface) throws SQLException { return delegate.unwrap(iface); }
            @Override public boolean isWrapperFor(Class<?> iface) throws SQLException { return delegate.isWrapperFor(iface); }
        };
    }

    private static Connection wrapConnection(Connection conn, AtomicInteger counter) {
        return (Connection) Proxy.newProxyInstance(
                Connection.class.getClassLoader(),
                new Class<?>[] { Connection.class },
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("prepareStatement".equals(name) || "createStatement".equals(name)) {
                        counter.incrementAndGet();
                    }
                    return method.invoke(conn, args);
                });
    }

    private static UUID insertSection(JdbcTemplate jdbc) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, ?, 'Sec')",
                id, "S-" + id.toString().substring(0, 6));
        return id;
    }

    private static UUID insertUser(JdbcTemplate jdbc) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) VALUES (?, 'PM', ?, 'h', ?, ?)",
                id, "pm." + id.toString().substring(0, 8), "EMP-" + id.toString().substring(0, 6), DEPT_ID);
        return id;
    }

    private static UUID insertOperation(JdbcTemplate jdbc, UUID sectionId, String kind) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, ?, 'Op', ?, ?)",
                id, "OP-" + id.toString().substring(0, 6), sectionId, kind);
        return id;
    }

    private static UUID insertProduct(JdbcTemplate jdbc) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO products (id, name) VALUES (?, ?)",
                id, "Prod-" + id.toString().substring(0, 6));
        return id;
    }

    private static UUID insertScHeader(JdbcTemplate jdbc, UUID userId, String scNumber) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO sc_headers (id, sc_number, source, status, created_by) VALUES (?, ?, 'MANUAL', 'ACTIVE', ?)",
                id, scNumber, userId);
        return id;
    }

    private static UUID insertScProduct(JdbcTemplate jdbc, UUID scId, UUID productId, int qty) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, ?)",
                id, scId, productId, qty);
        return id;
    }

    private static UUID insertSnapshotStep(
            JdbcTemplate jdbc, UUID scId, UUID scProductId, int stepOrder, String nodeType, UUID opId) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO sc_product_template_steps
                  (id, sc_id, sc_product_id, step_order, node_type, operation_id, is_extra_process, scoped_piece_id)
                VALUES (?, ?, ?, ?, ?, ?, FALSE, NULL)
                """, id, scId, scProductId, stepOrder, nodeType, opId);
        return id;
    }
}
