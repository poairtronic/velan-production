package com.velan.production.order.internal.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.velan.production.order.internal.domain.RmAttentionPolicy.AllowedActions;
import com.velan.production.order.internal.domain.RmAttentionPolicy.ReasonGroup;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ValidationException;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RmAttentionPolicyTests {

    @Test
    void everyAttentionReasonCodeHasExplicitGroupAndExpectedCount() {
        assertEquals(49, RmAttentionReasonCode.values().length,
                "Update RmAttentionPolicyTests when adding new RmAttentionReasonCode values");

        int rmOnly = 0;
        int prodFixable = 0;
        int revision185 = 0;
        int vendorDc = 0;
        for (RmAttentionReasonCode code : RmAttentionReasonCode.values()) {
            ReasonGroup group = RmAttentionPolicy.groupOf(code);
            assertNotNull(group, "Missing policy entry for " + code);
            switch (group) {
                case RM_ONLY -> rmOnly++;
                case PRODUCTION_FIXABLE -> prodFixable++;
                case REVISION_18_5 -> revision185++;
                case VENDOR_DC -> vendorDc++;
            }
        }
        assertEquals(20, rmOnly);
        assertEquals(11, prodFixable);
        assertEquals(6, revision185);
        assertEquals(12, vendorDc);
    }

    @Test
    void rmOnlyCodesAllowDismissOnlyAndRejectResolveAndReEvaluateWith422() {
        for (RmAttentionReasonCode code : RmAttentionReasonCode.values()) {
            if (RmAttentionPolicy.groupOf(code) != ReasonGroup.RM_ONLY) {
                continue;
            }
            AllowedActions openActions = RmAttentionPolicy.allowedActions(code, RmAttentionStatus.OPEN, "rm-1", null);
            assertTrue(openActions.canDismiss(), code + " must allow dismiss");
            assertFalse(openActions.canResolve(), code + " must not allow resolve");
            assertFalse(openActions.canReEvaluate(), code + " must not allow re-evaluate");

            assertEquals("Valid dismiss note >= 10 chars",
                    RmAttentionPolicy.validateDismiss(code, RmAttentionStatus.OPEN, "  Valid dismiss note >= 10 chars  "));

            BusinessRuleException resolveEx = assertThrows(BusinessRuleException.class,
                    () -> RmAttentionPolicy.validateResolve(code, RmAttentionStatus.OPEN, "Valid resolve note >= 10"));
            assertEquals(RmAttentionPolicy.MSG_RM_ONLY_FIX_IN_RM, resolveEx.getMessage());

            BusinessRuleException reEvalEx = assertThrows(BusinessRuleException.class,
                    () -> RmAttentionPolicy.validateReEvaluate(code, RmAttentionStatus.OPEN, "rm-1", null));
            assertEquals(RmAttentionPolicy.MSG_RM_ONLY_FIX_IN_RM, reEvalEx.getMessage());
        }
    }

    @Test
    void productionFixableCodesAllowDismissResolveAndConditionalReEvaluate() {
        for (RmAttentionReasonCode code : RmAttentionReasonCode.values()) {
            if (RmAttentionPolicy.groupOf(code) != ReasonGroup.PRODUCTION_FIXABLE) {
                continue;
            }
            AllowedActions openActions = RmAttentionPolicy.allowedActions(code, RmAttentionStatus.OPEN, "rm-1", null);
            assertTrue(openActions.canDismiss());
            assertTrue(openActions.canResolve());
            assertEquals("Resolved in Production",
                    RmAttentionPolicy.validateResolve(code, RmAttentionStatus.OPEN, "Resolved in Production"));

            if (code == RmAttentionReasonCode.RM_SC_IDENTITY_CHANGED) {
                assertFalse(openActions.canReEvaluate());
                assertEquals(RmAttentionPolicy.MSG_IDENTITY_CHANGE_NO_REEVALUATE,
                        assertThrows(BusinessRuleException.class,
                                () -> RmAttentionPolicy.validateReEvaluate(code, RmAttentionStatus.OPEN, "rm-1", null))
                                .getMessage());
            } else if (code == RmAttentionReasonCode.MATERIAL_REDUCED
                    || code == RmAttentionReasonCode.QC_FAILED_PENDING_DISPOSITION) {
                assertFalse(openActions.canReEvaluate());
            } else {
                assertTrue(openActions.canReEvaluate());
                RmAttentionPolicy.validateReEvaluate(code, RmAttentionStatus.OPEN, "rm-1", null);
            }
        }
    }

    @Test
    void phase185CodesAllowDismissAndResolveButRejectReEvaluateWith422() {
        for (RmAttentionReasonCode code : RmAttentionReasonCode.values()) {
            if (RmAttentionPolicy.groupOf(code) != ReasonGroup.REVISION_18_5) {
                continue;
            }
            AllowedActions openActions = RmAttentionPolicy.allowedActions(code, RmAttentionStatus.OPEN, "rm-1", null);
            assertTrue(openActions.canDismiss(), code + " must allow dismiss per Q9");
            assertTrue(openActions.canResolve(), code + " must allow resolve per Q9");
            assertFalse(openActions.canReEvaluate(), code + " must not allow re-evaluate");

            assertEquals("Dismissed note >= 10",
                    RmAttentionPolicy.validateDismiss(code, RmAttentionStatus.OPEN, "  Dismissed note >= 10  "));
            assertEquals("Resolved note >= 10",
                    RmAttentionPolicy.validateResolve(code, RmAttentionStatus.OPEN, "  Resolved note >= 10  "));
            assertEquals(RmAttentionPolicy.MSG_HANDLED_BY_REVISION_REVIEW,
                    assertThrows(BusinessRuleException.class,
                            () -> RmAttentionPolicy.validateReEvaluate(code, RmAttentionStatus.OPEN, "rm-1", null))
                            .getMessage());
        }
    }

    @Test
    void vendorDcCodesEnforceDismissResolveAndReEvaluateRules() {
        for (RmAttentionReasonCode code : RmAttentionReasonCode.values()) {
            if (RmAttentionPolicy.groupOf(code) != ReasonGroup.VENDOR_DC) {
                continue;
            }
            AllowedActions actions = RmAttentionPolicy.allowedActions(code, RmAttentionStatus.OPEN, null, UUID.randomUUID());
            assertTrue(actions.canDismiss(), code + " must allow dismiss");
            assertEquals("Dismiss note >= 10",
                    RmAttentionPolicy.validateDismiss(code, RmAttentionStatus.OPEN, "Dismiss note >= 10"));

            if (code == RmAttentionReasonCode.RM_DC_SC_CANCELLED) {
                assertFalse(actions.canResolve());
                assertFalse(actions.canReEvaluate());
                assertEquals(RmAttentionPolicy.MSG_DC_DISMISS_ONLY,
                        assertThrows(BusinessRuleException.class,
                                () -> RmAttentionPolicy.validateResolve(code, RmAttentionStatus.OPEN, "Resolve note >= 10"))
                                .getMessage());
            } else {
                assertTrue(actions.canResolve(), code + " must allow resolve");
                assertEquals("Resolve note >= 10",
                        RmAttentionPolicy.validateResolve(code, RmAttentionStatus.OPEN, "Resolve note >= 10"));
            }

            if (actions.canReEvaluate()) {
                RmAttentionPolicy.validateReEvaluate(code, RmAttentionStatus.OPEN, null, UUID.randomUUID());
            } else {
                assertEquals(RmAttentionPolicy.MSG_DC_NO_REEVALUATE,
                        assertThrows(BusinessRuleException.class,
                                () -> RmAttentionPolicy.validateReEvaluate(code, RmAttentionStatus.OPEN, null, UUID.randomUUID()))
                                .getMessage());
            }
        }
    }

    @Test
    void enforcesStateTransitionsMinimumNoteAndAlreadyImportedConflict() {
        // Short / blank note -> 400 ValidationException
        assertThrows(ValidationException.class, () -> RmAttentionPolicy.validateDismiss(
                RmAttentionReasonCode.BLANK_PART_NAME, RmAttentionStatus.OPEN, "   too short "));
        assertThrows(ValidationException.class, () -> RmAttentionPolicy.validateResolve(
                RmAttentionReasonCode.SC_NUMBER_CLASH, RmAttentionStatus.OPEN, "123456789"));

        // Already DISMISSED / RESOLVED -> 409 ConflictException
        assertThrows(ConflictException.class, () -> RmAttentionPolicy.validateDismiss(
                RmAttentionReasonCode.BLANK_PART_NAME, RmAttentionStatus.DISMISSED, "Valid 10+ char note"));
        assertThrows(ConflictException.class, () -> RmAttentionPolicy.validateResolve(
                RmAttentionReasonCode.SC_NUMBER_CLASH, RmAttentionStatus.RESOLVED, "Valid 10+ char note"));
        assertThrows(ConflictException.class, () -> RmAttentionPolicy.validateReEvaluate(
                RmAttentionReasonCode.SC_NUMBER_CLASH, RmAttentionStatus.DISMISSED, "rm-1", null));

        // Re-evaluate when importedScId != null -> 409 ConflictException; missing rmScId -> 422
        assertThrows(ConflictException.class, () -> RmAttentionPolicy.validateReEvaluate(
                RmAttentionReasonCode.SC_NUMBER_CLASH, RmAttentionStatus.OPEN, "rm-1", UUID.randomUUID()));
        assertThrows(BusinessRuleException.class, () -> RmAttentionPolicy.validateReEvaluate(
                RmAttentionReasonCode.SC_NUMBER_CLASH, RmAttentionStatus.OPEN, null, null));

        // Non-OPEN items advertise no allowed actions
        AllowedActions closed = RmAttentionPolicy.allowedActions(
                RmAttentionReasonCode.SC_NUMBER_CLASH, RmAttentionStatus.DISMISSED, "rm-1", null);
        assertFalse(closed.canDismiss());
        assertFalse(closed.canResolve());
        assertFalse(closed.canReEvaluate());
    }
}
