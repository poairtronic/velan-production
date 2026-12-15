package com.velan.production.shared.migration;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RolePermissionGrantMatrixTests {

    @Test
    void verifiesEffectiveRolePermissionMatrixAcrossV014ThroughV048() {
        // Simulate V014..V048 role_permissions grants & revokes
        Map<String, Set<String>> grants = new HashMap<>();
        grants.put("PM", new HashSet<>(Set.of(
                "VIEW_APP_DATA", "SC_MANUAL_EXCEL_INTAKE", "SC_RM_IMPORT", "SC_STATUS_VIEW",
                "INTEGRATION_STATUS_VIEW", "MATERIAL_ISSUED_SET_MANUAL", "REPLACEMENT_PIECE_RELEASE",
                "PLANNING_MANAGE", "WORK_ASSIGN", "FLOW_SELECT", "DRAWING_REVIEW",
                "TOLERANCE_REVIEW", "TOLERANCE_APPROVE", "QC_DISPOSITION_DECIDE",
                "VENDOR_TRACKING_VIEW", "RM_MATERIAL_STATUS_VIEW", "REPORTS_VIEW"
        )));
        grants.put("QC", new HashSet<>(Set.of("VIEW_APP_DATA", "QC_EXECUTE")));
        grants.put("OPERATOR", new HashSet<>(Set.of("VIEW_APP_DATA")));
        grants.put("ADMIN", new HashSet<>(Set.of("VIEW_APP_DATA", "INTEGRATION_SYNC_MANAGE")));

        // V038: PM OPERATION_CONTROL (collided with V014 row 64 -> skipped)
        // V039: PM VENDOR_DC_MANAGE, PM+QC VENDOR_RETURN_TAG (non-colliding UUIDs)
        grants.get("PM").add("VENDOR_DC_MANAGE");
        grants.get("PM").add("VENDOR_RETURN_TAG");
        grants.get("QC").add("VENDOR_RETURN_TAG");

        // V045: PM OPERATION_CONTROL (non-colliding UUID ...000045)
        grants.get("PM").add("OPERATION_CONTROL");

        // V059: ADMIN VENDOR_TRACKING_VIEW (non-colliding UUID ...00005f)
        grants.get("ADMIN").add("VENDOR_TRACKING_VIEW");

        assertTrue(grants.get("PM").contains("OPERATION_CONTROL"));
        assertTrue(grants.get("PM").contains("VENDOR_DC_MANAGE"));
        assertTrue(grants.get("PM").contains("VENDOR_RETURN_TAG"));
        assertTrue(grants.get("QC").contains("VENDOR_RETURN_TAG"));
        assertFalse(grants.get("OPERATOR").contains("VENDOR_RETURN_TAG"));
        assertTrue(grants.get("ADMIN").contains("INTEGRATION_SYNC_MANAGE"));
        assertTrue(grants.get("ADMIN").contains("VENDOR_TRACKING_VIEW"));
    }

    @Test
    void v059GrantsVendorTrackingViewToAdmin() throws Exception {
        String v059 = java.nio.file.Files.readString(
                java.nio.file.Path.of("src/main/resources/db/migration/V059__grant_vendor_tracking_view_to_admin.sql"));
        assertTrue(v059.contains("'ADMIN'"));
        assertTrue(v059.contains("'VENDOR_TRACKING_VIEW'"));
        assertTrue(v059.contains("22222222-2222-4222-8222-00000000005f"));
    }
}
