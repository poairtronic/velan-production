package com.velan.production.quality;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.velan.production.quality.api.AwaitingReplacementReleaseItemResponse;
import com.velan.production.quality.api.ExceptionExecutionCommand;
import com.velan.production.quality.api.domain.ExecutionType;
import com.velan.production.quality.internal.infrastructure.JdbcExceptionExecutionRepository;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.persistence.PageQuery;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class AwaitingReplacementReleaseDbTests {

    private static final UUID DEPT_ID = UUID.fromString("11111111-1111-4111-8111-111111111001");

    private static <T> ObjectProvider<T> providerOf(T instance) {
        return new ObjectProvider<>() {
            @Override public T getObject() { return instance; }
            @Override public T getObject(Object... args) { return instance; }
            @Override public T getIfAvailable() { return instance; }
            @Override public T getIfUnique() { return instance; }
        };
    }

    private static DataSource wrapCountingDataSource(DataSource delegate, AtomicInteger counter) {
        return (DataSource) Proxy.newProxyInstance(
                DataSource.class.getClassLoader(),
                new Class<?>[]{DataSource.class},
                (proxy, method, args) -> {
                    Object result = method.invoke(delegate, args);
                    if ("getConnection".equals(method.getName()) && result instanceof Connection conn) {
                        return wrapCountingConnection(conn, counter);
                    }
                    return result;
                });
    }

    private static Connection wrapCountingConnection(Connection delegate, AtomicInteger counter) {
        return (Connection) Proxy.newProxyInstance(
                Connection.class.getClassLoader(),
                new Class<?>[]{Connection.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("prepareStatement".equals(name) || "createStatement".equals(name)) {
                        counter.incrementAndGet();
                    }
                    return method.invoke(delegate, args);
                });
    }

    @Test
    void listFilterPagingStatusChangeAndTwoSqlConstant() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p30_await", (conn, schema) -> {
            AtomicInteger sqlCount = new AtomicInteger(0);
            DataSource rawDs = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            DataSource countingDs = wrapCountingDataSource(rawDs, sqlCount);
            JdbcTemplate jdbc = new JdbcTemplate(countingDs);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(countingDs));
            JdbcExceptionExecutionRepository repo = new JdbcExceptionExecutionRepository(providerOf(jdbc));

            UUID sectionId = UUID.randomUUID();
            UUID pmUserId = UUID.randomUUID();
            UUID opId = UUID.randomUUID();
            UUID prod1Id = UUID.randomUUID();
            UUID prod2Id = UUID.randomUUID();
            UUID sc1Id = UUID.randomUUID();
            UUID sc2Id = UUID.randomUUID();
            UUID sc1Prod1Id = UUID.randomUUID();
            UUID sc2Prod2Id = UUID.randomUUID();

            jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, ?, 'Sec')", sectionId, "S-" + sectionId.toString().substring(0, 6));
            jdbc.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) VALUES (?, 'PM', ?, 'h', ?, ?)",
                    pmUserId, "pm." + pmUserId.toString().substring(0, 8), "EMP-" + pmUserId.toString().substring(0, 6), DEPT_ID);
            jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, ?, 'Op1', ?, 'IN_HOUSE')",
                    opId, "O1-" + opId.toString().substring(0, 6), sectionId);
            jdbc.update("INSERT INTO products (id, name) VALUES (?, ?)", prod1Id, "ProdA-" + prod1Id.toString().substring(0, 6));
            jdbc.update("INSERT INTO products (id, name) VALUES (?, ?)", prod2Id, "ProdB-" + prod2Id.toString().substring(0, 6));
            jdbc.update("INSERT INTO sc_headers (id, sc_number, source, status, created_by) VALUES (?, 'SC-AWAIT-1', 'MANUAL', 'ACTIVE', ?)", sc1Id, pmUserId);
            jdbc.update("INSERT INTO sc_headers (id, sc_number, source, status, created_by) VALUES (?, 'SC-AWAIT-2', 'MANUAL', 'ACTIVE', ?)", sc2Id, pmUserId);
            jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 2)", sc1Prod1Id, sc1Id, prod1Id);
            jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 1)", sc2Prod2Id, sc2Id, prod2Id);

            UUID step1Id = UUID.randomUUID();
            UUID step2Id = UUID.randomUUID();
            jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id) VALUES (?, ?, ?, 1, 'OPERATION', ?)", step1Id, sc1Id, sc1Prod1Id, opId);
            jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id) VALUES (?, ?, ?, 1, 'OPERATION', ?)", step2Id, sc2Id, sc2Prod2Id, opId);

            List<UUID> sc1Exceptions = new ArrayList<>();
            for (int i = 1; i <= 2; i++) {
                UUID pId = UUID.randomUUID();
                UUID poId = UUID.randomUUID();
                UUID exId = UUID.randomUUID();
                jdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status) VALUES (?, ?, ?, ?, ?, 'ON_HOLD_QC_FAILED')",
                        pId, sc1Id, sc1Prod1Id, i, "SC1/PA/00" + i);
                jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) VALUES (?, ?, ?, ?, 1, 'FAILED')",
                        poId, sc1Id, pId, step1Id);
                jdbc.update("INSERT INTO qc_exceptions (id, sc_id, piece_id, piece_operation_id, attempt_no, exception_type, reason, status, ecr_status, raised_by, version) "
                                + "VALUES (?, ?, ?, ?, 1, 'QC_FAIL', 'bad', 'DECIDED', 'PENDING', ?, 1)",
                        exId, sc1Id, pId, poId, pmUserId);
                jdbc.update("INSERT INTO pm_dispositions (id, sc_id, qc_exception_id, piece_id, piece_operation_id, disposition, reason, decided_by) "
                                + "VALUES (gen_random_uuid(), ?, ?, ?, ?, 'REJECT_AND_RESTART', 'replace', ?)",
                        sc1Id, exId, pId, poId, pmUserId);
                sc1Exceptions.add(exId);
            }
            UUID p2Id = UUID.randomUUID();
            UUID po2Id = UUID.randomUUID();
            UUID ex2Id = UUID.randomUUID();
            jdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status) VALUES (?, ?, ?, 1, 'SC2/PB/001', 'ON_HOLD_QC_FAILED')",
                    p2Id, sc2Id, sc2Prod2Id);
            jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) VALUES (?, ?, ?, ?, 1, 'FAILED')",
                    po2Id, sc2Id, p2Id, step2Id);
            jdbc.update("INSERT INTO qc_exceptions (id, sc_id, piece_id, piece_operation_id, attempt_no, exception_type, reason, status, ecr_status, raised_by, version) "
                            + "VALUES (?, ?, ?, ?, 1, 'QC_FAIL', 'bad', 'DECIDED', 'PENDING', ?, 1)",
                    ex2Id, sc2Id, p2Id, po2Id, pmUserId);
            jdbc.update("INSERT INTO pm_dispositions (id, sc_id, qc_exception_id, piece_id, piece_operation_id, disposition, reason, decided_by) "
                            + "VALUES (gen_random_uuid(), ?, ?, ?, ?, 'REJECT_AND_RESTART', 'replace', ?)",
                    sc2Id, ex2Id, p2Id, po2Id, pmUserId);

            Instant now = Instant.parse("2026-12-09T10:30:00Z");
            tx.executeWithoutResult(s -> repo.executeRejectAndRestartBulkWithContext(
                    List.of(
                            new ExceptionExecutionCommand(sc1Exceptions.get(0), ExecutionType.REJECT_AND_RESTART, null, null, null, 1L),
                            new ExceptionExecutionCommand(sc1Exceptions.get(1), ExecutionType.REJECT_AND_RESTART, null, null, null, 1L),
                            new ExceptionExecutionCommand(ex2Id, ExecutionType.REJECT_AND_RESTART, null, null, null, 1L)),
                    pmUserId, now));

            // 1. All fields populated + 2 SQL constant
            sqlCount.set(0);
            PageQuery.PageResult<AwaitingReplacementReleaseItemResponse> all = repo.findAwaitingReplacementRelease(null, null, 0, 10);
            assertEquals(2, sqlCount.get());
            assertEquals(3L, all.totalElements());
            AwaitingReplacementReleaseItemResponse first = all.items().get(0);
            assertNotNull(first.exceptionId());
            assertNotNull(first.scId());
            assertNotNull(first.scNumber());
            assertNotNull(first.scProductId());
            assertNotNull(first.productName());
            assertNotNull(first.rejectedPieceId());
            assertNotNull(first.rejectedSerialNumber());
            assertNotNull(first.replacementPieceId());
            assertNotNull(first.replacementSerialNumber());
            assertEquals(1, first.lineageDepth());
            assertNotNull(first.executedAt());
            assertEquals(pmUserId, first.executedBy());

            // 2. Filters scId and scProductId + paging
            sqlCount.set(0);
            PageQuery.PageResult<AwaitingReplacementReleaseItemResponse> filtered = repo.findAwaitingReplacementRelease(sc1Id, sc1Prod1Id, 0, 1);
            assertEquals(2, sqlCount.get());
            assertEquals(2L, filtered.totalElements());
            assertEquals(1, filtered.items().size());
            assertEquals(2, filtered.totalPages());

            assertEquals(1L, repo.findAwaitingReplacementRelease(sc2Id, null, 0, 10).totalElements());

            // 3. Disappears when status leaves AWAITING_REPLACEMENT_RELEASE
            jdbc.update("UPDATE pieces SET status = 'IN_PRODUCTION' WHERE id = ?", first.replacementPieceId());
            assertEquals(2L, repo.findAwaitingReplacementRelease(null, null, 0, 10).totalElements());
        });
    }
}
