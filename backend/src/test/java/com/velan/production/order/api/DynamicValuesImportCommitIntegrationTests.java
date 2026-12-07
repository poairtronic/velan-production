package com.velan.production.order.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.velan.production.order.api.domain.DynamicValuesScopeType;
import com.velan.production.order.internal.application.DynamicValuesExcelParser;
import com.velan.production.order.internal.application.DynamicValuesExcelTemplate;
import com.velan.production.order.internal.application.DynamicValuesImportCommitService;
import com.velan.production.order.internal.application.DynamicValuesImportPreviewService;
import com.velan.production.order.internal.application.DynamicValuesTemplateGenerator;
import com.velan.production.order.internal.application.ExcelImportProperties;
import com.velan.production.order.internal.infrastructure.JdbcImportBatchRepository;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.idempotency.IdempotencyProperties;
import com.velan.production.shared.idempotency.IdempotencyService;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.security.AuthenticatedUser;
import java.io.ByteArrayOutputStream;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

class DynamicValuesImportCommitIntegrationTests {

    @Test
    void commitSnapshotsParamsUpsertsValuesCompletesDesignNodeIdempotencyAndLocksOnNeon() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_dyn_commit", (conn, schema) -> {
            DataSource rawDs = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            AtomicInteger sqlCount = new AtomicInteger(0);
            DataSource countingDs = countingDataSource(rawDs, sqlCount);
            JdbcTemplate jdbc = new JdbcTemplate(countingDs);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(countingDs));

            UUID deptId = UUID.randomUUID();
            UUID secId = UUID.randomUUID();
            UUID designerId = UUID.randomUUID();
            UUID otherDesignerId = UUID.randomUUID();
            UUID adminId = UUID.randomUUID();
            UUID poId = UUID.randomUUID();
            UUID scId = UUID.randomUUID();
            UUID prodHmId = UUID.randomUUID();
            UUID prodLmId = UUID.randomUUID();
            UUID scHmId = UUID.randomUUID();
            UUID scLmId = UUID.randomUUID();
            UUID opId = UUID.randomUUID();
            UUID param1Id = UUID.randomUUID();
            UUID param2Id = UUID.randomUUID();
            UUID tplId = UUID.randomUUID();
            UUID designStepHm = UUID.randomUUID();
            UUID designStepLm = UUID.randomUUID();

            try (Statement st = conn.createStatement()) {
                st.execute("INSERT INTO departments (id, code, name) VALUES ('" + deptId + "', 'DCOM', 'Dept Com')");
                st.execute("INSERT INTO sections (id, code, name) VALUES ('" + secId + "', 'SCOM', 'Sec Com')");
                st.execute("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                        + "VALUES ('" + designerId + "', 'Des 1', 'des_c1', 'hash', 'EMP-C1', '" + deptId + "')");
                st.execute("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                        + "VALUES ('" + otherDesignerId + "', 'Des 2', 'des_c2', 'hash', 'EMP-C2', '" + deptId + "')");
                st.execute("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                        + "VALUES ('" + adminId + "', 'Admin C', 'adm_c', 'hash', 'EMP-ADMC', '" + deptId + "')");

                st.execute("INSERT INTO operations (id, code, name, section_id, kind, active) "
                        + "VALUES ('" + opId + "', 'OP10_TURN', 'Turning', '" + secId + "', 'IN_HOUSE', TRUE)");
                st.execute("INSERT INTO parameters (id, code, name, kind, data_type, active) "
                        + "VALUES ('" + param1Id + "', 'OD_001', 'OD', 'DYNAMIC', 'NUMERIC', TRUE)");
                st.execute("INSERT INTO parameters (id, code, name, kind, data_type, active) "
                        + "VALUES ('" + param2Id + "', 'ID_001', 'ID', 'DYNAMIC', 'NUMERIC', TRUE)");
                st.execute("INSERT INTO operation_parameters (id, operation_id, parameter_id, position) "
                        + "VALUES ('" + UUID.randomUUID() + "', '" + opId + "', '" + param1Id + "', 1)");
                st.execute("INSERT INTO operation_parameters (id, operation_id, parameter_id, position) "
                        + "VALUES ('" + UUID.randomUUID() + "', '" + opId + "', '" + param2Id + "', 2)");

                st.execute("INSERT INTO process_templates (id, code, name, status, active) "
                        + "VALUES ('" + tplId + "', 'TPL-C', 'Com Tpl', 'ACTIVE', TRUE)");
                st.execute("INSERT INTO products (id, name, is_extension, active) VALUES ('" + prodHmId + "', 'SRG hm', FALSE, TRUE)");
                st.execute("INSERT INTO products (id, name, is_extension, active) VALUES ('" + prodLmId + "', 'SRG lm', FALSE, TRUE)");

                st.execute("INSERT INTO purchase_orders (id, po_number, source, status, created_by) "
                        + "VALUES ('" + poId + "', 'PO-COM-1', 'MANUAL', 'ACTIVE', '" + designerId + "')");
                st.execute("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) "
                        + "VALUES ('" + scId + "', 'SC-COM-1', '" + poId + "', 'MANUAL', 'DRAFT_INTAKE', '" + designerId + "')");
                st.execute("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES ('" + scHmId + "', '" + scId + "', '" + prodHmId + "', 50)");
                st.execute("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES ('" + scLmId + "', '" + scId + "', '" + prodLmId + "', 50)");

                // Frozen steps (DESIGN, RM, OPERATION) + DESIGN/RM node statuses = PENDING; 0 sc_product_step_parameters initially
                st.execute("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type) "
                        + "VALUES ('" + designStepHm + "', '" + scId + "', '" + scHmId + "', 1, 'DESIGN')");
                st.execute("INSERT INTO sc_product_node_statuses (id, sc_id, sc_product_id, snapshot_step_id, node_status, updated_by) "
                        + "VALUES ('" + UUID.randomUUID() + "', '" + scId + "', '" + scHmId + "', '" + designStepHm + "', 'PENDING', '" + designerId + "')");
                st.execute("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, source_template_id, step_order, node_type, operation_id) "
                        + "VALUES ('" + UUID.randomUUID() + "', '" + scId + "', '" + scHmId + "', '" + tplId + "', 3, 'OPERATION', '" + opId + "')");

                st.execute("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type) "
                        + "VALUES ('" + designStepLm + "', '" + scId + "', '" + scLmId + "', 1, 'DESIGN')");
                st.execute("INSERT INTO sc_product_node_statuses (id, sc_id, sc_product_id, snapshot_step_id, node_status, updated_by) "
                        + "VALUES ('" + UUID.randomUUID() + "', '" + scId + "', '" + scLmId + "', '" + designStepLm + "', 'PENDING', '" + designerId + "')");
                st.execute("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, source_template_id, step_order, node_type, operation_id) "
                        + "VALUES ('" + UUID.randomUUID() + "', '" + scId + "', '" + scLmId + "', '" + tplId + "', 3, 'OPERATION', '" + opId + "')");
            }

            @SuppressWarnings("unchecked")
            ObjectProvider<JdbcTemplate> jdbcProvider = mock(ObjectProvider.class);
            when(jdbcProvider.getIfAvailable()).thenReturn(jdbc);
            @SuppressWarnings("unchecked")
            ObjectProvider<Clock> clockProvider = mock(ObjectProvider.class);
            when(clockProvider.getIfAvailable(any())).thenReturn(Clock.systemUTC());

            AuditService auditService = mock(AuditService.class);
            doAnswer(inv -> {
                AuditEvent ev = inv.getArgument(0);
                jdbc.update(
                        "INSERT INTO audit_logs (id, sc_id, action, entity_type, entity_id) VALUES (?, ?, ?, ?, ?)",
                        UUID.randomUUID(), ev.scId(), ev.action().name(), ev.entityType(), ev.entityId());
                return null;
            }).when(auditService).record(any(AuditEvent.class));

            JdbcImportBatchRepository repo = new JdbcImportBatchRepository(jdbcProvider);
            JsonMapper mapper = JsonMapper.builder().build();
            DynamicValuesImportPreviewService previewService = new DynamicValuesImportPreviewService(
                    repo,
                    new DynamicValuesExcelParser(),
                    new DynamicValuesTemplateGenerator(),
                    new ExcelImportProperties(Duration.ofMinutes(30), "0 */15 * * * *"),
                    mapper,
                    clockProvider);
            IdempotencyService idempotencyService = new IdempotencyService(jdbc, new IdempotencyProperties(Duration.ofHours(24)));
            DynamicValuesImportCommitService commitService = new DynamicValuesImportCommitService(
                    repo, idempotencyService, auditService, mapper, clockProvider);

            // 1. Preview with both params for SRG hm, and only 1 param (partial) for SRG lm
            byte[] excel = buildExcel(wb -> {
                Sheet s = wb.createSheet("DynamicValues");
                Row h = s.createRow(0);
                for (int i = 0; i < DynamicValuesExcelTemplate.CANONICAL_HEADERS.size(); i++) {
                    h.createCell(i).setCellValue(DynamicValuesExcelTemplate.CANONICAL_HEADERS.get(i));
                }
                Row r1 = s.createRow(1);
                r1.createCell(0).setCellValue("SRG hm");
                r1.createCell(1).setCellValue("OP10_TURN");
                r1.createCell(2).setCellValue("OD");
                r1.createCell(3).setCellValue(35.1);
                r1.createCell(4).setCellValue(35.3);
                r1.createCell(5).setCellValue(35.2);

                Row r2 = s.createRow(2);
                r2.createCell(0).setCellValue("SRG hm");
                r2.createCell(1).setCellValue("OP10_TURN");
                r2.createCell(2).setCellValue("ID");
                r2.createCell(5).setCellValue(20.0);

                Row r3 = s.createRow(3);
                r3.createCell(0).setCellValue("SRG lm");
                r3.createCell(1).setCellValue("OP10_TURN");
                r3.createCell(2).setCellValue("OD");
                r3.createCell(5).setCellValue(34.9);
            });

            setUser(designerId, "DESIGNER");
            DynamicValuesPreviewResponse preview = tx.execute(s -> previewService.preview(
                    DynamicValuesScopeType.SC,
                    scId,
                    new MockMultipartFile("file", "dyn-c.xlsx", DynamicValuesExcelTemplate.XLSX_CONTENT_TYPE, excel)));

            // Other designer cannot commit -> 403
            setUser(otherDesignerId, "DESIGNER");
            assertThrows(AccessDeniedException.class, () -> tx.execute(s ->
                    commitService.commit(new DynamicValuesCommitRequest(preview.importBatchId()), "key-other")));

            // Uploader commits with SQL count assertion (zero N+1)
            setUser(designerId, "DESIGNER");
            String commitKey = UUID.randomUUID().toString();
            sqlCount.set(0);
            DynamicValuesCommitResponse committed = tx.execute(s ->
                    commitService.commit(new DynamicValuesCommitRequest(preview.importBatchId()), commitKey));
            int commitSqls = sqlCount.get();
            assertTrue(commitSqls <= 20, "Expected batched commit <= 20 SQL statements, got " + commitSqls);

            assertEquals("COMMITTED", committed.status());
            assertEquals(2, committed.summary().succeededProducts());
            assertEquals(3, committed.summary().committedBindings());
            assertEquals(1, committed.summary().completedDesignNodes());

            // SRG hm DESIGN node COMPLETED; SRG lm DESIGN node still PENDING (only 1 of 2 dynamic params filled)
            assertEquals("COMPLETED", jdbc.queryForObject(
                    "SELECT node_status FROM sc_product_node_statuses WHERE snapshot_step_id = ?",
                    String.class, designStepHm));
            assertEquals("PENDING", jdbc.queryForObject(
                    "SELECT node_status FROM sc_product_node_statuses WHERE snapshot_step_id = ?",
                    String.class, designStepLm));

            // parsed_payload_json cleared after commit
            assertNull(jdbc.queryForObject(
                    "SELECT parsed_payload_json FROM import_batches WHERE id = ?",
                    String.class, preview.importBatchId()));
            assertEquals(1, jdbc.queryForObject(
                    "SELECT COUNT(*) FROM import_records WHERE import_batch_id = ? AND sc_id = ?",
                    Integer.class, preview.importBatchId(), scId));

            // Idempotency-Key replay returns exact same response; mismatch throws 409 ERR_IDEMPOTENCY
            DynamicValuesCommitResponse replayed = tx.execute(s ->
                    commitService.commit(new DynamicValuesCommitRequest(preview.importBatchId()), commitKey));
            assertEquals(committed.committedAt(), replayed.committedAt());
            assertThrows(ConflictException.class, () -> tx.execute(s ->
                    commitService.commit(new DynamicValuesCommitRequest(UUID.randomUUID()), commitKey)));

            // 2. Overwrite/upsert before production starts (now completing SRG lm ID as well)
            byte[] excelUpdate = buildExcel(wb -> {
                Sheet s = wb.createSheet("DynamicValues");
                Row h = s.createRow(0);
                for (int i = 0; i < DynamicValuesExcelTemplate.CANONICAL_HEADERS.size(); i++) {
                    h.createCell(i).setCellValue(DynamicValuesExcelTemplate.CANONICAL_HEADERS.get(i));
                }
                Row r1 = s.createRow(1);
                r1.createCell(0).setCellValue("SRG lm");
                r1.createCell(1).setCellValue("OP10_TURN");
                r1.createCell(2).setCellValue("ID");
                r1.createCell(5).setCellValue(19.8);
            });
            DynamicValuesPreviewResponse preview2 = tx.execute(s -> previewService.preview(
                    DynamicValuesScopeType.SC,
                    scId,
                    new MockMultipartFile("file", "dyn-c2.xlsx", DynamicValuesExcelTemplate.XLSX_CONTENT_TYPE, excelUpdate)));

            // Concurrent double-commit of preview2 with two different keys serializes cleanly on import_batches FOR UPDATE
            ExecutorService pool = Executors.newFixedThreadPool(2);
            try {
                CountDownLatch latch = new CountDownLatch(1);
                Future<DynamicValuesCommitResponse> f1 = pool.submit(() -> runCommit(tx, designerId, "DESIGNER", latch,
                        () -> commitService.commit(new DynamicValuesCommitRequest(preview2.importBatchId()), "race-1")));
                Future<DynamicValuesCommitResponse> f2 = pool.submit(() -> runCommit(tx, adminId, "ADMIN", latch,
                        () -> commitService.commit(new DynamicValuesCommitRequest(preview2.importBatchId()), "race-2")));
                latch.countDown();
                DynamicValuesCommitResponse res1 = f1.get();
                DynamicValuesCommitResponse res2 = f2.get();
                assertEquals("COMMITTED", res1.status());
                assertEquals("COMMITTED", res2.status());
                assertEquals(
                        res1.committedAt().truncatedTo(ChronoUnit.MICROS),
                        res2.committedAt().truncatedTo(ChronoUnit.MICROS));
            } finally {
                pool.shutdownNow();
            }

            setUser(designerId, "DESIGNER");
            assertEquals("COMPLETED", jdbc.queryForObject(
                    "SELECT node_status FROM sc_product_node_statuses WHERE snapshot_step_id = ?",
                    String.class, designStepLm));
            assertEquals(0, new BigDecimal("19.8").compareTo(jdbc.queryForObject(
                    "SELECT target_value FROM sc_product_dynamic_values scdv "
                            + "JOIN sc_product_step_parameters spsp ON spsp.id = scdv.step_parameter_id "
                            + "WHERE scdv.sc_product_id = ? AND spsp.code = 'ID_001'",
                    BigDecimal.class, scLmId)));

            // 3. Expired preview fails with 422 "preview expired or not found, upload the file again"
            DynamicValuesPreviewResponse expiredPreview = tx.execute(s -> previewService.preview(
                    DynamicValuesScopeType.SC,
                    scId,
                    new MockMultipartFile("file", "dyn-exp.xlsx", DynamicValuesExcelTemplate.XLSX_CONTENT_TYPE, excelUpdate)));
            jdbc.update("UPDATE import_batches SET preview_expires_at = NOW() - interval '2 minutes' WHERE id = ?",
                    expiredPreview.importBatchId());
            BusinessRuleException expEx = assertThrows(BusinessRuleException.class, () -> tx.execute(s ->
                    commitService.commit(new DynamicValuesCommitRequest(expiredPreview.importBatchId()), "exp-key")));
            assertTrue(expEx.getMessage().contains("preview expired or not found"));

            // 4. Once a piece exists on sc_product, commit is blocked (422)
            DynamicValuesPreviewResponse blockedPreview = tx.execute(s -> previewService.preview(
                    DynamicValuesScopeType.SC,
                    scId,
                    new MockMultipartFile("file", "dyn-blk.xlsx", DynamicValuesExcelTemplate.XLSX_CONTENT_TYPE, excelUpdate)));
            jdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status, is_replacement) "
                    + "VALUES (?, ?, ?, 1, 'SC-COM-1-SRG-001', 'AWAITING_MATERIAL', FALSE)",
                    UUID.randomUUID(), scId, scLmId);
            assertThrows(BusinessRuleException.class, () -> tx.execute(s ->
                    commitService.commit(new DynamicValuesCommitRequest(blockedPreview.importBatchId()), "blk-key")));
        });
    }

    private static DynamicValuesCommitResponse runCommit(
            TransactionTemplate tx,
            UUID userId,
            String role,
            CountDownLatch latch,
            java.util.function.Supplier<DynamicValuesCommitResponse> call) throws Exception {
        latch.await();
        setUser(userId, role);
        try {
            return tx.execute(s -> call.get());
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private static void setUser(UUID userId, String role) {
        AuthenticatedUser principal = new AuthenticatedUser(userId, "EMP-" + role, List.of(role), false);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, List.of()));
    }

    private static DataSource countingDataSource(DataSource delegate, AtomicInteger counter) {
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
                                    if ("prepareStatement".equals(cm.getName()) || "createStatement".equals(cm.getName())) {
                                        counter.incrementAndGet();
                                    }
                                    return cm.invoke(c, ca);
                                });
                    }
                    return res;
                });
    }

    private static byte[] buildExcel(java.util.function.Consumer<XSSFWorkbook> writer) throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            writer.accept(wb);
            wb.write(out);
            return out.toByteArray();
        }
    }
}
