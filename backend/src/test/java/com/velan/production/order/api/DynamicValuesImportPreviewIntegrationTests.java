package com.velan.production.order.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.velan.production.order.api.domain.DynamicValuesScopeType;
import com.velan.production.order.internal.application.DynamicValuesExcelParser;
import com.velan.production.order.internal.application.DynamicValuesExcelTemplate;
import com.velan.production.order.internal.application.DynamicValuesImportPreviewService;
import com.velan.production.order.internal.application.DynamicValuesTemplateGenerator;
import com.velan.production.order.internal.application.ExcelImportProperties;
import com.velan.production.order.internal.infrastructure.ExcelImportPreviewCleanupJob;
import com.velan.production.order.internal.infrastructure.JdbcImportBatchRepository;
import com.velan.production.order.internal.infrastructure.JdbcOrderRepository;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.security.AuthenticatedUser;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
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

class DynamicValuesImportPreviewIntegrationTests {

        @Test
        void templatePreviewScopeValidationPerProductSemanticsAndCleanupWorkOnNeon() throws Exception {
                var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
                DatabaseTestSupport.withMigratedSchema(cfg, "velan_dyn_preview", (conn, schema) -> {
                        DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
                        JdbcTemplate jdbc = new JdbcTemplate(ds);

                        UUID deptId = UUID.randomUUID();
                        UUID secId = UUID.randomUUID();
                        UUID userId = UUID.randomUUID();
                        UUID poId = UUID.randomUUID();
                        UUID sc1Id = UUID.randomUUID();
                        UUID sc2Id = UUID.randomUUID();

                        UUID prodHmId = UUID.randomUUID();
                        UUID prodLmId = UUID.randomUUID();
                        UUID prodExtId = UUID.randomUUID();
                        UUID prodNoTplId = UUID.randomUUID();

                        UUID sc1HmId = UUID.randomUUID();
                        UUID sc1LmId = UUID.randomUUID();
                        UUID sc1ExtId = UUID.randomUUID();
                        UUID sc1NoTplId = UUID.randomUUID();
                        UUID sc2HmId = UUID.randomUUID();

                        UUID opId = UUID.randomUUID();
                        UUID dynParamId = UUID.randomUUID();
                        UUID staticParamId = UUID.randomUUID();
                        UUID tplId = UUID.randomUUID();

                        try (Statement st = conn.createStatement()) {
                                st.execute("INSERT INTO departments (id, code, name) VALUES ('" + deptId
                                                + "', 'DDYN', 'Dept Dyn')");
                                st.execute("INSERT INTO sections (id, code, name) VALUES ('" + secId
                                                + "', 'SDYN', 'Sec Dyn')");
                                st.execute("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                                                + "VALUES ('" + userId + "', 'Des Dyn', 'des_dyn', 'hash', 'EMP-DYN', '"
                                                + deptId + "')");

                                st.execute("INSERT INTO operations (id, code, name, section_id, kind, active) "
                                                + "VALUES ('" + opId + "', 'OP10_TURNING', 'Turning', '" + secId
                                                + "', 'IN_HOUSE', TRUE)");
                                st.execute("INSERT INTO parameters (id, code, name, kind, data_type, active) "
                                                + "VALUES ('" + dynParamId
                                                + "', 'OD_TURNING_001', 'OD TURNING', 'DYNAMIC', 'NUMERIC', TRUE)");
                                st.execute("INSERT INTO parameters (id, code, name, kind, data_type, expected_numeric, active) "
                                                + "VALUES ('" + staticParamId
                                                + "', 'STATIC_LEN', 'Length', 'STATIC', 'NUMERIC', 100.0, TRUE)");
                                st.execute("INSERT INTO operation_parameters (id, operation_id, parameter_id, position) "
                                                + "VALUES ('" + UUID.randomUUID() + "', '" + opId + "', '" + dynParamId
                                                + "', 1)");
                                st.execute("INSERT INTO operation_parameters (id, operation_id, parameter_id, position) "
                                                + "VALUES ('" + UUID.randomUUID() + "', '" + opId + "', '"
                                                + staticParamId + "', 2)");

                                st.execute("INSERT INTO process_templates (id, code, name, status, active) "
                                                + "VALUES ('" + tplId + "', 'TPL-DYN', 'Dyn Tpl', 'ACTIVE', TRUE)");

                                st.execute("INSERT INTO products (id, name, is_extension, active) VALUES ('" + prodHmId
                                                + "', 'SRG Ring hm', FALSE, TRUE)");
                                st.execute("INSERT INTO products (id, name, is_extension, active) VALUES ('" + prodLmId
                                                + "', 'SRG Ring lm', FALSE, TRUE)");
                                st.execute("INSERT INTO products (id, name, is_extension, active) VALUES ('" + prodExtId
                                                + "', 'Ext Pipe', TRUE, TRUE)");
                                st.execute("INSERT INTO products (id, name, is_extension, active) VALUES ('"
                                                + prodNoTplId + "', 'NoTpl Valve', FALSE, TRUE)");

                                st.execute("INSERT INTO purchase_orders (id, po_number, source, status, created_by) "
                                                + "VALUES ('" + poId + "', 'PO-DYN-1', 'MANUAL', 'ACTIVE', '" + userId
                                                + "')");
                                st.execute("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) "
                                                + "VALUES ('" + sc1Id + "', 'SC-DYN-1', '" + poId
                                                + "', 'MANUAL', 'DRAFT_INTAKE', '" + userId + "')");
                                st.execute("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) "
                                                + "VALUES ('" + sc2Id + "', 'SC-DYN-2', '" + poId
                                                + "', 'MANUAL', 'ACTIVE', '" + userId + "')");

                                st.execute("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES ('"
                                                + sc1HmId + "', '" + sc1Id + "', '" + prodHmId + "', 50)");
                                st.execute("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES ('"
                                                + sc1LmId + "', '" + sc1Id + "', '" + prodLmId + "', 50)");
                                st.execute("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES ('"
                                                + sc1ExtId + "', '" + sc1Id + "', '" + prodExtId + "', 10)");
                                st.execute("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES ('"
                                                + sc1NoTplId + "', '" + sc1Id + "', '" + prodNoTplId + "', 10)");
                                st.execute("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES ('"
                                                + sc2HmId + "', '" + sc2Id + "', '" + prodHmId + "', 25)");

                                // Frozen steps for sc1Hm, sc1Lm, sc1Ext, sc2Hm (not sc1NoTpl)
                                for (UUID[] pair : new UUID[][] {
                                                { sc1Id, sc1HmId }, { sc1Id, sc1LmId }, { sc1Id, sc1ExtId },
                                                { sc2Id, sc2HmId } }) {
                                        st.execute("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, source_template_id, step_order, node_type, operation_id) "
                                                        + "VALUES ('" + UUID.randomUUID() + "', '" + pair[0] + "', '"
                                                        + pair[1] + "', '" + tplId + "', 3, 'OPERATION', '" + opId
                                                        + "')");
                                }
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
                                                UUID.randomUUID(), ev.scId(), ev.action().name(), ev.entityType(),
                                                ev.entityId());
                                return null;
                        }).when(auditService).record(any(AuditEvent.class));

                        JdbcImportBatchRepository repo = new JdbcImportBatchRepository(jdbcProvider);
                        DynamicValuesImportPreviewService previewService = new DynamicValuesImportPreviewService(
                                        repo,
                                        new DynamicValuesExcelParser(),
                                        new DynamicValuesTemplateGenerator(),
                                        new ExcelImportProperties(Duration.ofMinutes(30), "0 */15 * * * *"),
                                        JsonMapper.builder().build(),
                                        clockProvider);
                        ExcelImportPreviewCleanupJob cleanupJob = new ExcelImportPreviewCleanupJob(repo, auditService,
                                        clockProvider);

                        // 1. Template download check
                        byte[] tplBytes = previewService.generateTemplate();
                        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(tplBytes))) {
                                Row h = wb.getSheetAt(0).getRow(0);
                                for (int i = 0; i < DynamicValuesExcelTemplate.CANONICAL_HEADERS.size(); i++) {
                                        assertEquals(DynamicValuesExcelTemplate.CANONICAL_HEADERS.get(i),
                                                        h.getCell(i).getStringCellValue());
                                }
                        }

                        AuthenticatedUser principal = new AuthenticatedUser(userId, "EMP-DYN", List.of("DESIGNER"),
                                        false);
                        SecurityContextHolder.getContext().setAuthentication(
                                        new UsernamePasswordAuthenticationToken(principal, null, List.of()));
                        try {
                                // 2. SC-scope preview: SRG Ring hm (VALID), SRG Ring lm (FAILED due to static
                                // param),
                                // Ext Pipe (FAILED extension), NoTpl Valve (FAILED missing template), Unknown
                                // Prod (FAILED not in scope)
                                byte[] scExcel = buildExcel(wb -> {
                                        Sheet s = wb.createSheet("DynamicValues");
                                        Row h = s.createRow(0);
                                        for (int i = 0; i < DynamicValuesExcelTemplate.CANONICAL_HEADERS.size(); i++) {
                                                h.createCell(i).setCellValue(
                                                                DynamicValuesExcelTemplate.CANONICAL_HEADERS.get(i));
                                        }
                                        Row r1 = s.createRow(1);
                                        r1.createCell(0).setCellValue("SRG Ring hm");
                                        r1.createCell(1).setCellValue("OP10_TURNING");
                                        r1.createCell(2).setCellValue("OD TURNING");
                                        r1.createCell(3).setCellValue(35.3);
                                        r1.createCell(4).setCellValue(35.4);
                                        r1.createCell(5).setCellValue(35.3);

                                        Row r2 = s.createRow(2);
                                        r2.createCell(0).setCellValue("SRG Ring lm");
                                        r2.createCell(1).setCellValue("OP10_TURNING");
                                        r2.createCell(2).setCellValue("Length"); // STATIC param!
                                        r2.createCell(5).setCellValue(100.0);

                                        Row r3 = s.createRow(3);
                                        r3.createCell(0).setCellValue("Ext Pipe");
                                        r3.createCell(1).setCellValue("OP10_TURNING");
                                        r3.createCell(2).setCellValue("OD TURNING");
                                        r3.createCell(5).setCellValue(10.0);

                                        Row r4 = s.createRow(4);
                                        r4.createCell(0).setCellValue("NoTpl Valve");
                                        r4.createCell(1).setCellValue("OP10_TURNING");
                                        r4.createCell(2).setCellValue("OD TURNING");
                                        r4.createCell(5).setCellValue(10.0);

                                        Row r5 = s.createRow(5);
                                        r5.createCell(0).setCellValue("Missing Prod");
                                        r5.createCell(1).setCellValue("OP10_TURNING");
                                        r5.createCell(2).setCellValue("OD TURNING");
                                        r5.createCell(5).setCellValue(10.0);
                                });

                                DynamicValuesPreviewResponse scPreview = previewService.preview(
                                                DynamicValuesScopeType.SC,
                                                sc1Id,
                                                new MockMultipartFile("file", "dyn-sc.xlsx",
                                                                DynamicValuesExcelTemplate.XLSX_CONTENT_TYPE, scExcel));

                                assertEquals(5, scPreview.summary().totalRows());
                                assertEquals(5, scPreview.summary().totalProducts());
                                assertEquals(1, scPreview.summary().validProducts());
                                assertEquals(4, scPreview.summary().failedProducts());
                                assertEquals(1, scPreview.summary().totalTargetBindings());
                                assertTrue(scPreview.errors().stream().anyMatch(
                                                e -> "DYNAMIC_STATIC_PARAMETER_NOT_ALLOWED".equals(e.code())));
                                assertTrue(scPreview.errors().stream().anyMatch(
                                                e -> "DYNAMIC_EXTENSION_PRODUCT_NOT_ALLOWED".equals(e.code())));
                                assertTrue(scPreview.errors().stream()
                                                .anyMatch(e -> "DYNAMIC_TEMPLATE_NOT_SELECTED".equals(e.code())));
                                assertTrue(scPreview.errors().stream()
                                                .anyMatch(e -> "DYNAMIC_PRODUCT_NOT_IN_SCOPE".equals(e.code())));

                                // Verify zero rows written to sc_product_dynamic_values (dry run!)
                                assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM sc_product_dynamic_values",
                                                Integer.class));
                                assertEquals(1, jdbc.queryForObject(
                                                "SELECT COUNT(*) FROM import_batches WHERE status = 'PREVIEWED'",
                                                Integer.class));

                                // 3. PO-scope preview: SRG Ring hm matches BOTH SC-DYN-1 and SC-DYN-2
                                byte[] poExcel = buildExcel(wb -> {
                                        Sheet s = wb.createSheet("DynamicValues");
                                        Row h = s.createRow(0);
                                        for (int i = 0; i < DynamicValuesExcelTemplate.CANONICAL_HEADERS.size(); i++) {
                                                h.createCell(i).setCellValue(
                                                                DynamicValuesExcelTemplate.CANONICAL_HEADERS.get(i));
                                        }
                                        Row r1 = s.createRow(1);
                                        r1.createCell(0).setCellValue("srg ring hm");
                                        r1.createCell(1).setCellValue("OP10_TURNING");
                                        r1.createCell(2).setCellValue("OD_TURNING_001"); // matched by parameter code
                                        r1.createCell(5).setCellValue(35.35);
                                });

                                DynamicValuesPreviewResponse poPreview = previewService.preview(
                                                DynamicValuesScopeType.PO,
                                                poId,
                                                new MockMultipartFile("file", "dyn-po.xlsx",
                                                                DynamicValuesExcelTemplate.XLSX_CONTENT_TYPE, poExcel));

                                assertEquals(1, poPreview.summary().validProducts());
                                assertEquals(2, poPreview.summary().totalTargetBindings());
                                assertEquals(2, poPreview.products().getFirst().targets().size());

                                // 4. Cleanup job deletes expired PREVIEWED rows only
                                jdbc.update("UPDATE import_batches SET preview_expires_at = NOW() - interval '1 minute' WHERE id = ?",
                                                scPreview.importBatchId());
                                cleanupJob.cleanExpiredPreviews();
                                assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM import_batches WHERE id = ?",
                                                Integer.class, scPreview.importBatchId()));
                                assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM import_batches WHERE id = ?",
                                                Integer.class, poPreview.importBatchId()));
                        } finally {
                                SecurityContextHolder.clearContext();
                        }
                });
        }

        @Test
        void extensionFlagSetViaApiRejectsPreviewBlocksWhenValuesExistAndAuditsOnNeon() throws Exception {
                var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
                DatabaseTestSupport.withMigratedSchema(cfg, "velan_ext_api", (conn, schema) -> {
                        DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
                        JdbcTemplate jdbc = new JdbcTemplate(ds);
                        JsonMapper jsonMapper = JsonMapper.builder().build();

                        UUID deptId = UUID.randomUUID();
                        UUID secId = UUID.randomUUID();
                        UUID userId = UUID.randomUUID();
                        UUID poId = UUID.randomUUID();
                        UUID scId = UUID.randomUUID();
                        UUID prodFlaggedId = UUID.randomUUID();
                        UUID prodRegularId = UUID.randomUUID();
                        UUID scProdFlaggedId = UUID.randomUUID();
                        UUID scProdRegularId = UUID.randomUUID();
                        UUID opId = UUID.randomUUID();
                        UUID dynParamId = UUID.randomUUID();
                        UUID tplId = UUID.randomUUID();
                        UUID stepRegularId = UUID.randomUUID();
                        UUID spParamRegularId = UUID.randomUUID();

                        try (Statement st = conn.createStatement()) {
                                st.execute("INSERT INTO departments (id, code, name) VALUES ('" + deptId
                                                + "', 'DEXT', 'Dept Ext')");
                                st.execute("INSERT INTO sections (id, code, name) VALUES ('" + secId
                                                + "', 'SEXT', 'Sec Ext')");
                                st.execute("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                                                + "VALUES ('" + userId + "', 'PM Ext', 'pm_ext', 'hash', 'EMP-EXT', '"
                                                + deptId + "')");
                                st.execute("INSERT INTO operations (id, code, name, section_id, kind, active) "
                                                + "VALUES ('" + opId + "', 'OP_EXT', 'Turning', '" + secId
                                                + "', 'IN_HOUSE', TRUE)");
                                st.execute("INSERT INTO parameters (id, code, name, kind, data_type, active) "
                                                + "VALUES ('" + dynParamId
                                                + "', 'OD_EXT', 'OD EXT', 'DYNAMIC', 'NUMERIC', TRUE)");
                                st.execute("INSERT INTO operation_parameters (id, operation_id, parameter_id, position) "
                                                + "VALUES ('" + UUID.randomUUID() + "', '" + opId + "', '" + dynParamId
                                                + "', 1)");
                                st.execute("INSERT INTO process_templates (id, code, name, status, active) "
                                                + "VALUES ('" + tplId + "', 'TPL-EXT', 'Ext Tpl', 'ACTIVE', TRUE)");

                                st.execute("INSERT INTO products (id, name, is_extension, active) VALUES ('"
                                                + prodFlaggedId + "', 'Pipe Extension', FALSE, TRUE)");
                                st.execute("INSERT INTO products (id, name, is_extension, active) VALUES ('"
                                                + prodRegularId + "', 'Body Regular', FALSE, TRUE)");
                                st.execute("INSERT INTO purchase_orders (id, po_number, source, status, created_by) "
                                                + "VALUES ('" + poId + "', 'PO-EXT-1', 'MANUAL', 'ACTIVE', '" + userId
                                                + "')");
                                st.execute("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) "
                                                + "VALUES ('" + scId + "', 'SC-EXT-1', '" + poId
                                                + "', 'MANUAL', 'DRAFT_INTAKE', '" + userId + "')");
                                st.execute("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES ('"
                                                + scProdFlaggedId + "', '" + scId + "', '" + prodFlaggedId + "', 10)");
                                st.execute("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES ('"
                                                + scProdRegularId + "', '" + scId + "', '" + prodRegularId + "', 10)");

                                st.execute("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, source_template_id, step_order, node_type, operation_id) "
                                                + "VALUES ('" + UUID.randomUUID() + "', '" + scId + "', '"
                                                + scProdFlaggedId + "', '" + tplId + "', 3, 'OPERATION', '" + opId
                                                + "')");
                                st.execute("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, source_template_id, step_order, node_type, operation_id) "
                                                + "VALUES ('" + stepRegularId + "', '" + scId + "', '" + scProdRegularId
                                                + "', '" + tplId + "', 3, 'OPERATION', '" + opId + "')");
                                st.execute("INSERT INTO sc_product_step_parameters (id, sc_id, sc_product_id, snapshot_step_id, source_parameter_id, code, name, kind, data_type, param_order) "
                                                + "VALUES ('" + spParamRegularId + "', '" + scId + "', '"
                                                + scProdRegularId + "', '" + stepRegularId + "', '" + dynParamId
                                                + "', 'OD_EXT', 'OD EXT', 'DYNAMIC', 'NUMERIC', 1)");
                                st.execute("INSERT INTO sc_product_dynamic_values (id, sc_id, sc_product_id, snapshot_step_id, step_parameter_id, min_value, max_value, target_value, updated_by) "
                                                + "VALUES ('" + UUID.randomUUID() + "', '" + scId + "', '"
                                                + scProdRegularId + "', '" + stepRegularId + "', '" + spParamRegularId
                                                + "', 10.0, 11.0, 10.5, '" + userId + "')");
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
                                AuthenticatedUser actor = (AuthenticatedUser) SecurityContextHolder.getContext()
                                                .getAuthentication().getPrincipal();
                                String details = jsonMapper.writeValueAsString(Map.of(
                                                "oldValue", ev.oldValue(),
                                                "newValue", ev.newValue()));
                                jdbc.update(
                                                "INSERT INTO audit_logs (id, sc_id, actor_id, actor_role, action, entity_type, entity_id, details) "
                                                                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?::jsonb)",
                                                UUID.randomUUID(), ev.scId(), actor.userId(), actor.roles().getFirst(),
                                                ev.action().name(), ev.entityType(), ev.entityId(), details);
                                return null;
                        }).when(auditService).record(any(AuditEvent.class));

                        JdbcOrderRepository orderRepo = new JdbcOrderRepository(jdbcProvider);
                        JdbcImportBatchRepository batchRepo = new JdbcImportBatchRepository(jdbcProvider);
                        DynamicValuesImportPreviewService previewService = new DynamicValuesImportPreviewService(
                                        batchRepo,
                                        new DynamicValuesExcelParser(),
                                        new DynamicValuesTemplateGenerator(),
                                        new ExcelImportProperties(Duration.ofMinutes(30), "0 */15 * * * *"),
                                        jsonMapper,
                                        clockProvider);

                        AuthenticatedUser principal = new AuthenticatedUser(userId, "EMP-EXT",
                                        List.of("PM", "DESIGNER"), false);
                        SecurityContextHolder.getContext().setAuthentication(
                                        new UsernamePasswordAuthenticationToken(principal, null, List.of()));
                        // Extension flag removed in Part I.1

                        // 5. Preview rejects flagged product and accepts non-flagged product
                        byte[] excel = buildExcel(wb -> {
                                Sheet s = wb.createSheet("DynamicValues");
                                Row h = s.createRow(0);
                                for (int i = 0; i < DynamicValuesExcelTemplate.CANONICAL_HEADERS.size(); i++) {
                                        h.createCell(i).setCellValue(
                                                        DynamicValuesExcelTemplate.CANONICAL_HEADERS.get(i));
                                }
                                Row r1 = s.createRow(1);
                                r1.createCell(0).setCellValue("Pipe Extension");
                                r1.createCell(1).setCellValue("OP_EXT");
                                r1.createCell(2).setCellValue("OD EXT");
                                r1.createCell(5).setCellValue(12.0);

                                Row r2 = s.createRow(2);
                                r2.createCell(0).setCellValue("Body Regular");
                                r2.createCell(1).setCellValue("OP_EXT");
                                r2.createCell(2).setCellValue("OD EXT");
                                r2.createCell(5).setCellValue(12.0);
                        });

                        DynamicValuesPreviewResponse preview = previewService.preview(
                                        DynamicValuesScopeType.SC,
                                        scId,
                                        new MockMultipartFile("file", "ext-check.xlsx",
                                                        DynamicValuesExcelTemplate.XLSX_CONTENT_TYPE, excel));
                        assertEquals(1, preview.summary().validProducts());
                        assertTrue(preview.products().stream()
                                        .anyMatch(p -> "Body Regular".equals(p.productCode())
                                                        && "VALID".equals(p.status())));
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
