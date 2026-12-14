package com.velan.production.dashboard;

import com.velan.production.order.api.PieceReadPort;
import com.velan.production.order.api.PieceSummaryResponse;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.persistence.PageQuery;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionRepository;
import com.velan.production.shared.security.PermissionService;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class DrillDownDataScopeDbTests {

    @Test
    void drilldownPiecesEnforcesRoleScopeAndFiltersCannotWiden() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p39_dd", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);

            UUID deptId = UUID.randomUUID();
            UUID secId = UUID.randomUUID();
            UUID op1User = UUID.randomUUID();
            UUID op2User = UUID.randomUUID();
            UUID opId = UUID.randomUUID();
            UUID prodId = UUID.randomUUID();
            UUID scId = UUID.randomUUID();
            UUID scProdId = UUID.randomUUID();
            UUID stepId = UUID.randomUUID();
            UUID pOp1 = UUID.randomUUID();
            UUID pOp2 = UUID.randomUUID();
            UUID pQc = UUID.randomUUID();

            jdbc.update("INSERT INTO departments (id, code, name) VALUES (?, 'D1', 'Dept 1')", deptId);
            jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, 'S1', 'Sec 1')", secId);
            jdbc.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) VALUES (?, 'Op1', 'op1_dd', 'h', 'E1', ?)",
                    op1User, deptId);
            jdbc.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) VALUES (?, 'Op2', 'op2_dd', 'h', 'E2', ?)",
                    op2User, deptId);
            jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, 'OP1', 'Turn', ?, 'IN_HOUSE')", opId, secId);
            jdbc.update("INSERT INTO products (id, name) VALUES (?, 'Valve')", prodId);
            jdbc.update("INSERT INTO sc_headers (id, sc_number, source, status, created_by) VALUES (?, 'SC-DD', 'MANUAL', 'ACTIVE', ?)",
                    scId, op1User);
            jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 3)", scProdId, scId, prodId);
            jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id) VALUES (?, ?, ?, 1, 'OPERATION', ?)",
                    stepId, scId, scProdId, opId);

            jdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_number, serial_no, status) VALUES (?, ?, ?, 'SN-1', 1, 'IN_PRODUCTION')",
                    pOp1, scId, scProdId);
            jdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_number, serial_no, status) VALUES (?, ?, ?, 'SN-2', 2, 'IN_PRODUCTION')",
                    pOp2, scId, scProdId);
            jdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_number, serial_no, status) VALUES (?, ?, ?, 'SN-3', 3, 'ON_HOLD_QC_FAILED')",
                    pQc, scId, scProdId);

            jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, status, scheduled_operator_id) VALUES (?, ?, ?, ?, 'PENDING', ?)",
                    UUID.randomUUID(), scId, pOp1, stepId, op1User);
            jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, status, scheduled_operator_id) VALUES (?, ?, ?, ?, 'PENDING', ?)",
                    UUID.randomUUID(), scId, pOp2, stepId, op2User);

            var bf = new StaticListableBeanFactory(Map.of("namedParameterJdbcTemplate", new NamedParameterJdbcTemplate(ds)));
            var shopFloorRepo = new JdbcDashboardShopFloorRepository(bf.getBeanProvider(NamedParameterJdbcTemplate.class));

            PermissionRepository permRepo = mock(PermissionRepository.class);
            for (UUID u : List.of(op1User, op2User)) {
                when(permRepo.findUserOverrides(u)).thenReturn(Map.of());
                when(permRepo.findRolePermissions(u)).thenReturn(Set.of("DASHBOARD_VIEW"));
            }

            List<PieceSummaryResponse> allPieces = List.of(
                    new PieceSummaryResponse(pOp1, scId, scProdId, "SN-1", 1, "IN_PRODUCTION", false, Instant.now(), Instant.now()),
                    new PieceSummaryResponse(pOp2, scId, scProdId, "SN-2", 2, "IN_PRODUCTION", false, Instant.now(), Instant.now()),
                    new PieceSummaryResponse(pQc, scId, scProdId, "SN-3", 3, "ON_HOLD_QC_FAILED", false, Instant.now(), Instant.now()));
            PieceReadPort pieceReadPort = (s, p, st, sn, pg, sz) -> {
                var items = st == null ? allPieces : allPieces.stream().filter(x -> st.equals(x.status())).toList();
                return new PageQuery.PageResult<>(items, items.size(), pg, sz, 1);
            };

            DashboardSummaryService service = new DashboardSummaryService(
                    new DashboardScopeResolver(new PermissionService(permRepo)),
                    new DashboardCacheService(),
                    mock(ShopFloorService.class), mock(VendorDashboardService.class),
                    mock(QualityDashboardService.class), mock(ScProgressDashboardService.class),
                    pieceReadPort, shopFloorRepo);

            // OPERATOR op1 sees only pOp1 (never pOp2, even with scId filter)
            var op1Res = service.drillDownPieces(new AuthenticatedUser(op1User, "OP1", List.of("OPERATOR"), false), scId, null, 0, 50);
            assertEquals(1, op1Res.items().size());
            assertEquals(pOp1, op1Res.items().getFirst().pieceId());

            // QC sees only pQc
            var qcRes = service.drillDownPieces(new AuthenticatedUser(op1User, "QC1", List.of("QC"), false), scId, null, 0, 50);
            assertEquals(1, qcRes.items().size());
            assertEquals(pQc, qcRes.items().getFirst().pieceId());

            // PM / ADMIN / MANAGEMENT / DESIGNER see all 3
            var pmRes = service.drillDownPieces(new AuthenticatedUser(op1User, "PM1", List.of("PM"), false), scId, null, 0, 50);
            assertEquals(3, pmRes.items().size());
        });
    }
}
