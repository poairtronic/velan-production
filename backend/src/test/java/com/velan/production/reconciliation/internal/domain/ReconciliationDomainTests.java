package com.velan.production.reconciliation.internal.domain;

import com.velan.production.shared.security.PermissionCatalog;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReconciliationDomainTests {

    @Test
    void severityMappingMatchesOwnerDecisionQ42_10() {
        assertEquals(ReconciliationSeverity.HIGH, ReconciliationMismatchType.ECR_DEAD_LETTER.defaultSeverity());
        assertEquals(ReconciliationSeverity.HIGH, ReconciliationMismatchType.ECR_AMBIGUOUS_TIMEOUT.defaultSeverity());
        assertEquals(ReconciliationSeverity.HIGH, ReconciliationMismatchType.SC_MISSING_IN_PRODUCTION.defaultSeverity());
        assertEquals(ReconciliationSeverity.HIGH, ReconciliationMismatchType.SC_MISSING_IN_RM.defaultSeverity());
        assertEquals(ReconciliationSeverity.HIGH, ReconciliationMismatchType.SC_QUANTITY_MISMATCH.defaultSeverity());
        assertEquals(ReconciliationSeverity.HIGH, ReconciliationMismatchType.VENDOR_DC_QTY_MISMATCH.defaultSeverity());

        assertEquals(ReconciliationSeverity.MEDIUM, ReconciliationMismatchType.MATERIAL_ISSUE_MISMATCH.defaultSeverity());
        assertEquals(ReconciliationSeverity.MEDIUM, ReconciliationMismatchType.ECR_PENDING_STALE.defaultSeverity());
        assertEquals(ReconciliationSeverity.MEDIUM, ReconciliationMismatchType.ECR_SENT_NO_REPORT.defaultSeverity());
        assertEquals(ReconciliationSeverity.MEDIUM, ReconciliationMismatchType.VENDOR_DC_UNLINKED.defaultSeverity());
        assertEquals(ReconciliationSeverity.MEDIUM, ReconciliationMismatchType.VENDOR_DC_STATUS_MISMATCH.defaultSeverity());

        assertEquals(ReconciliationSeverity.LOW, ReconciliationMismatchType.SC_PENDING_REVISION.defaultSeverity());
    }

    @Test
    void fingerprintIsDeterministicAnd64HexChars() {
        String fp1 = ReconciliationFingerprint.computeFingerprint(
                ReconciliationMismatchType.SC_QUANTITY_MISMATCH, "SC-1001", "item-1");
        String fp2 = ReconciliationFingerprint.computeFingerprint(
                ReconciliationMismatchType.SC_QUANTITY_MISMATCH, " SC-1001 ", " item-1 ");
        String fp3 = ReconciliationFingerprint.computeFingerprint(
                ReconciliationMismatchType.SC_QUANTITY_MISMATCH, "SC-1002", "item-1");

        assertEquals(64, fp1.length());
        assertEquals(fp1, fp2);
        assertNotEquals(fp1, fp3);
    }

    @Test
    void reopenRuleTriggersOnlyWhenValueHashChanges() {
        String h1 = ReconciliationFingerprint.computeValueHash("10", "12");
        String h1Same = ReconciliationFingerprint.computeValueHash(" 10 ", "12");
        String h2 = ReconciliationFingerprint.computeValueHash("10", "15");

        assertFalse(ReconciliationReopenRule.shouldReopen(h1, h1Same));
        assertTrue(ReconciliationReopenRule.shouldReopen(h1, h2));
        assertTrue(ReconciliationReopenRule.isNewHighItem(ReconciliationSeverity.HIGH, false));
        assertFalse(ReconciliationReopenRule.isNewHighItem(ReconciliationSeverity.HIGH, true));
        assertFalse(ReconciliationReopenRule.isNewHighItem(ReconciliationSeverity.MEDIUM, false));
    }

    @Test
    void permissionsAreRegisteredInCatalog() {
        assertTrue(PermissionCatalog.findPermission("RECONCILIATION_VIEW").isPresent());
        assertTrue(PermissionCatalog.findPermission("RECONCILIATION_MANAGE").isPresent());
    }
}
