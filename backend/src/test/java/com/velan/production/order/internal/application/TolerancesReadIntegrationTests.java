package com.velan.production.order.internal.application;

import com.velan.production.order.api.DynamicValuesCommitRequest;
import com.velan.production.order.api.DynamicValuesCommitResponse;
import com.velan.production.order.api.DynamicValuesPreviewResponse;
import com.velan.production.order.api.PieceOperationTolerancesResponse;
import com.velan.production.order.api.ProductTolerancesResponse;
import com.velan.production.order.api.SizeCardStartRequest;
import com.velan.production.order.api.ToleranceParameterResponse;
import com.velan.production.order.api.domain.DynamicValuesScopeType;
import com.velan.production.order.internal.infrastructure.JdbcImportBatchRepository;
import com.velan.production.order.internal.infrastructure.JdbcOrderRepository;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.idempotency.IdempotencyProperties;
import com.velan.production.shared.idempotency.IdempotencyService;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.security.AuthenticatedUser;
import java.io.ByteArrayOutputStream;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

/**
 * DB-backed integration tests for Phase 21 tolerance read API.
 */
class TolerancesReadIntegrationTests {

    private static final UUID DEPT_ID = UUID.fromString("11111111-1111-4111-8111-111111111001");

    @Test
    void readsValuesCommittedThroughPhase17CommitService() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p21_p17_commit", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));

            UUID secId = UUID.randomUUID();
            UUID designerId = UUID.randomUUID();
            UUID opId = UUID.randomUUID();
            UUID paramDynId = UUID.randomUUID();
            UUID tplId = UUID.randomUUID();
            UUID prodId = UUID.randomUUID();
            UUID poId = UUID.randomUUID();
            UUID scId = UUID.randomUUID();
            UUID scProdId = UUID.randomUUID();
            UUID designStepId = UUID.randomUUID();

            tx.executeWithoutResult(s -> {
                jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, 'SEC-P21A', 'Machining')", secId);
                jdbc.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) VALUES (?, 'Des', 'des_p21a', 'hash', 'EMP-P21A', ?)", designerId, DEPT_ID);
                jdbc.update("INSERT INTO operations (id, code, name, section_id, kind, active) VALUES (?, 'OP21_TURN', 'Turning', ?, 'IN_HOUSE', TRUE)", opId, secId);
                jdbc.update("INSERT INTO parameters (id, code, name, kind, data_type, unit, active) VALUES (?, 'OD_P21', 'OD', 'DYNAMIC', 'NUMERIC', 'mm', TRUE)", paramDynId);
                jdbc.update("INSERT INTO operation_parameters (id, operation_id, parameter_id, position) VALUES (?, ?, ?, 1)", UUID.randomUUID(), opId, paramDynId);
                jdbc.update("INSERT INTO process_templates (id, code, name, status, active) VALUES (?, 'TPL-P21A', 'Tpl A', 'ACTIVE', TRUE)", tplId);
                jdbc.update("INSERT INTO products (id, name, is_extension, active) VALUES (?, 'Spindle-P21A', FALSE, TRUE)", prodId);
                jdbc.update("INSERT INTO purchase_orders (id, po_number, source, status, created_by) VALUES (?, 'PO-P21A', 'MANUAL', 'ACTIVE', ?)", poId, designerId);
                jdbc.update("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) VALUES (?, 'SC-P21A', ?, 'MANUAL', 'DRAFT_INTAKE', ?)", scId, poId, designerId);
                jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 4)", scProdId, scId, prodId);
                jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type) VALUES (?, ?, ?, 1, 'DESIGN')", designStepId, scId, scProdId);
                jdbc.update("INSERT INTO sc_product_node_statuses (id, sc_id, sc_product_id, snapshot_step_id, node_status, updated_by) VALUES (?, ?, ?, ?, 'PENDING', ?)", UUID.randomUUID(), scId, scProdId, designStepId, designerId);
                jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, source_template_id, step_order, node_type, operation_id) VALUES (?, ?, ?, ?, 2, 'OPERATION', ?)", UUID.randomUUID(), scId, scProdId, tplId, opId);
            });

            AuditService auditService = mock(AuditService.class);
            doAnswer(inv -> {
                AuditEvent ev = inv.getArgument(0);
                jdbc.update("INSERT INTO audit_logs (id, sc_id, action, entity_type, entity_id) VALUES (?, ?, ?, ?, ?)",
                        UUID.randomUUID(), ev.scId(), ev.action().name(), ev.entityType(), ev.entityId());
                return null;
            }).when(auditService).record(any(AuditEvent.class));

            JdbcImportBatchRepository importRepo = new JdbcImportBatchRepository(providerOf(jdbc));
            JsonMapper jsonMapper = JsonMapper.builder().build();
            DynamicValuesImportPreviewService previewService = new DynamicValuesImportPreviewService(
                    importRepo,
                    new DynamicValuesExcelParser(),
                    new DynamicValuesTemplateGenerator(),
                    new ExcelImportProperties(Duration.ofMinutes(30), "0 */15 * * * *"),
                    jsonMapper,
                    providerOf(Clock.systemUTC()));
            IdempotencyService idempotencyService = new IdempotencyService(jdbc, new IdempotencyProperties(Duration.ofHours(24)));
            DynamicValuesImportCommitService commitService = new DynamicValuesImportCommitService(
                    importRepo, idempotencyService, auditService, jsonMapper, providerOf(Clock.systemUTC()));

            byte[] excel = buildExcel("Spindle-P21A", "OP21_TURN", "OD", 12.3400, 12.6600, 12.5000);
            setUser(designerId, "DESIGNER");
            try {
                DynamicValuesPreviewResponse preview = tx.execute(s -> previewService.preview(
                        DynamicValuesScopeType.SC,
                        scId,
                        new MockMultipartFile("file", "p21.xlsx", DynamicValuesExcelTemplate.XLSX_CONTENT_TYPE, excel)));
                DynamicValuesCommitResponse committed = tx.execute(s -> commitService.commit(
                        new DynamicValuesCommitRequest(preview.importBatchId()), UUID.randomUUID().toString()));
                assertEquals("COMMITTED", committed.status());
            } finally {
                SecurityContextHolder.clearContext();
            }

            TolerancesReadService readService = new TolerancesReadService(new JdbcOrderRepository(providerOf(jdbc)));
            ProductTolerancesResponse resp = readService.getProductTolerances(scId, scProdId);
            assertEquals("COMPLETED", resp.designStatus());
            assertEquals(0, resp.missingDynamicCount());
            assertEquals(1, resp.steps().size());
            ToleranceParameterResponse p = resp.steps().getFirst().parameters().getFirst();
            assertEquals("OD_P21", p.code());
            assertEquals("DYNAMIC", p.kind());
            assertEquals(1, p.paramOrder());
            assertEquals("12.3400", p.min().toPlainString());
            assertEquals("12.5000", p.target().toPlainString());
            assertEquals("12.6600", p.max().toPlainString());
            assertFalse(p.missing());
        });
    }

    @Test
    void readsProductWithNoValuesAsMissingAndDesignPending() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p21_missing", (conn, schema) -> {
            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            TolerancesReadService service = new TolerancesReadService(new JdbcOrderRepository(providerOf(jdbc)));

            UUID secId = UUID.randomUUID();
            UUID opId = UUID.randomUUID();
            UUID prodId = UUID.randomUUID();
            UUID scId = UUID.randomUUID();
            UUID scProdId = UUID.randomUUID();
            UUID opStepId = UUID.randomUUID();

            jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, 'SEC-21B', 'Machining')", secId);
            jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, 'OP-21B', 'Grind', ?, 'IN_HOUSE')", opId, secId);
            jdbc.update("INSERT INTO products (id, name, active) VALUES (?, 'Collar-B', TRUE)", prodId);
            jdbc.update("INSERT INTO sc_headers (id, sc_number, source, status, created_by) VALUES (?, 'SC-21B', 'MANUAL', 'ACTIVE', ?)", scId, AuditService.SYSTEM_ACTOR_ID);
            jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 3)", scProdId, scId, prodId);
            jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id, is_extra_process) VALUES (?, ?, ?, 1, 'OPERATION', ?, FALSE)", opStepId, scId, scProdId, opId);
            jdbc.update("INSERT INTO sc_product_step_parameters (id, sc_id, sc_product_id, snapshot_step_id, code, name, kind, data_type, unit, param_order) VALUES (?, ?, ?, ?, 'ID', 'Inner Dia', 'DYNAMIC', 'NUMERIC', 'mm', 1)", UUID.randomUUID(), scId, scProdId, opStepId);

            ProductTolerancesResponse resp = service.getProductTolerances(scId, scProdId);
            assertEquals("PENDING", resp.designStatus());
            assertEquals(1, resp.missingDynamicCount());
            ToleranceParameterResponse p = resp.steps().getFirst().parameters().getFirst();
            assertNull(p.min());
            assertNull(p.target());
            assertNull(p.max());
            assertTrue(p.missing());
        });
    }

    @Test
    void readsStaticPlusDynamicMixWithAllDataTypes() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p21_mix", (conn, schema) -> {
            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            TolerancesReadService service = new TolerancesReadService(new JdbcOrderRepository(providerOf(jdbc)));

            UUID secId = UUID.randomUUID();
            UUID opId = UUID.randomUUID();
            UUID prodId = UUID.randomUUID();
            UUID scId = UUID.randomUUID();
            UUID scProdId = UUID.randomUUID();
            UUID opStepId = UUID.randomUUID();
            UUID dynParamId = UUID.randomUUID();

            jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, 'SEC-21C', 'QC')", secId);
            jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, 'OP-21C', 'Inspect', ?, 'IN_HOUSE')", opId, secId);
            jdbc.update("INSERT INTO products (id, name, active) VALUES (?, 'Valve-C', TRUE)", prodId);
            jdbc.update("INSERT INTO sc_headers (id, sc_number, source, status, created_by) VALUES (?, 'SC-21C', 'MANUAL', 'ACTIVE', ?)", scId, AuditService.SYSTEM_ACTOR_ID);
            jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 2)", scProdId, scId, prodId);
            jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id, is_extra_process) VALUES (?, ?, ?, 1, 'QC', ?, FALSE)", opStepId, scId, scProdId, opId);

            jdbc.update("INSERT INTO sc_product_step_parameters (id, sc_id, sc_product_id, snapshot_step_id, code, name, kind, data_type, unit, expected_numeric, param_order) VALUES (?, ?, ?, ?, 'P_NUM', 'Length', 'STATIC', 'NUMERIC', 'mm', 12.3400, 1)", UUID.randomUUID(), scId, scProdId, opStepId);
            jdbc.update("INSERT INTO sc_product_step_parameters (id, sc_id, sc_product_id, snapshot_step_id, code, name, kind, data_type, expected_bool, param_order) VALUES (?, ?, ?, ?, 'P_YN', 'Burr Free', 'STATIC', 'YES_NO', TRUE, 2)", UUID.randomUUID(), scId, scProdId, opStepId);
            jdbc.update("INSERT INTO sc_product_step_parameters (id, sc_id, sc_product_id, snapshot_step_id, code, name, kind, data_type, options_json, expected_option_code, expected_option_label, param_order) VALUES (?, ?, ?, ?, 'P_SEL', 'Finish', 'STATIC', 'SINGLE_SELECT', '[{\"code\":\"RA1\",\"label\":\"Smooth\"},{\"code\":\"RA2\",\"label\":\"Matte\"}]'::jsonb, 'RA1', 'Smooth', 3)", UUID.randomUUID(), scId, scProdId, opStepId);
            jdbc.update("INSERT INTO sc_product_step_parameters (id, sc_id, sc_product_id, snapshot_step_id, code, name, kind, data_type, param_order) VALUES (?, ?, ?, ?, 'P_TXT', 'Notes', 'STATIC', 'TEXT', 4)", UUID.randomUUID(), scId, scProdId, opStepId);
            jdbc.update("INSERT INTO sc_product_step_parameters (id, sc_id, sc_product_id, snapshot_step_id, code, name, kind, data_type, param_order) VALUES (?, ?, ?, ?, 'P_SIG', 'Sign', 'STATIC', 'SIGNATURE', 5)", UUID.randomUUID(), scId, scProdId, opStepId);
            jdbc.update("INSERT INTO sc_product_step_parameters (id, sc_id, sc_product_id, snapshot_step_id, code, name, kind, data_type, param_order) VALUES (?, ?, ?, ?, 'P_IMG', 'Photo', 'STATIC', 'IMAGE', 6)", UUID.randomUUID(), scId, scProdId, opStepId);
            jdbc.update("INSERT INTO sc_product_step_parameters (id, sc_id, sc_product_id, snapshot_step_id, code, name, kind, data_type, unit, param_order) VALUES (?, ?, ?, ?, 'P_DYN', 'Outer Dia', 'DYNAMIC', 'NUMERIC', 'mm', 7)", dynParamId, scId, scProdId, opStepId);
            jdbc.update("INSERT INTO sc_product_dynamic_values (id, sc_id, sc_product_id, snapshot_step_id, step_parameter_id, min_value, target_value, max_value, updated_by) VALUES (?, ?, ?, ?, ?, 19.9500, 20.0000, 20.0500, ?)", UUID.randomUUID(), scId, scProdId, opStepId, dynParamId, AuditService.SYSTEM_ACTOR_ID);

            ProductTolerancesResponse resp = service.getProductTolerances(scId, scProdId);
            List<ToleranceParameterResponse> params = resp.steps().getFirst().parameters();
            assertEquals(7, params.size());
            assertEquals("12.3400", params.get(0).staticValue().toPlainString());
            assertEquals(1, params.get(0).paramOrder());
            assertEquals(Boolean.TRUE, params.get(1).expectedBool());
            assertEquals("true", params.get(1).staticText());
            assertEquals("RA1", params.get(2).expectedOptionCode());
            assertEquals("Smooth", params.get(2).expectedOptionLabel());
            assertNotNull(params.get(2).options());
            assertEquals(2, params.get(2).options().size());
            assertEquals("TEXT", params.get(3).dataType());
            assertEquals("SIGNATURE", params.get(4).dataType());
            assertEquals("IMAGE", params.get(5).dataType());
            assertEquals("20.0000", params.get(6).target().toPlainString());
            assertEquals(7, params.get(6).paramOrder());
            assertFalse(params.get(6).missing());
        });
    }

    @Test
    void readsPieceOperationTolerancesAfterRealStartProductionAndIsolatesProducts() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p21_start", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));

            JdbcOrderRepository repo = new JdbcOrderRepository(providerOf(jdbc));
            AuditService auditService = mock(AuditService.class);
            PieceGenerationService pieceGen = new PieceGenerationService(repo, auditService);
            OrderProductResolver resolver = new OrderProductResolver(repo, auditService);
            SizeCardService sizeCardService = new SizeCardService(
                    repo, resolver, new SetProductSplitter(), pieceGen,
                    auditService, mock(ApplicationEventPublisher.class), providerOf(Clock.systemUTC()));
            TolerancesReadService readService = new TolerancesReadService(repo);

            UUID secId = UUID.randomUUID();
            UUID userId = UUID.randomUUID();
            UUID opId = UUID.randomUUID();
            UUID tplId = UUID.randomUUID();
            UUID prodAId = UUID.randomUUID();
            UUID prodBId = UUID.randomUUID();
            UUID poId = UUID.randomUUID();
            UUID scId = UUID.randomUUID();
            UUID scProdAId = UUID.randomUUID();
            UUID scProdBId = UUID.randomUUID();
            UUID stepAId = UUID.randomUUID();
            UUID stepBId = UUID.randomUUID();
            UUID paramAId = UUID.randomUUID();
            UUID paramBId = UUID.randomUUID();

            tx.executeWithoutResult(s -> {
                jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, 'SEC-21D', 'Sec D')", secId);
                jdbc.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) VALUES (?, 'PM', 'pm_21d', 'hash', 'EMP-21D', ?)", userId, DEPT_ID);
                jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, 'OP-21D', 'Turn', ?, 'IN_HOUSE')", opId, secId);
                jdbc.update("INSERT INTO process_templates (id, code, name, status) VALUES (?, 'TPL-21D', 'Tpl D', 'ACTIVE')", tplId);
                jdbc.update("INSERT INTO products (id, name) VALUES (?, 'ProdA'), (?, 'ProdB')", prodAId, prodBId);
                jdbc.update("INSERT INTO purchase_orders (id, po_number, source, created_by) VALUES (?, 'PO-21D', 'MANUAL', ?)", poId, userId);
                jdbc.update("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) VALUES (?, 'SC-21D', ?, 'MANUAL', 'DRAFT_INTAKE', ?)", scId, poId, userId);
                jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity, design_confirmed) VALUES (?, ?, ?, 1, TRUE), (?, ?, ?, 1, TRUE)", scProdAId, scId, prodAId, scProdBId, scId, prodBId);
                jdbc.update("INSERT INTO sc_product_material (id, sc_product_id, sc_id, status, source) "
                        + "VALUES (?, ?, ?, 'ISSUED', 'MANUAL'), (?, ?, ?, 'ISSUED', 'MANUAL') "
                        + "ON CONFLICT (sc_product_id) DO UPDATE SET status = 'ISSUED'",
                        UUID.randomUUID(), scProdAId, scId, UUID.randomUUID(), scProdBId, scId);
                jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, source_template_id, step_order, node_type, operation_id) VALUES "
                                + "(?, ?, ?, ?, 1, 'DESIGN', NULL), (?, ?, ?, ?, 2, 'RM', NULL), (?, ?, ?, ?, 3, 'OPERATION', ?), "
                                + "(?, ?, ?, ?, 1, 'DESIGN', NULL), (?, ?, ?, ?, 2, 'RM', NULL), (?, ?, ?, ?, 3, 'OPERATION', ?)",
                        UUID.randomUUID(), scId, scProdAId, tplId,
                        UUID.randomUUID(), scId, scProdAId, tplId,
                        stepAId, scId, scProdAId, tplId, opId,
                        UUID.randomUUID(), scId, scProdBId, tplId,
                        UUID.randomUUID(), scId, scProdBId, tplId,
                        stepBId, scId, scProdBId, tplId, opId);
                jdbc.update("INSERT INTO sc_product_step_parameters (id, sc_id, sc_product_id, snapshot_step_id, code, name, kind, data_type, unit, param_order) VALUES "
                                + "(?, ?, ?, ?, 'PARAM_A', 'Param A', 'DYNAMIC', 'NUMERIC', 'mm', 1), "
                                + "(?, ?, ?, ?, 'PARAM_B', 'Param B', 'DYNAMIC', 'NUMERIC', 'mm', 1)",
                        paramAId, scId, scProdAId, stepAId,
                        paramBId, scId, scProdBId, stepBId);
                jdbc.update("INSERT INTO sc_product_dynamic_values (id, sc_id, sc_product_id, snapshot_step_id, step_parameter_id, min_value, target_value, max_value, updated_by) VALUES "
                                + "(?, ?, ?, ?, ?, 10.0000, 10.5000, 11.0000, ?), "
                                + "(?, ?, ?, ?, ?, 20.0000, 20.5000, 21.0000, ?)",
                        UUID.randomUUID(), scId, scProdAId, stepAId, paramAId, userId,
                        UUID.randomUUID(), scId, scProdBId, stepBId, paramBId, userId);
            });

            tx.executeWithoutResult(s -> sizeCardService.startProduction(scId, new SizeCardStartRequest(0L)));

            UUID pieceOpAId = jdbc.queryForObject(
                    "SELECT po.id FROM piece_operations po JOIN pieces p ON p.id = po.piece_id WHERE p.sc_product_id = ?",
                    UUID.class, scProdAId);
            UUID pieceOpBId = jdbc.queryForObject(
                    "SELECT po.id FROM piece_operations po JOIN pieces p ON p.id = po.piece_id WHERE p.sc_product_id = ?",
                    UUID.class, scProdBId);

            PieceOperationTolerancesResponse respA = readService.getPieceOperationTolerances(pieceOpAId);
            assertEquals(scProdAId, respA.scProductId());
            assertEquals("SC-21D/ProdA/001", respA.serialNumber());
            assertEquals(1, respA.parameters().size());
            assertEquals("PARAM_A", respA.parameters().getFirst().code());
            assertEquals("10.5000", respA.parameters().getFirst().target().toPlainString());

            PieceOperationTolerancesResponse respB = readService.getPieceOperationTolerances(pieceOpBId);
            assertEquals(scProdBId, respB.scProductId());
            assertEquals(1, respB.parameters().size());
            assertEquals("PARAM_B", respB.parameters().getFirst().code());
            assertEquals("20.5000", respB.parameters().getFirst().target().toPlainString());
        });
    }

    @Test
    void throws404ForMissingProductOrSizeCardMismatchOrMissingPieceOperation() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p21_404", (conn, schema) -> {
            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            TolerancesReadService service = new TolerancesReadService(new JdbcOrderRepository(providerOf(jdbc)));

            UUID prodId = UUID.randomUUID();
            UUID sc1Id = UUID.randomUUID();
            UUID sc2Id = UUID.randomUUID();
            UUID sp1Id = UUID.randomUUID();

            jdbc.update("INSERT INTO products (id, name, active) VALUES (?, 'Prod404', TRUE)", prodId);
            jdbc.update("INSERT INTO sc_headers (id, sc_number, source, status, created_by) VALUES (?, 'SC-404-1', 'MANUAL', 'ACTIVE', ?), (?, 'SC-404-2', 'MANUAL', 'ACTIVE', ?)",
                    sc1Id, AuditService.SYSTEM_ACTOR_ID, sc2Id, AuditService.SYSTEM_ACTOR_ID);
            jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 1)", sp1Id, sc1Id, prodId);

            assertThrows(NotFoundException.class, () -> service.getProductTolerances(sc2Id, sp1Id));
            assertThrows(NotFoundException.class, () -> service.getProductTolerances(UUID.randomUUID(), UUID.randomUUID()));
            assertThrows(NotFoundException.class, () -> service.getPieceOperationTolerances(UUID.randomUUID()));
        });
    }

    @Test
    void cancelledAndArchivedSizeCardsStayReadable() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p21_can_arc", (conn, schema) -> {
            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            TolerancesReadService service = new TolerancesReadService(new JdbcOrderRepository(providerOf(jdbc)));

            UUID prodId = UUID.randomUUID();
            UUID scCanId = UUID.randomUUID();
            UUID scArcId = UUID.randomUUID();
            UUID spCanId = UUID.randomUUID();
            UUID spArcId = UUID.randomUUID();

            jdbc.update("INSERT INTO products (id, name, active) VALUES (?, 'ProdCA', TRUE)", prodId);
            jdbc.update("INSERT INTO sc_headers (id, sc_number, source, status, created_by, cancel_reason, cancelled_by, cancelled_at) "
                            + "VALUES (?, 'SC-CAN', 'MANUAL', 'CANCELLED', ?, 'Test cancellation reason', ?, NOW())",
                    scCanId, AuditService.SYSTEM_ACTOR_ID, AuditService.SYSTEM_ACTOR_ID);
            jdbc.update("INSERT INTO sc_headers (id, sc_number, source, status, created_by) VALUES (?, 'SC-ARC', 'MANUAL', 'ARCHIVED', ?)",
                    scArcId, AuditService.SYSTEM_ACTOR_ID);
            jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 2), (?, ?, ?, 3)",
                    spCanId, scCanId, prodId, spArcId, scArcId, prodId);

            assertEquals(spCanId, service.getProductTolerances(scCanId, spCanId).scProductId());
            assertEquals(spArcId, service.getProductTolerances(scArcId, spArcId).scProductId());
        });
    }

    @Test
    void enforcesSqlStatementCountsAtMost3AndAtMost2() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p21_sqlcnt", (conn, schema) -> {
            AtomicInteger sqlCount = new AtomicInteger();
            DataSource countingDs = wrapCountingDataSource(DatabaseTestSupport.getSharedDataSource(cfg, schema), sqlCount);
            JdbcTemplate jdbc = new JdbcTemplate(countingDs);
            TolerancesReadService service = new TolerancesReadService(new JdbcOrderRepository(providerOf(jdbc)));

            UUID secId = UUID.randomUUID();
            UUID opId = UUID.randomUUID();
            UUID prodId = UUID.randomUUID();
            UUID scId = UUID.randomUUID();
            UUID spId = UUID.randomUUID();
            UUID opStepId = UUID.randomUUID();
            UUID pieceId = UUID.randomUUID();
            UUID pieceOpId = UUID.randomUUID();

            jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, 'SEC-21E', 'Sec E')", secId);
            jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, 'OP-21E', 'Grind', ?, 'IN_HOUSE')", opId, secId);
            jdbc.update("INSERT INTO products (id, name, active) VALUES (?, 'ProdE', TRUE)", prodId);
            jdbc.update("INSERT INTO sc_headers (id, sc_number, source, status, created_by) VALUES (?, 'SC-21E', 'MANUAL', 'ACTIVE', ?)", scId, AuditService.SYSTEM_ACTOR_ID);
            jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 1)", spId, scId, prodId);
            jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id) VALUES (?, ?, ?, 1, 'OPERATION', ?)", opStepId, scId, spId, opId);
            jdbc.update("INSERT INTO sc_product_step_parameters (id, sc_id, sc_product_id, snapshot_step_id, code, name, kind, data_type, unit, expected_numeric, param_order) VALUES (?, ?, ?, ?, 'LEN', 'Length', 'STATIC', 'NUMERIC', 'mm', 12.3400, 1)", UUID.randomUUID(), scId, spId, opStepId);
            jdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status) VALUES (?, ?, ?, 1, 'SC-21E/ProdE/001', 'IN_PRODUCTION')", pieceId, scId, spId);
            jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) VALUES (?, ?, ?, ?, 1, 'READY')", pieceOpId, scId, pieceId, opStepId);

            sqlCount.set(0);
            service.getProductTolerances(scId, spId);
            assertTrue(sqlCount.get() <= 3, "Expected <= 3 SQL statements, got " + sqlCount.get());

            sqlCount.set(0);
            service.getPieceOperationTolerances(pieceOpId);
            assertTrue(sqlCount.get() <= 2, "Expected <= 2 SQL statements, got " + sqlCount.get());
        });
    }

    @Test
    void preservesExactDecimalScaleFromPhase17Convention() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p21_dec", (conn, schema) -> {
            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            TolerancesReadService service = new TolerancesReadService(new JdbcOrderRepository(providerOf(jdbc)));

            UUID secId = UUID.randomUUID();
            UUID opId = UUID.randomUUID();
            UUID prodId = UUID.randomUUID();
            UUID scId = UUID.randomUUID();
            UUID spId = UUID.randomUUID();
            UUID opStepId = UUID.randomUUID();
            UUID dynId = UUID.randomUUID();

            jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, 'SEC-21F', 'Sec F')", secId);
            jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, 'OP-21F', 'Grind', ?, 'IN_HOUSE')", opId, secId);
            jdbc.update("INSERT INTO products (id, name, active) VALUES (?, 'ProdF', TRUE)", prodId);
            jdbc.update("INSERT INTO sc_headers (id, sc_number, source, status, created_by) VALUES (?, 'SC-21F', 'MANUAL', 'ACTIVE', ?)", scId, AuditService.SYSTEM_ACTOR_ID);
            jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 1)", spId, scId, prodId);
            jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id) VALUES (?, ?, ?, 1, 'OPERATION', ?)", opStepId, scId, spId, opId);
            jdbc.update("INSERT INTO sc_product_step_parameters (id, sc_id, sc_product_id, snapshot_step_id, code, name, kind, data_type, unit, expected_numeric, param_order) VALUES (?, ?, ?, ?, 'ST', 'Static', 'STATIC', 'NUMERIC', 'mm', 12.3400, 1)", UUID.randomUUID(), scId, spId, opStepId);
            jdbc.update("INSERT INTO sc_product_step_parameters (id, sc_id, sc_product_id, snapshot_step_id, code, name, kind, data_type, unit, param_order) VALUES (?, ?, ?, ?, 'DY', 'Dynamic', 'DYNAMIC', 'NUMERIC', 'mm', 2)", dynId, scId, spId, opStepId);
            jdbc.update("INSERT INTO sc_product_dynamic_values (id, sc_id, sc_product_id, snapshot_step_id, step_parameter_id, min_value, target_value, max_value, updated_by) VALUES (?, ?, ?, ?, ?, 12.3400, 12.5000, 12.6600, ?)", UUID.randomUUID(), scId, spId, opStepId, dynId, AuditService.SYSTEM_ACTOR_ID);

            ProductTolerancesResponse resp = service.getProductTolerances(scId, spId);
            List<ToleranceParameterResponse> params = resp.steps().getFirst().parameters();
            assertEquals("12.3400", params.get(0).staticValue().toPlainString());
            assertEquals("12.3400", params.get(1).min().toPlainString());
            assertEquals("12.5000", params.get(1).target().toPlainString());
            assertEquals("12.6600", params.get(1).max().toPlainString());
        });
    }

    @Test
    void verifiesSixRolePermissionGrantsInMigratedDatabase() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p21_roles", (conn, schema) -> {
            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            for (String role : List.of("ADMIN", "PM", "DESIGNER", "OPERATOR", "QC", "MANAGEMENT")) {
                Integer cnt = jdbc.queryForObject(
                        "SELECT COUNT(*) FROM role_permissions rp "
                                + "JOIN roles r ON r.id = rp.role_id "
                                + "WHERE r.name = ? AND rp.permission = 'SC_STATUS_VIEW'",
                        Integer.class, role);
                assertEquals(1, cnt, "Role " + role + " must have SC_STATUS_VIEW in DB");
            }
        });
    }

    private static byte[] buildExcel(String productName, String opCode, String paramCode, double min, double max, double target) throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet s = wb.createSheet("DynamicValues");
            Row h = s.createRow(0);
            for (int i = 0; i < DynamicValuesExcelTemplate.CANONICAL_HEADERS.size(); i++) {
                h.createCell(i).setCellValue(DynamicValuesExcelTemplate.CANONICAL_HEADERS.get(i));
            }
            Row r = s.createRow(1);
            r.createCell(0).setCellValue(productName);
            r.createCell(1).setCellValue(opCode);
            r.createCell(2).setCellValue(paramCode);
            r.createCell(3).setCellValue(min);
            r.createCell(4).setCellValue(max);
            r.createCell(5).setCellValue(target);
            wb.write(out);
            return out.toByteArray();
        }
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

    private static <T> ObjectProvider<T> providerOf(T instance) {
        return new ObjectProvider<>() {
            @Override public T getObject() { return instance; }
            @Override public T getObject(Object... args) { return instance; }
            @Override public T getIfAvailable() { return instance; }
            @Override public T getIfAvailable(java.util.function.Supplier<T> defaultSupplier) { return instance; }
            @Override public T getIfUnique() { return instance; }
        };
    }
}
