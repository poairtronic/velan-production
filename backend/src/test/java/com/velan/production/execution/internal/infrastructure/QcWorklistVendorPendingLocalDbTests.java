package com.velan.production.execution.internal.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.velan.production.execution.api.QcWorklistSummaryResponse;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;

class QcWorklistVendorPendingLocalDbTests {

    @Test
    void vendorPendingRules_matchGrid_forRmModeAndLegacyMode() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_qc_wl_vnd", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            @SuppressWarnings("unchecked")
            ObjectProvider<JdbcTemplate> provider = mock(ObjectProvider.class);
            when(provider.getIfAvailable()).thenReturn(jdbc);

            UUID deptId = UUID.randomUUID();
            UUID secId = UUID.randomUUID();
            UUID userId = UUID.randomUUID();
            UUID roleId = jdbc.queryForObject("SELECT id FROM roles WHERE name = 'PM' LIMIT 1", UUID.class);
            UUID opIh = UUID.randomUUID();
            UUID opVnd = UUID.randomUUID();
            UUID prodId = UUID.randomUUID();
            UUID vendorId = UUID.randomUUID();
            UUID scId = UUID.randomUUID();
            UUID scProdId = UUID.randomUUID();
            UUID step1 = UUID.randomUUID();
            UUID step2 = UUID.randomUUID();

            jdbc.update("INSERT INTO departments (id, code, name, active) VALUES (?, 'D1', 'Dept 1', TRUE)", deptId);
            jdbc.update("INSERT INTO sections (id, code, name, active) VALUES (?, 'S1', 'Sec 1', TRUE)", secId);
            jdbc.update("INSERT INTO users (id, login, employee_id, name, department_id, password_hash, active, must_change_password) VALUES (?, 'qc_wl_u1', 'EMP-WL-1', 'User 1', ?, 'x', TRUE, FALSE)", userId, deptId);
            jdbc.update("INSERT INTO user_roles (id, user_id, role_id) VALUES (?, ?, ?)", UUID.randomUUID(), userId, roleId);
            jdbc.update("INSERT INTO operations (id, section_id, code, name, kind, active) VALUES (?, ?, 'IH1', 'Turn', 'IN_HOUSE', TRUE)", opIh, secId);
            jdbc.update("INSERT INTO operations (id, section_id, code, name, kind, active) VALUES (?, ?, 'V1', 'CNC', 'VENDOR', TRUE)", opVnd, secId);
            jdbc.update("INSERT INTO products (id, name, active) VALUES (?, 'Prod 1', TRUE)", prodId);
            jdbc.update("INSERT INTO vendors (id, code, name, active) VALUES (?, 'VND1', 'Vendor 1', TRUE)", vendorId);
            jdbc.update("INSERT INTO sc_headers (id, sc_number, status, source, created_by) VALUES (?, 'SC-WL-1', 'ACTIVE', 'MANUAL', ?)", scId, userId);
            jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 3)", scProdId, scId, prodId);
            jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id, is_extra_process) VALUES (?, ?, ?, 1, 'OPERATION', ?, FALSE)", step1, scId, scProdId, opIh);
            jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id, is_extra_process) VALUES (?, ?, ?, 2, 'OPERATION', ?, FALSE)", step2, scId, scProdId, opVnd);

            // Piece 1: untagged PENDING (prev PASSED)
            UUID p1 = UUID.randomUUID();
            jdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status) VALUES (?, ?, ?, 1, 'SC-WL-1-001', 'IN_PRODUCTION')", p1, scId, scProdId);
            jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) VALUES (?, ?, ?, ?, 1, 'PASSED')", UUID.randomUUID(), scId, p1, step1);
            jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) VALUES (?, ?, ?, ?, 1, 'PENDING')", UUID.randomUUID(), scId, p1, step2);

            // Piece 2: RM-marked PENDING (WAITING_FOR_DC, NOT returned yet)
            UUID vmWaiting = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO vendor_marks (id, sc_id, sc_product_id, snapshot_step_id, operation_id, vendor_id, quantity, status, created_by, request_id, verification_mode)
                    VALUES (?, ?, ?, ?, ?, ?, 1, 'WAITING_FOR_DC', ?, ?, 'PRODUCTION')
                    """, vmWaiting, scId, scProdId, step2, opVnd, vendorId, userId, UUID.randomUUID());
            UUID p2 = UUID.randomUUID();
            jdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status) VALUES (?, ?, ?, 2, 'SC-WL-1-002', 'IN_PRODUCTION')", p2, scId, scProdId);
            jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) VALUES (?, ?, ?, ?, 1, 'PASSED')", UUID.randomUUID(), scId, p2, step1);
            jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status, vendor_mark_id) VALUES (?, ?, ?, ?, 1, 'PENDING', ?)", UUID.randomUUID(), scId, p2, step2, vmWaiting);

            // Piece 3: RM-marked QC_PENDING (RETURNED, PRODUCTION mode)
            UUID vmReturned = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO vendor_marks (id, sc_id, sc_product_id, snapshot_step_id, operation_id, vendor_id, quantity, dc_linked_quantity, returned_quantity, status, created_by, request_id, verification_mode)
                    VALUES (?, ?, ?, ?, ?, ?, 1, 1, 1, 'RETURNED', ?, ?, 'PRODUCTION')
                    """, vmReturned, scId, scProdId, step2, opVnd, vendorId, userId, UUID.randomUUID());
            UUID p3 = UUID.randomUUID();
            jdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status) VALUES (?, ?, ?, 3, 'SC-WL-1-003', 'IN_PRODUCTION')", p3, scId, scProdId);
            jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) VALUES (?, ?, ?, ?, 1, 'PASSED')", UUID.randomUUID(), scId, p3, step1);
            jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status, vendor_mark_id) VALUES (?, ?, ?, ?, 1, 'QC_PENDING', ?)", UUID.randomUUID(), scId, p3, step2, vmReturned);

            JdbcWorklistRepository repo = new JdbcWorklistRepository(provider);

            // RM vendor request mode ON: only Piece 3 (QC_PENDING) appears
            repo.setVendorRequestEnabled(true);
            assertEquals(1L, repo.countQcWorklistItems(null, scId, scProdId, step2, null, Set.of(secId)));
            assertEquals(1, repo.findQcWorklistItems(null, scId, scProdId, step2, null, Set.of(secId), 50, 0).size());
            List<QcWorklistSummaryResponse.QcSummaryItem> rmSum = repo.findQcWorklistSummary(null, userId, Set.of(secId));
            assertEquals(1, rmSum.size());
            assertEquals(1L, rmSum.getFirst().qcPendingCount());

            // Legacy mode OFF: Piece 1 (untagged PENDING) + Piece 3 (QC_PENDING); Piece 2 (WAITING_FOR_DC) stays excluded
            repo.setVendorRequestEnabled(false);
            assertEquals(2L, repo.countQcWorklistItems(null, scId, scProdId, step2, null, Set.of(secId)));
            assertEquals(2, repo.findQcWorklistItems(null, scId, scProdId, step2, null, Set.of(secId), 50, 0).size());
            List<QcWorklistSummaryResponse.QcSummaryItem> legSum = repo.findQcWorklistSummary(null, userId, Set.of(secId));
            assertEquals(1, legSum.size());
            assertEquals(2L, legSum.getFirst().qcPendingCount());
        });
    }
}
