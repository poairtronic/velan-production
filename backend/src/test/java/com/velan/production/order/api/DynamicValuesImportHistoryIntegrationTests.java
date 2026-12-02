package com.velan.production.order.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.velan.production.order.api.domain.DynamicValuesScopeType;
import com.velan.production.order.api.domain.ImportBatchStatus;
import com.velan.production.order.internal.application.DynamicValuesExcelParser;
import com.velan.production.order.internal.application.DynamicValuesExcelTemplate;
import com.velan.production.order.internal.application.DynamicValuesImportCommitService;
import com.velan.production.order.internal.application.DynamicValuesImportHistoryService;
import com.velan.production.order.internal.application.DynamicValuesImportPreviewService;
import com.velan.production.order.internal.application.DynamicValuesTemplateGenerator;
import com.velan.production.order.internal.application.ExcelImportProperties;
import com.velan.production.order.internal.infrastructure.JdbcImportBatchRepository;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.idempotency.IdempotencyProperties;
import com.velan.production.shared.idempotency.IdempotencyService;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.persistence.PageQuery;
import com.velan.production.shared.security.AuthenticatedUser;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import tools.jackson.databind.json.JsonMapper;

class DynamicValuesImportHistoryIntegrationTests {

    @Test
    void historyListDetailFiltersAndFormulaSafeCsvExportWorkOnNeon() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_dyn_history", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);

            UUID deptId = UUID.randomUUID();
            UUID secId = UUID.randomUUID();
            UUID designerId = UUID.randomUUID();
            UUID poId = UUID.randomUUID();
            UUID scId = UUID.randomUUID();
            UUID prodHmId = UUID.randomUUID();
            UUID scHmId = UUID.randomUUID();
            UUID tplId = UUID.randomUUID();
            UUID snapDesignId = UUID.randomUUID();
            UUID snapOpId = UUID.randomUUID();
            UUID opId = UUID.randomUUID();
            UUID dynParamId = UUID.randomUUID();

            jdbc.update("INSERT INTO departments (id, code, name) VALUES (?, 'ENG', 'Engineering')", deptId);
            jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, 'SHIST', 'Sec Hist')", secId);
            jdbc.update(
                    "INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                            + "VALUES (?, 'Asha Designer', 'asha', 'hash', 'EMP-DES1', ?)",
                    designerId, deptId);

            jdbc.update("INSERT INTO operations (id, code, name, section_id, kind, active) VALUES (?, 'OP-TURN', 'Turning', ?, 'IN_HOUSE', TRUE)",
                    opId, secId);
            jdbc.update("INSERT INTO parameters (id, code, name, kind, data_type, unit, active) "
                    + "VALUES (?, 'OD', 'Outer Diameter', 'DYNAMIC', 'NUMERIC', 'mm', TRUE)",
                    dynParamId);
            jdbc.update("INSERT INTO operation_parameters (id, operation_id, parameter_id, position) "
                    + "VALUES (?, ?, ?, 1)", UUID.randomUUID(), opId, dynParamId);

            jdbc.update("INSERT INTO process_templates (id, code, name, status, active) VALUES (?, 'TPL-1', 'Std Flow', 'ACTIVE', TRUE)",
                    tplId);
            jdbc.update("INSERT INTO products (id, name, rm_product_ref, is_extension, active) VALUES (?, 'Shaft hm', 'RM-1:hm', FALSE, TRUE)",
                    prodHmId);
            jdbc.update("INSERT INTO purchase_orders (id, po_number, source, status, created_by) VALUES (?, 'PO-1750', 'MANUAL', 'ACTIVE', ?)",
                    poId, designerId);
            jdbc.update("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) VALUES (?, 'SC-1750', ?, 'MANUAL', 'DRAFT_INTAKE', ?)",
                    scId, poId, designerId);
            jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 10)",
                    scHmId, scId, prodHmId);

            jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type) "
                    + "VALUES (?, ?, ?, 1, 'DESIGN')",
                    snapDesignId, scId, scHmId);
            jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, source_template_id, step_order, node_type, operation_id) "
                    + "VALUES (?, ?, ?, ?, 2, 'OPERATION', ?)",
                    snapOpId, scId, scHmId, tplId, opId);
            jdbc.update("INSERT INTO sc_product_node_statuses (id, sc_id, sc_product_id, snapshot_step_id, node_status, updated_by) "
                    + "VALUES (?, ?, ?, ?, 'PENDING', ?)", UUID.randomUUID(), scId, scHmId, snapDesignId, designerId);

            @SuppressWarnings("unchecked")
            ObjectProvider<JdbcTemplate> provider = mock(ObjectProvider.class);
            when(provider.getIfAvailable()).thenReturn(jdbc);
            @SuppressWarnings("unchecked")
            ObjectProvider<Clock> clockProvider = mock(ObjectProvider.class);
            Clock utcClock = Clock.systemUTC();
            when(clockProvider.getIfAvailable(any())).thenReturn(utcClock);
            JdbcImportBatchRepository repo = new JdbcImportBatchRepository(provider);

            AuditService auditService = mock(AuditService.class);
            doAnswer(inv -> {
                AuditEvent e = inv.getArgument(0);
                assertNotNull(e);
                return null;
            }).when(auditService).record(any(AuditEvent.class));

            JsonMapper mapper = JsonMapper.builder().build();
            ExcelImportProperties importProps = new ExcelImportProperties(Duration.ofMinutes(30), "0 */15 * * * *");

            DynamicValuesImportPreviewService previewService = new DynamicValuesImportPreviewService(
                    repo, new DynamicValuesExcelParser(), new DynamicValuesTemplateGenerator(),
                    importProps, mapper, clockProvider);

            IdempotencyService idempotencyService = new IdempotencyService(
                    jdbc, new IdempotencyProperties(Duration.ofHours(24)));
            DynamicValuesImportCommitService commitService = new DynamicValuesImportCommitService(
                    repo, idempotencyService, auditService, mapper, clockProvider);

            DynamicValuesImportHistoryService historyService =
                    new DynamicValuesImportHistoryService(repo, mapper, utcClock);

            try {
                SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                        new AuthenticatedUser(designerId, "EMP-DES1", List.of("DESIGNER"), false), null, List.of()));

                // Batch 1: SC scope with 1 valid product ("Shaft hm") + 1 failed formula-injection product ("=SUM(A1)") -> COMMITTED
                byte[] xlsx1 = buildWorkbook(List.of(
                        List.of("Shaft hm", "OP-TURN", "Outer Diameter", "9.8", "10.2", "10.0"),
                        List.of("=SUM(A1)", "OP-TURN", "Outer Diameter", "9.8", "10.2", "10.0")));
                DynamicValuesPreviewResponse p1 = previewService.preview(
                        DynamicValuesScopeType.SC, scId,
                        new MockMultipartFile("file", "shaft-batch.xlsx", DynamicValuesExcelTemplate.XLSX_CONTENT_TYPE, xlsx1));
                commitService.commit(new DynamicValuesCommitRequest(p1.importBatchId()), "key-1");

                // Batch 2: PO scope PREVIEWED only (stays PREVIEWED)
                byte[] xlsx2 = buildWorkbook(List.of(
                        List.of("Shaft hm", "OP-TURN", "Outer Diameter", "9.9", "10.1", "10.0")));
                DynamicValuesPreviewResponse p2 = previewService.preview(
                        DynamicValuesScopeType.PO, poId,
                        new MockMultipartFile("file", "po-preview.xlsx", DynamicValuesExcelTemplate.XLSX_CONTENT_TYPE, xlsx2));

                // 1. List all batches
                PageQuery.PageResult<DynamicValuesImportSummaryResponse> all = historyService.list(
                        0, 20, "createdAt,desc", null, null, null, null, null, null, null);
                assertEquals(2L, all.totalElements());
                DynamicValuesImportSummaryResponse first = all.items().getFirst();
                assertEquals(p2.importBatchId(), first.importBatchId());
                assertEquals("PREVIEWED", first.status());
                assertFalse(first.fileStored());
                assertFalse(first.previewExpired());
                assertEquals("PO-1750", first.scopeLabel());
                assertEquals("EMP-DES1", first.uploadedBy().employeeId());
                assertNull(first.committedBy());

                DynamicValuesImportSummaryResponse second = all.items().get(1);
                assertEquals(p1.importBatchId(), second.importBatchId());
                assertEquals("COMMITTED", second.status());
                assertEquals("SC-1750", second.scopeLabel());
                assertEquals(1, second.succeededProducts());
                assertEquals(1, second.failedProducts());
                assertNotNull(second.committedBy());
                assertEquals("Asha Designer", second.committedBy().name());

                // 2. Filter by status, scopeType, q, createdBy, date window
                PageQuery.PageResult<DynamicValuesImportSummaryResponse> committedOnly = historyService.list(
                        0, 20, null, ImportBatchStatus.COMMITTED, DynamicValuesScopeType.SC, scId,
                        designerId, "SC-1750", Instant.now().minusSeconds(600), Instant.now().plusSeconds(600));
                assertEquals(1L, committedOnly.totalElements());
                assertEquals(p1.importBatchId(), committedOnly.items().getFirst().importBatchId());

                // Invalid sort or inverted range throws ValidationException
                assertThrows(ValidationException.class, () -> historyService.list(
                        0, 20, "invalidField,asc", null, null, null, null, null, null, null));
                assertThrows(ValidationException.class, () -> historyService.list(
                        0, 20, null, null, null, null, null, null,
                        Instant.now().plusSeconds(60), Instant.now()));

                // 3. Committed detail includes per-product outcomes, sorted errors, and linked import_records
                DynamicValuesImportDetailResponse committedDetail = historyService.getDetail(p1.importBatchId());
                assertEquals("COMMITTED", committedDetail.status());
                assertFalse(committedDetail.fileStored());
                assertEquals(1, committedDetail.summary().validOrSucceededProducts());
                assertEquals(1, committedDetail.summary().failedProducts());
                assertEquals(1, committedDetail.summary().completedDesignNodes());
                assertEquals(2, committedDetail.products().size());
                assertEquals(1, committedDetail.errors().size());
                assertEquals("=SUM(A1)", committedDetail.errors().getFirst().productCode());
                assertEquals(1, committedDetail.importRecords().size());
                assertEquals("SC-1750", committedDetail.importRecords().getFirst().scNumber());

                // 4. Previewed detail exposes preview values and empty import_records; future clock reports previewExpired=true
                DynamicValuesImportDetailResponse previewDetail = historyService.getDetail(p2.importBatchId());
                assertEquals("PREVIEWED", previewDetail.status());
                assertTrue(previewDetail.importRecords().isEmpty());
                assertEquals(1, previewDetail.products().getFirst().previewValues().size());

                DynamicValuesImportHistoryService futureHistory = new DynamicValuesImportHistoryService(
                        repo, mapper, Clock.offset(utcClock, Duration.ofMinutes(45)));
                assertTrue(futureHistory.getDetail(p2.importBatchId()).previewExpired());
                assertFalse(futureHistory.getDetail(p1.importBatchId()).previewExpired());

                // 5. Missing batch returns NotFoundException (404)
                assertThrows(NotFoundException.class, () -> historyService.getDetail(UUID.randomUUID()));
                assertThrows(NotFoundException.class, () -> historyService.exportErrorsCsv(UUID.randomUUID()));

                // 6. CSV error export neutralizes formula trigger "=SUM(A1)"
                String csv = new String(historyService.exportErrorsCsv(p1.importBatchId()), StandardCharsets.UTF_8);
                assertTrue(csv.startsWith("Row Number,Product Code,Column,Error Code,Message\r\n"));
                assertTrue(csv.contains("'=SUM(A1)"), "Expected formula trigger neutralized with leading single quote: " + csv);
            } finally {
                SecurityContextHolder.clearContext();
            }
        });
    }

    private static byte[] buildWorkbook(List<List<String>> dataRows) throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("DynamicValues");
            Row header = sheet.createRow(0);
            header.createCell(0).setCellValue("Product Code");
            header.createCell(1).setCellValue("Operation Code");
            header.createCell(2).setCellValue("Parameters Name");
            header.createCell(3).setCellValue("Min");
            header.createCell(4).setCellValue("Max");
            header.createCell(5).setCellValue("Target");
            for (int i = 0; i < dataRows.size(); i++) {
                Row r = sheet.createRow(i + 1);
                List<String> vals = dataRows.get(i);
                for (int c = 0; c < vals.size(); c++) {
                    String v = vals.get(c);
                    if (c >= 3 && !v.isBlank()) {
                        r.createCell(c).setCellValue(new BigDecimal(v).doubleValue());
                    } else {
                        r.createCell(c).setCellValue(v);
                    }
                }
            }
            wb.write(out);
            return out.toByteArray();
        }
    }
}
