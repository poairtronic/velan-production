package com.velan.production.order.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.velan.production.engineering.api.ProcessTemplateCreateRequest;
import com.velan.production.engineering.api.ProcessTemplateDetailResponse;
import com.velan.production.engineering.api.ProcessTemplateVersionRequest;
import com.velan.production.engineering.internal.application.ProcessTemplateService;
import com.velan.production.engineering.internal.infrastructure.JdbcProcessTemplateRepository;
import com.velan.production.order.internal.application.OrderProductResolver;
import com.velan.production.order.internal.application.ProductTemplateSelectionService;
import com.velan.production.order.internal.application.SizeCardProductService;
import com.velan.production.order.internal.infrastructure.JdbcOrderRepository;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.security.AuthenticatedUser;
import java.sql.Statement;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class SizeCardProductUpdateGuardIntegrationTests {

    @Test
    void updateProductGuardsProductIdSwapWhenTemplateOrDynamicValuesExistWhileKeepingQuantityEditsUnchanged()
            throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_q14_guard", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
            JsonMapper jsonMapper = JsonMapper.builder().build();

            UUID deptId = UUID.randomUUID();
            UUID secId = UUID.randomUUID();
            UUID userId = UUID.randomUUID();
            UUID paramId = UUID.randomUUID();
            UUID op1 = UUID.randomUUID();
            UUID prodOldId = UUID.randomUUID();
            UUID prodTplOnlyId = UUID.randomUUID();
            UUID prodNewId = UUID.randomUUID();
            UUID prodNew2Id = UUID.randomUUID();
            UUID poId = UUID.randomUUID();
            UUID scId = UUID.randomUUID();
            UUID scProdDynId = UUID.randomUUID();
            UUID scProdTplOnlyId = UUID.randomUUID();

            try (Statement st = conn.createStatement()) {
                st.execute("INSERT INTO departments (id, code, name) VALUES ('" + deptId + "', 'D182', 'Dept 182')");
                st.execute("INSERT INTO sections (id, code, name) VALUES ('" + secId + "', 'S182', 'Sec 182')");
                st.execute("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                        + "VALUES ('" + userId + "', 'PM 182', 'pm182', 'hash', 'EMP-182', '" + deptId + "')");
                st.execute("INSERT INTO parameters (id, code, name, kind, data_type, unit, active) "
                        + "VALUES ('" + paramId + "', 'OD182', 'Outer Dia', 'DYNAMIC', 'NUMERIC', 'mm', TRUE)");
                st.execute("INSERT INTO operations (id, code, name, section_id, kind, active) "
                        + "VALUES ('" + op1 + "', 'OP182', 'Turning', '" + secId + "', 'IN_HOUSE', TRUE)");
                st.execute("INSERT INTO operation_parameters (id, operation_id, parameter_id, position) "
                        + "VALUES ('" + UUID.randomUUID() + "', '" + op1 + "', '" + paramId + "', 1)");
                st.execute("INSERT INTO products (id, name, active) VALUES ('" + prodOldId + "', 'APG Old', TRUE)");
                st.execute("INSERT INTO products (id, name, active) VALUES ('" + prodTplOnlyId + "', 'APG TplOnly', TRUE)");
                st.execute("INSERT INTO products (id, name, active) VALUES ('" + prodNewId + "', 'APG New', TRUE)");
                st.execute("INSERT INTO products (id, name, active) VALUES ('" + prodNew2Id + "', 'APG New 2', TRUE)");
                st.execute("INSERT INTO purchase_orders (id, po_number, source, status, created_by) "
                        + "VALUES ('" + poId + "', 'PO-182', 'MANUAL', 'ACTIVE', '" + userId + "')");
                st.execute("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) "
                        + "VALUES ('" + scId + "', 'SC-182', '" + poId + "', 'MANUAL', 'DRAFT_INTAKE', '" + userId + "')");
                st.execute("INSERT INTO sc_products (id, sc_id, product_id, quantity) "
                        + "VALUES ('" + scProdDynId + "', '" + scId + "', '" + prodOldId + "', 10)");
                st.execute("INSERT INTO sc_products (id, sc_id, product_id, quantity) "
                        + "VALUES ('" + scProdTplOnlyId + "', '" + scId + "', '" + prodTplOnlyId + "', 8)");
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
                Map<String, Object> detailsMap = new LinkedHashMap<>();
                if (ev.oldValue() != null) {
                    detailsMap.put("oldValue", ev.oldValue());
                }
                if (ev.newValue() != null) {
                    detailsMap.put("newValue", ev.newValue());
                }
                if (ev.reason() != null) {
                    detailsMap.put("reason", ev.reason());
                }
                String detailsJson = jsonMapper.writeValueAsString(detailsMap);
                jdbc.update(
                        "INSERT INTO audit_logs (id, sc_id, action, entity_type, entity_id, details) "
                                + "VALUES (?, ?, ?, ?, ?, ?::jsonb)",
                        UUID.randomUUID(), ev.scId(), ev.action().name(), ev.entityType(), ev.entityId(), detailsJson);
                return null;
            }).when(auditService).record(any(AuditEvent.class));

            JdbcProcessTemplateRepository tplRepo = new JdbcProcessTemplateRepository(jdbcProvider);
            ProcessTemplateService tplService = new ProcessTemplateService(tplRepo, auditService, clockProvider);
            JdbcOrderRepository orderRepo = new JdbcOrderRepository(jdbcProvider);
            ProductTemplateSelectionService selectionService = new ProductTemplateSelectionService(
                    orderRepo, tplService, tplService, auditService, clockProvider);
            SizeCardProductService productService = new SizeCardProductService(
                    orderRepo, new OrderProductResolver(orderRepo, auditService), auditService, clockProvider);

            AuthenticatedUser principal = new AuthenticatedUser(userId, "EMP-182", List.of("PM"), false);
            SecurityContextHolder.getContext().setAuthentication(
                    new UsernamePasswordAuthenticationToken(principal, null, List.of()));
            try {
                ProcessTemplateDetailResponse tpl = tplService.create(
                        new ProcessTemplateCreateRequest("TPL-182", "Flow 182", null, List.of(op1)));
                tpl = tplService.activate(tpl.id(), new ProcessTemplateVersionRequest(tpl.version()));
                UUID tplId = tpl.id();

                ProductTemplateSelectionResponse selDyn = tx.execute(st -> selectionService.selectTemplate(
                        scId, scProdDynId, new SelectProductTemplateRequest(tplId, 0L)));
                tx.execute(st -> selectionService.selectTemplate(
                        scId, scProdTplOnlyId, new SelectProductTemplateRequest(tplId, 0L)));

                UUID opStepId = selDyn.steps().stream()
                        .filter(s -> "OPERATION".equals(s.nodeType())).findFirst().orElseThrow().id();
                try (Statement st = conn.createStatement()) {
                    UUID spParamId = UUID.randomUUID();
                    st.execute("INSERT INTO sc_product_step_parameters "
                            + "(id, sc_id, sc_product_id, snapshot_step_id, source_parameter_id, code, name, kind, data_type, param_order) "
                            + "VALUES ('" + spParamId + "', '" + scId + "', '" + scProdDynId + "', '" + opStepId
                            + "', '" + paramId + "', 'OD182', 'Outer Dia', 'DYNAMIC', 'NUMERIC', 1)");
                    st.execute("INSERT INTO sc_product_dynamic_values "
                            + "(id, sc_id, sc_product_id, snapshot_step_id, step_parameter_id, min_value, max_value, target_value, updated_by) "
                            + "VALUES ('" + UUID.randomUUID() + "', '" + scId + "', '" + scProdDynId + "', '" + opStepId
                            + "', '" + spParamId + "', 9.5, 10.5, 10.0, '" + userId + "')");
                }

                // 1. Quantity-only edit works WITHOUT confirmOverwriteDynamicValues and preserves template + dynamic values
                SizeCardProductResponse qtyUpdated = tx.execute(st -> productService.updateProduct(
                        scId, scProdDynId, new UpdateSizeCardProductRequest("apg old", 25, 1L, false)));
                assertEquals(25, qtyUpdated.quantity());
                assertEquals(prodOldId, qtyUpdated.productId());
                assertEquals(tplId, qtyUpdated.selectedTemplate().templateId());
                assertEquals(1, jdbc.queryForObject(
                        "SELECT COUNT(*) FROM sc_product_dynamic_values WHERE sc_product_id = ?",
                        Integer.class, scProdDynId));

                // 2. Product swap on scProdDynId without confirmOverwriteDynamicValues=true -> 409 Conflict
                ConflictException dynConflict = assertThrows(ConflictException.class, () -> tx.execute(st ->
                        productService.updateProduct(
                                scId, scProdDynId, new UpdateSizeCardProductRequest("APG New", 25, 2L, false))));
                assertTrue(dynConflict.getMessage().contains("1 imported dynamic value(s)"));
                assertEquals(1, jdbc.queryForObject(
                        "SELECT COUNT(*) FROM sc_product_dynamic_values WHERE sc_product_id = ?",
                        Integer.class, scProdDynId));

                // 3. Product swap on scProdTplOnlyId (template only, 0 dynamic values) without flag -> 409 Conflict
                ConflictException tplConflict = assertThrows(ConflictException.class, () -> tx.execute(st ->
                        productService.updateProduct(
                                scId, scProdTplOnlyId, new UpdateSizeCardProductRequest("APG New 2", 8, 1L, false))));
                assertTrue(tplConflict.getMessage().contains("selected process template"));

                // 4. Product swap on scProdDynId WITH confirmOverwriteDynamicValues=true -> wipes + writes 17.7 audit
                SizeCardProductResponse swapped = tx.execute(st -> productService.updateProduct(
                        scId, scProdDynId, new UpdateSizeCardProductRequest("APG New", 30, 2L, false, true)));
                assertEquals(prodNewId, swapped.productId());
                assertEquals(30, swapped.quantity());
                assertNull(swapped.selectedTemplate());
                assertEquals(0, jdbc.queryForObject(
                        "SELECT COUNT(*) FROM sc_product_dynamic_values WHERE sc_product_id = ?",
                        Integer.class, scProdDynId));
                assertEquals(0, jdbc.queryForObject(
                        "SELECT COUNT(*) FROM sc_product_template_steps WHERE sc_product_id = ?",
                        Integer.class, scProdDynId));

                String auditJson = jdbc.queryForObject(
                        "SELECT details::text FROM audit_logs WHERE entity_type = 'sc_product_dynamic_values' AND entity_id = ?",
                        String.class, scProdDynId.toString());
                JsonNode oldNode = jsonMapper.readTree(auditJson).get("oldValue");
                assertEquals(1, oldNode.get("totalDeletedCount").asInt());
                assertEquals("OP182", oldNode.get("deletedValues").get(0).get("operationCode").asString());
            } finally {
                SecurityContextHolder.clearContext();
            }
        });
    }
}
