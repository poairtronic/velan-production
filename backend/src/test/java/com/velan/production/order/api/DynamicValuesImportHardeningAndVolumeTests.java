package com.velan.production.order.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.velan.production.engineering.internal.application.ProcessTemplateService;
import com.velan.production.engineering.internal.infrastructure.JdbcProcessTemplateRepository;
import com.velan.production.order.api.domain.DynamicValuesScopeType;
import com.velan.production.order.internal.application.DynamicValuesExcelParser;
import com.velan.production.order.internal.application.DynamicValuesExcelTemplate;
import com.velan.production.order.internal.application.DynamicValuesImportCommitService;
import com.velan.production.order.internal.application.DynamicValuesImportHistoryService;
import com.velan.production.order.internal.application.DynamicValuesImportPreviewService;
import com.velan.production.order.internal.application.DynamicValuesTemplateGenerator;
import com.velan.production.order.internal.application.ExcelImportProperties;
import com.velan.production.order.internal.application.OrderProductResolver;
import com.velan.production.order.internal.application.ProductTemplateSelectionService;
import com.velan.production.order.internal.application.SetProductSplitter;
import com.velan.production.order.internal.application.SizeCardProductService;
import com.velan.production.order.internal.application.SizeCardService;
import com.velan.production.order.internal.domain.ScStatus;
import com.velan.production.order.internal.infrastructure.JdbcImportBatchRepository;
import com.velan.production.order.internal.infrastructure.JdbcOrderRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.ApiException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.idempotency.IdempotencyProperties;
import com.velan.production.shared.idempotency.IdempotencyService;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.persistence.PageQuery;
import com.velan.production.shared.security.AuthenticatedUser;
import java.io.ByteArrayOutputStream;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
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
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

class DynamicValuesImportHardeningAndVolumeTests {

    @Test
    void concurrentCommitsAndLifecycleOperationsSerializeWithoutDeadlockOnNeon() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_17_6_conc", (conn, schema) -> {
            DataSource rawDs = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(rawDs);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(rawDs));

            UUID deptId = UUID.randomUUID();
            UUID secId = UUID.randomUUID();
            UUID userId = UUID.randomUUID();
            UUID poId = UUID.randomUUID();
            UUID sc1Id = UUID.randomUUID();
            UUID sc2Id = UUID.randomUUID();
            UUID prodHmId = UUID.randomUUID();
            UUID prodLmId = UUID.randomUUID();
            UUID sc1HmId = UUID.randomUUID();
            UUID sc1LmId = UUID.randomUUID();
            UUID sc2HmId = UUID.randomUUID();
            UUID opId = UUID.randomUUID();
            UUID op2Id = UUID.randomUUID();
            UUID param1Id = UUID.randomUUID();
            UUID tplId = UUID.randomUUID();
            UUID tpl2Id = UUID.randomUUID();
            UUID design1Hm = UUID.randomUUID();
            UUID design1Lm = UUID.randomUUID();
            UUID design2Hm = UUID.randomUUID();

            try (Statement st = conn.createStatement()) {
                st.execute("INSERT INTO departments (id, code, name) VALUES ('" + deptId + "', 'D176', 'Dept 176')");
                st.execute("INSERT INTO sections (id, code, name) VALUES ('" + secId + "', 'S176', 'Sec 176')");
                st.execute("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                        + "VALUES ('" + userId + "', 'User 176', 'u176', 'hash', 'EMP-176', '" + deptId + "')");
                st.execute("INSERT INTO operations (id, code, name, section_id, kind, active) "
                        + "VALUES ('" + opId + "', 'OP-176', 'Turn', '" + secId + "', 'IN_HOUSE', TRUE)");
                st.execute("INSERT INTO operations (id, code, name, section_id, kind, active) "
                        + "VALUES ('" + op2Id + "', 'OP-176-ALT', 'Grind', '" + secId + "', 'IN_HOUSE', TRUE)");
                st.execute("INSERT INTO parameters (id, code, name, kind, data_type, active) "
                        + "VALUES ('" + param1Id + "', 'OD176', 'OD', 'DYNAMIC', 'NUMERIC', TRUE)");
                st.execute("INSERT INTO operation_parameters (id, operation_id, parameter_id, position) "
                        + "VALUES ('" + UUID.randomUUID() + "', '" + opId + "', '" + param1Id + "', 1)");
                st.execute("INSERT INTO operation_parameters (id, operation_id, parameter_id, position) "
                        + "VALUES ('" + UUID.randomUUID() + "', '" + op2Id + "', '" + param1Id + "', 1)");
                st.execute("INSERT INTO process_templates (id, code, name, status, active) "
                        + "VALUES ('" + tplId + "', 'TPL-176', 'Tpl 176', 'ACTIVE', TRUE)");
                st.execute("INSERT INTO process_templates (id, code, name, status, active) "
                        + "VALUES ('" + tpl2Id + "', 'TPL-176-ALT', 'Tpl 176 Alt', 'ACTIVE', TRUE)");
                st.execute("INSERT INTO process_template_steps (id, template_id, position, node_type, operation_id) "
                        + "VALUES ('" + UUID.randomUUID() + "', '" + tpl2Id + "', 1, 'OPERATION', '" + op2Id + "')");
                st.execute("INSERT INTO products (id, name, is_extension, active) VALUES ('" + prodHmId + "', 'Gear hm', FALSE, TRUE)");
                st.execute("INSERT INTO products (id, name, is_extension, active) VALUES ('" + prodLmId + "', 'Gear lm', FALSE, TRUE)");

                st.execute("INSERT INTO purchase_orders (id, po_number, source, status, created_by) "
                        + "VALUES ('" + poId + "', 'PO-176-C', 'MANUAL', 'ACTIVE', '" + userId + "')");
                st.execute("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) "
                        + "VALUES ('" + sc1Id + "', 'SC-176-1', '" + poId + "', 'MANUAL', 'DRAFT_INTAKE', '" + userId + "')");
                st.execute("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) "
                        + "VALUES ('" + sc2Id + "', 'SC-176-2', '" + poId + "', 'MANUAL', 'DRAFT_INTAKE', '" + userId + "')");

                st.execute("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES ('" + sc1HmId + "', '" + sc1Id + "', '" + prodHmId + "', 20)");
                st.execute("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES ('" + sc1LmId + "', '" + sc1Id + "', '" + prodLmId + "', 20)");
                st.execute("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES ('" + sc2HmId + "', '" + sc2Id + "', '" + prodHmId + "', 20)");

                insertFrozenSteps(st, sc1Id, sc1HmId, tplId, design1Hm, opId, userId);
                insertFrozenSteps(st, sc1Id, sc1LmId, tplId, design1Lm, opId, userId);
                insertFrozenSteps(st, sc2Id, sc2HmId, tplId, design2Hm, opId, userId);
            }

            @SuppressWarnings("unchecked")
            ObjectProvider<JdbcTemplate> jdbcProvider = mock(ObjectProvider.class);
            when(jdbcProvider.getIfAvailable()).thenReturn(jdbc);
            @SuppressWarnings("unchecked")
            ObjectProvider<Clock> clockProvider = mock(ObjectProvider.class);
            when(clockProvider.getIfAvailable(any())).thenReturn(Clock.systemUTC());

            AuditService auditService = mock(AuditService.class);
            JsonMapper mapper = JsonMapper.builder().build();
            JdbcImportBatchRepository batchRepo = new JdbcImportBatchRepository(jdbcProvider);
            DynamicValuesImportPreviewService previewService = new DynamicValuesImportPreviewService(
                    batchRepo, new DynamicValuesExcelParser(), new DynamicValuesTemplateGenerator(),
                    new ExcelImportProperties(Duration.ofMinutes(30), "0 */15 * * * *"), mapper, clockProvider);
            IdempotencyService idempotencyService = new IdempotencyService(jdbc, new IdempotencyProperties(Duration.ofHours(24)));
            DynamicValuesImportCommitService commitService = new DynamicValuesImportCommitService(
                    batchRepo, idempotencyService, auditService, mapper, clockProvider);

            JdbcOrderRepository orderRepo = new JdbcOrderRepository(jdbcProvider);
            OrderProductResolver resolver = new OrderProductResolver(orderRepo, auditService);
            SetProductSplitter splitter = new SetProductSplitter();
            SizeCardService scService = new SizeCardService(
                    orderRepo, resolver, splitter, auditService, mock(ApplicationEventPublisher.class), clockProvider);
            SizeCardProductService scProductService = new SizeCardProductService(
                    orderRepo, resolver, splitter, auditService, clockProvider);
            JdbcProcessTemplateRepository tplRepo = new JdbcProcessTemplateRepository(jdbcProvider);
            ProcessTemplateService tplService = new ProcessTemplateService(tplRepo, auditService, clockProvider);
            ProductTemplateSelectionService selectionService = new ProductTemplateSelectionService(
                    orderRepo, tplService, tplService, auditService, clockProvider);

            setUser(userId, List.of("DESIGNER", "PM", "ADMIN"));
            try {
                // 1. Two separate previews on the same PO commit concurrently -> zero deadlocks, both COMMITTED
                byte[] excelA = buildWorkbook(List.of(
                        List.of("Gear hm", "OP-176", "OD", "10.0", "10.5", "10.2"),
                        List.of("Gear lm", "OP-176", "OD", "10.0", "10.5", "10.3")));
                byte[] excelB = buildWorkbook(List.of(
                        List.of("Gear hm", "OP-176", "OD", "11.0", "11.5", "11.2")));

                DynamicValuesPreviewResponse pA = previewService.preview(DynamicValuesScopeType.PO, poId,
                        new MockMultipartFile("file", "a.xlsx", DynamicValuesExcelTemplate.XLSX_CONTENT_TYPE, excelA));
                DynamicValuesPreviewResponse pB = previewService.preview(DynamicValuesScopeType.PO, poId,
                        new MockMultipartFile("file", "b.xlsx", DynamicValuesExcelTemplate.XLSX_CONTENT_TYPE, excelB));

                ExecutorService pool = Executors.newFixedThreadPool(2);
                try {
                    CountDownLatch latch = new CountDownLatch(1);
                    Future<String> fa = pool.submit(() -> runTx(tx, userId, List.of("DESIGNER", "ADMIN"), latch, () ->
                            commitService.commit(new DynamicValuesCommitRequest(pA.importBatchId()), "conc-a").status()));
                    Future<String> fb = pool.submit(() -> runTx(tx, userId, List.of("DESIGNER", "ADMIN"), latch, () ->
                            commitService.commit(new DynamicValuesCommitRequest(pB.importBatchId()), "conc-b").status()));
                    latch.countDown();
                    assertEquals("COMMITTED", fa.get());
                    assertEquals("COMMITTED", fb.get());
                } finally {
                    pool.shutdownNow();
                }

                // 2. Concurrent commit on sc2 vs updateProduct & cancel on sc2 -> serialize cleanly without deadlock
                byte[] excelSc2 = buildWorkbook(List.of(
                        List.of("Gear hm", "OP-176", "OD", "12.0", "12.5", "12.2")));
                DynamicValuesPreviewResponse pSc2 = previewService.preview(DynamicValuesScopeType.SC, sc2Id,
                        new MockMultipartFile("file", "sc2.xlsx", DynamicValuesExcelTemplate.XLSX_CONTENT_TYPE, excelSc2));

                ExecutorService pool2 = Executors.newFixedThreadPool(3);
                try {
                    CountDownLatch latch = new CountDownLatch(1);
                    Future<String> fCommit = pool2.submit(() -> runTx(tx, userId, List.of("DESIGNER"), latch, () -> {
                        try {
                            return commitService.commit(new DynamicValuesCommitRequest(pSc2.importBatchId()), "conc-sc2").status();
                        } catch (ApiException ex) {
                            return "REJECTED:" + ex.getErrorCode();
                        }
                    }));
                    Future<String> fUpdate = pool2.submit(() -> runTx(tx, userId, List.of("PM"), latch, () -> {
                        try {
                            scProductService.updateProduct(
                                    sc2Id, sc2HmId, new UpdateSizeCardProductRequest("Gear hm", 25, 0L, false));
                            return "UPDATED";
                        } catch (ApiException ex) {
                            return "REJECTED:" + ex.getErrorCode();
                        }
                    }));
                    Future<String> fCancel = pool2.submit(() -> runTx(tx, userId, List.of("ADMIN"), latch, () -> {
                        scService.cancel(sc2Id, new CancelRecordRequest("Cancel during dynamic import drill", 0L));
                        return "CANCELLED";
                    }));
                    latch.countDown();
                    String commitOutcome = fCommit.get();
                    String updateOutcome = fUpdate.get();
                    String cancelOutcome = fCancel.get();
                    assertTrue("COMMITTED".equals(commitOutcome) || commitOutcome.startsWith("REJECTED:"),
                            "Unexpected commit outcome: " + commitOutcome);
                    assertTrue("UPDATED".equals(updateOutcome) || updateOutcome.startsWith("REJECTED:"),
                            "Unexpected update outcome: " + updateOutcome);
                    assertEquals("CANCELLED", cancelOutcome);
                } finally {
                    pool2.shutdownNow();
                }
                assertEquals(ScStatus.CANCELLED, scService.getDetail(sc2Id).status());

                // 3. Concurrent commit vs selectTemplate on sc1HmId serialize cleanly without deadlock
                byte[] excelSel = buildWorkbook(List.of(
                        List.of("Gear hm", "OP-176", "OD", "13.0", "13.5", "13.2")));
                DynamicValuesPreviewResponse pSel = previewService.preview(DynamicValuesScopeType.SC, sc1Id,
                        new MockMultipartFile("file", "sel.xlsx", DynamicValuesExcelTemplate.XLSX_CONTENT_TYPE, excelSel));

                ExecutorService pool3 = Executors.newFixedThreadPool(2);
                try {
                    CountDownLatch latch = new CountDownLatch(1);
                    Future<String> fCommitSel = pool3.submit(() -> runTx(tx, userId, List.of("DESIGNER"), latch, () -> {
                        try {
                            return commitService.commit(new DynamicValuesCommitRequest(pSel.importBatchId()), "conc-sel-1").status();
                        } catch (ApiException ex) {
                            return "REJECTED:" + ex.getErrorCode();
                        }
                    }));
                    Future<String> fSelectTpl = pool3.submit(() -> runTx(tx, userId, List.of("DESIGNER"), latch, () -> {
                        try {
                            selectionService.selectTemplate(sc1Id, sc1HmId, new SelectProductTemplateRequest(tpl2Id, 0L));
                            return "SELECTED";
                        } catch (ApiException ex) {
                            return "REJECTED:" + ex.getErrorCode();
                        }
                    }));
                    latch.countDown();
                    String commitSelOutcome = fCommitSel.get();
                    String selectTplOutcome = fSelectTpl.get();
                    assertTrue("COMMITTED".equals(commitSelOutcome) || "REJECTED:ERR_BUSINESS_RULE".equals(commitSelOutcome),
                            "Unexpected commit vs selectTemplate outcome: " + commitSelOutcome);
                    assertTrue("SELECTED".equals(selectTplOutcome) || selectTplOutcome.startsWith("REJECTED:"),
                            "Unexpected selectTemplate outcome: " + selectTplOutcome);
                } finally {
                    pool3.shutdownNow();
                }

                // Explicit template switch after commit requires confirmOverwriteDynamicValues=true and cleans pre-start dynamic values & step params without FK violation
                long currentVer = scService.getDetail(sc1Id).products().stream()
                        .filter(p -> p.id().equals(sc1HmId))
                        .findFirst()
                        .orElseThrow()
                        .version();
                ConflictException switchConflict = assertThrows(ConflictException.class, () ->
                        selectionService.selectTemplate(
                                sc1Id, sc1HmId, new SelectProductTemplateRequest(tpl2Id, currentVer)));
                assertTrue(switchConflict.getMessage().contains("1 imported dynamic value(s)"));

                ProductTemplateSelectionResponse switched = selectionService.selectTemplate(
                        sc1Id, sc1HmId, new SelectProductTemplateRequest(tpl2Id, currentVer, true));
                assertEquals(tpl2Id, switched.selectedTemplate().templateId());
                assertEquals(0L, jdbc.queryForObject(
                        "SELECT COUNT(*) FROM sc_product_dynamic_values WHERE sc_product_id = ?",
                        Long.class, sc1HmId));
            } finally {
                SecurityContextHolder.clearContext();
            }
        });
    }

    @Test
    void volume100SizeCardsBy16ProductsAndMax1000RowBenchmarkOnNeon() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_17_6_vol", (conn, schema) -> {
            DataSource rawDs = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            AtomicInteger sqlCount = new AtomicInteger();
            DataSource countingDs = countingDataSource(rawDs, sqlCount);
            JdbcTemplate jdbc = new JdbcTemplate(countingDs);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(countingDs));

            UUID deptId = UUID.randomUUID();
            UUID secId = UUID.randomUUID();
            UUID userId = UUID.randomUUID();
            UUID poId = UUID.randomUUID();
            UUID tplId = UUID.randomUUID();
            UUID opId = UUID.randomUUID();
            UUID paramOdId = UUID.randomUUID();
            UUID paramIdId = UUID.randomUUID();

            List<UUID> productIds = new ArrayList<>(16);
            List<String> productNames = new ArrayList<>(16);
            for (int pair = 1; pair <= 8; pair++) {
                productIds.add(UUID.randomUUID());
                productNames.add("VolPart-" + pair + " hm");
                productIds.add(UUID.randomUUID());
                productNames.add("VolPart-" + pair + " lm");
            }

            conn.setAutoCommit(false);
            try (Statement st = conn.createStatement()) {
                st.execute("INSERT INTO departments (id, code, name) VALUES ('" + deptId + "', 'DVOL17', 'Dept Vol 17')");
                st.execute("INSERT INTO sections (id, code, name) VALUES ('" + secId + "', 'SVOL17', 'Sec Vol 17')");
                st.execute("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                        + "VALUES ('" + userId + "', 'Vol Designer', 'vdes17', 'hash', 'EMP-V17', '" + deptId + "')");
                st.execute("INSERT INTO operations (id, code, name, section_id, kind, active) "
                        + "VALUES ('" + opId + "', 'OP-VOL17', 'Turn Vol', '" + secId + "', 'IN_HOUSE', TRUE)");
                st.execute("INSERT INTO parameters (id, code, name, kind, data_type, active) "
                        + "VALUES ('" + paramOdId + "', 'OD_VOL', 'Outer Dia', 'DYNAMIC', 'NUMERIC', TRUE)");
                st.execute("INSERT INTO parameters (id, code, name, kind, data_type, active) "
                        + "VALUES ('" + paramIdId + "', 'ID_VOL', 'Inner Dia', 'DYNAMIC', 'NUMERIC', TRUE)");
                st.execute("INSERT INTO operation_parameters (id, operation_id, parameter_id, position) "
                        + "VALUES ('" + UUID.randomUUID() + "', '" + opId + "', '" + paramOdId + "', 1)");
                st.execute("INSERT INTO operation_parameters (id, operation_id, parameter_id, position) "
                        + "VALUES ('" + UUID.randomUUID() + "', '" + opId + "', '" + paramIdId + "', 2)");
                st.execute("INSERT INTO process_templates (id, code, name, status, active) "
                        + "VALUES ('" + tplId + "', 'TPL-VOL17', 'Tpl Vol 17', 'ACTIVE', TRUE)");
                st.execute("INSERT INTO purchase_orders (id, po_number, source, status, created_by) "
                        + "VALUES ('" + poId + "', 'PO-VOL-176', 'MANUAL', 'ACTIVE', '" + userId + "')");
            }
            try (PreparedStatement psProd = conn.prepareStatement(
                    "INSERT INTO products (id, name, is_extension, active) VALUES (?, ?, FALSE, TRUE)")) {
                for (int i = 0; i < 16; i++) {
                    psProd.setObject(1, productIds.get(i));
                    psProd.setString(2, productNames.get(i));
                    psProd.addBatch();
                }
                psProd.executeBatch();
            }

            UUID firstScId = null;
            List<UUID> scIds = new ArrayList<>(100);
            try (PreparedStatement psSc = conn.prepareStatement(
                    "INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) VALUES (?, ?, ?, 'MANUAL', 'DRAFT_INTAKE', ?)");
                 PreparedStatement psSp = conn.prepareStatement(
                         "INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 10)");
                 PreparedStatement psStep = conn.prepareStatement(
                         "INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, source_template_id, step_order, node_type, operation_id) "
                                 + "VALUES (?, ?, ?, ?, ?, ?, ?)");
                 PreparedStatement psNode = conn.prepareStatement(
                         "INSERT INTO sc_product_node_statuses (id, sc_id, sc_product_id, snapshot_step_id, node_status, updated_by) "
                                 + "VALUES (?, ?, ?, ?, 'PENDING', ?)")) {
                for (int s = 1; s <= 100; s++) {
                    UUID scId = UUID.randomUUID();
                    if (firstScId == null) {
                        firstScId = scId;
                    }
                    scIds.add(scId);
                    psSc.setObject(1, scId);
                    psSc.setString(2, "SC-VOL17-" + s);
                    psSc.setObject(3, poId);
                    psSc.setObject(4, userId);
                    psSc.addBatch();

                    for (int p = 0; p < 16; p++) {
                        UUID scProdId = UUID.randomUUID();
                        psSp.setObject(1, scProdId);
                        psSp.setObject(2, scId);
                        psSp.setObject(3, productIds.get(p));
                        psSp.addBatch();

                        UUID designStepId = UUID.randomUUID();
                        psStep.setObject(1, designStepId);
                        psStep.setObject(2, scId);
                        psStep.setObject(3, scProdId);
                        psStep.setObject(4, null);
                        psStep.setInt(5, 1);
                        psStep.setString(6, "DESIGN");
                        psStep.setObject(7, null);
                        psStep.addBatch();

                        UUID opStepId = UUID.randomUUID();
                        psStep.setObject(1, opStepId);
                        psStep.setObject(2, scId);
                        psStep.setObject(3, scProdId);
                        psStep.setObject(4, tplId);
                        psStep.setInt(5, 2);
                        psStep.setString(6, "OPERATION");
                        psStep.setObject(7, opId);
                        psStep.addBatch();

                        psNode.setObject(1, UUID.randomUUID());
                        psNode.setObject(2, scId);
                        psNode.setObject(3, scProdId);
                        psNode.setObject(4, designStepId);
                        psNode.setObject(5, userId);
                        psNode.addBatch();
                    }
                }
                psSc.executeBatch();
                psSp.executeBatch();
                psStep.executeBatch();
                psNode.executeBatch();
            }
            conn.commit();
            conn.setAutoCommit(true);

            @SuppressWarnings("unchecked")
            ObjectProvider<JdbcTemplate> jdbcProvider = mock(ObjectProvider.class);
            when(jdbcProvider.getIfAvailable()).thenReturn(jdbc);
            @SuppressWarnings("unchecked")
            ObjectProvider<Clock> clockProvider = mock(ObjectProvider.class);
            when(clockProvider.getIfAvailable(any())).thenReturn(Clock.systemUTC());

            AuditService auditService = mock(AuditService.class);
            JsonMapper mapper = JsonMapper.builder().build();
            JdbcImportBatchRepository batchRepo = new JdbcImportBatchRepository(jdbcProvider);
            DynamicValuesImportPreviewService previewService = new DynamicValuesImportPreviewService(
                    batchRepo, new DynamicValuesExcelParser(), new DynamicValuesTemplateGenerator(),
                    new ExcelImportProperties(Duration.ofMinutes(30), "0 */15 * * * *"), mapper, clockProvider);
            IdempotencyService idempotencyService = new IdempotencyService(jdbc, new IdempotencyProperties(Duration.ofHours(24)));
            DynamicValuesImportCommitService commitService = new DynamicValuesImportCommitService(
                    batchRepo, idempotencyService, auditService, mapper, clockProvider);
            DynamicValuesImportHistoryService historyService =
                    new DynamicValuesImportHistoryService(batchRepo, mapper, Clock.systemUTC());

            // Build 32-row Excel (16 products x 2 params) applied across all 100 Size Cards (3,200 bindings)
            List<List<String>> rows32 = new ArrayList<>(32);
            for (String pName : productNames) {
                rows32.add(List.of(pName, "OP-VOL17", "Outer Dia", "9.9000", "10.1000", "10.0000"));
                rows32.add(List.of(pName, "OP-VOL17", "Inner Dia", "4.9500", "5.0500", "5.0000"));
            }
            byte[] xlsxVol = buildWorkbook(rows32);

            setUser(userId, List.of("DESIGNER"));
            try {
                // 1. Measure PO-scoped Preview touching 100 x 16 = 1,600 sc_products
                sqlCount.set(0);
                long tPrev0 = System.nanoTime();
                DynamicValuesPreviewResponse preview = tx.execute(s -> previewService.preview(
                        DynamicValuesScopeType.PO, poId,
                        new MockMultipartFile("file", "vol-100x16.xlsx", DynamicValuesExcelTemplate.XLSX_CONTENT_TYPE, xlsxVol)));
                long previewMs = (System.nanoTime() - tPrev0) / 1_000_000L;
                int previewSql = sqlCount.get();
                assertNotNull(preview);
                assertEquals(16, preview.summary().validProducts());
                assertEquals(3200, preview.summary().totalTargetBindings());
                assertTrue(previewSql <= 12, "Expected bounded preview SQL count <= 12, got " + previewSql);

                // 2. Measure PO-scoped Commit inserting 3,200 step_parameters + 3,200 dynamic_values + 1,600 DESIGN nodes + 100 import_records
                sqlCount.set(0);
                long tCom0 = System.nanoTime();
                DynamicValuesCommitResponse commit = tx.execute(s -> commitService.commit(
                        new DynamicValuesCommitRequest(preview.importBatchId()), "vol-commit-1"));
                long commitMs = (System.nanoTime() - tCom0) / 1_000_000L;
                int commitSql = sqlCount.get();
                assertNotNull(commit);
                assertEquals("COMMITTED", commit.status());
                assertEquals(16, commit.summary().succeededProducts());
                assertEquals(3200, commit.summary().committedBindings());
                assertEquals(1600, commit.summary().completedDesignNodes());
                assertTrue(commitSql <= 25, "Expected batched commit SQL count <= 25, got " + commitSql);

                assertEquals(3200L, jdbc.queryForObject("SELECT COUNT(*) FROM sc_product_step_parameters", Long.class));
                assertEquals(3200L, jdbc.queryForObject("SELECT COUNT(*) FROM sc_product_dynamic_values", Long.class));
                assertEquals(1600L, jdbc.queryForObject(
                        "SELECT COUNT(*) FROM sc_product_node_statuses WHERE node_status = 'COMPLETED'", Long.class));
                assertEquals(100L, jdbc.queryForObject(
                        "SELECT COUNT(*) FROM import_records WHERE import_batch_id = ?", Long.class, preview.importBatchId()));

                // 3. Measure History list, Detail, and CSV error export
                sqlCount.set(0);
                long tList0 = System.nanoTime();
                PageQuery.PageResult<DynamicValuesImportSummaryResponse> page = historyService.list(
                        0, 20, null, null, null, null, null, null, null, null);
                long listMs = (System.nanoTime() - tList0) / 1_000_000L;
                int listSql = sqlCount.get();
                assertEquals(1L, page.totalElements());
                assertEquals(2, listSql);

                sqlCount.set(0);
                long tDet0 = System.nanoTime();
                DynamicValuesImportDetailResponse detail = historyService.getDetail(preview.importBatchId());
                long detailMs = (System.nanoTime() - tDet0) / 1_000_000L;
                int detailSql = sqlCount.get();
                assertEquals(100, detail.importRecords().size());
                assertEquals(2, detailSql);

                sqlCount.set(0);
                long tCsv0 = System.nanoTime();
                byte[] csv = historyService.exportErrorsCsv(preview.importBatchId());
                long csvMs = (System.nanoTime() - tCsv0) / 1_000_000L;
                int csvSql = sqlCount.get();
                assertTrue(csv.length > 0);
                assertEquals(1, csvSql);

                // 4. Max-row (1,000 rows) .xlsx preview drill on 1 Size Card (verify heap & parser speed)
                List<List<String>> rows1000 = new ArrayList<>(1000);
                for (int r = 0; r < 1000; r++) {
                    String pName = productNames.get(r % 16);
                    String pCode = (r % 2 == 0) ? "Outer Dia" : "Inner Dia";
                    rows1000.add(List.of(pName, "OP-VOL17", pCode, "1.0", "20.0", "10.0"));
                }
                byte[] xlsx1000 = buildWorkbook(rows1000);
                long t1k0 = System.nanoTime();
                DynamicValuesPreviewResponse p1000 = previewService.preview(
                        DynamicValuesScopeType.SC, firstScId,
                        new MockMultipartFile("file", "max-1000.xlsx", DynamicValuesExcelTemplate.XLSX_CONTENT_TYPE, xlsx1000));
                long parse1000Ms = (System.nanoTime() - t1k0) / 1_000_000L;
                assertEquals(1000, p1000.summary().totalRows());

                System.out.printf(
                        "PHASE_17_6_BENCHMARK previewMs=%d previewSql=%d commitMs=%d commitSql=%d listMs=%d listSql=%d detailMs=%d detailSql=%d csvMs=%d csvSql=%d parse1000Ms=%d%n",
                        previewMs, previewSql, commitMs, commitSql, listMs, listSql, detailMs, detailSql, csvMs, csvSql, parse1000Ms);
            } finally {
                SecurityContextHolder.clearContext();
            }
        });
    }

    private static void insertFrozenSteps(
            Statement st, UUID scId, UUID scProdId, UUID tplId, UUID designStepId, UUID opId, UUID userId)
            throws Exception {
        st.execute("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type) "
                + "VALUES ('" + designStepId + "', '" + scId + "', '" + scProdId + "', 1, 'DESIGN')");
        st.execute("INSERT INTO sc_product_node_statuses (id, sc_id, sc_product_id, snapshot_step_id, node_status, updated_by) "
                + "VALUES ('" + UUID.randomUUID() + "', '" + scId + "', '" + scProdId + "', '" + designStepId + "', 'PENDING', '" + userId + "')");
        st.execute("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, source_template_id, step_order, node_type, operation_id) "
                + "VALUES ('" + UUID.randomUUID() + "', '" + scId + "', '" + scProdId + "', '" + tplId + "', 2, 'OPERATION', '" + opId + "')");
    }

    private static <T> T runTx(
            TransactionTemplate tx,
            UUID userId,
            List<String> roles,
            CountDownLatch latch,
            java.util.function.Supplier<T> fn) throws Exception {
        latch.await();
        setUser(userId, roles);
        try {
            return tx.execute(s -> fn.get());
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private static void setUser(UUID userId, List<String> roles) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                new AuthenticatedUser(userId, "EMP-176", roles, false), null, List.of()));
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

    private static DataSource countingDataSource(DataSource delegate, AtomicInteger sqlCount) {
        return (DataSource) Proxy.newProxyInstance(
                DynamicValuesImportHardeningAndVolumeTests.class.getClassLoader(),
                new Class<?>[]{DataSource.class},
                (proxy, method, args) -> {
                    Object res = method.invoke(delegate, args);
                    if ("getConnection".equals(method.getName()) && res instanceof Connection conn) {
                        return Proxy.newProxyInstance(
                                DynamicValuesImportHardeningAndVolumeTests.class.getClassLoader(),
                                new Class<?>[]{Connection.class},
                                (cp, cm, ca) -> {
                                    String name = cm.getName();
                                    if ("prepareStatement".equals(name) || "createStatement".equals(name)) {
                                        sqlCount.incrementAndGet();
                                    }
                                    return cm.invoke(conn, ca);
                                });
                    }
                    return res;
                });
    }
}
