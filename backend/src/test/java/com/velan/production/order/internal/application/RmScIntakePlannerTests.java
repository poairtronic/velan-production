package com.velan.production.order.internal.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.velan.production.integration.api.RmMappingIssue;
import com.velan.production.integration.api.RmScInboxPort.RmScSyncCursorState;
import com.velan.production.integration.api.domain.RmMappingIssueCode;
import com.velan.production.integration.api.domain.RmScStatus;
import com.velan.production.order.internal.application.RmScIntakePlanner.CycleMode;
import com.velan.production.order.internal.application.RmScIntakePlanner.PostBaselineAction;
import com.velan.production.order.internal.domain.RmAttentionReasonCode;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RmScIntakePlannerTests {

    private static final Instant T1 = Instant.parse("2026-12-02T10:00:00Z");

    @Test
    void decideCycleModeHandlesMissingPartialFullAndCompletedBaseline() {
        assertEquals(CycleMode.AWAIT_FULL_POLL, RmScIntakePlanner.decideCycleMode(null));
        assertEquals(
                CycleMode.AWAIT_FULL_POLL,
                RmScIntakePlanner.decideCycleMode(new RmScSyncCursorState(T1, T1, null, false)));
        assertEquals(
                CycleMode.BASELINE,
                RmScIntakePlanner.decideCycleMode(new RmScSyncCursorState(T1, T1, null, true)));
        assertEquals(
                CycleMode.POST_BASELINE,
                RmScIntakePlanner.decideCycleMode(new RmScSyncCursorState(T1, T1, T1, false)));
        assertEquals(
                CycleMode.POST_BASELINE,
                RmScIntakePlanner.decideCycleMode(new RmScSyncCursorState(T1, T1, T1, true)));
    }

    @Test
    void baselineEligibilityExcludesDraftAndRejectedOnly() {
        assertFalse(RmScIntakePlanner.isBaselineEligible(RmScStatus.DRAFT));
        assertFalse(RmScIntakePlanner.isBaselineEligible(RmScStatus.REJECTED));

        for (RmScStatus status : RmScStatus.values()) {
            if (status != RmScStatus.DRAFT && status != RmScStatus.REJECTED) {
                assertTrue(RmScIntakePlanner.isBaselineEligible(status), "Expected baseline-eligible: " + status);
            }
        }
    }

    @Test
    void shouldStampBaselineCompletedOnlyWhenNoPendingRemains() {
        assertFalse(RmScIntakePlanner.shouldStampBaselineCompleted(true));
        assertTrue(RmScIntakePlanner.shouldStampBaselineCompleted(false));
    }

    @Test
    void decidePostBaselineActionRoutesByImportedBaselineAndStatus() {
        UUID existingScId = UUID.randomUUID();

        // Already imported: Q7 registry-only update regardless of status or baseline flag
        assertEquals(
                PostBaselineAction.ALREADY_IMPORTED_REGISTRY_ONLY,
                RmScIntakePlanner.decidePostBaselineAction(RmScStatus.SUBMITTED, false, existingScId));
        assertEquals(
                PostBaselineAction.ALREADY_IMPORTED_REGISTRY_ONLY,
                RmScIntakePlanner.decidePostBaselineAction(RmScStatus.REJECTED, true, existingScId));

        // Baseline-registered but not yet imported: Q8 never auto-create even if SUBMITTED/STORES_PENDING
        assertEquals(
                PostBaselineAction.BASELINE_REGISTRY_ONLY,
                RmScIntakePlanner.decidePostBaselineAction(RmScStatus.SUBMITTED, true, null));
        assertEquals(
                PostBaselineAction.BASELINE_REGISTRY_ONLY,
                RmScIntakePlanner.decidePostBaselineAction(RmScStatus.STORES_PENDING, true, null));

        // Post-baseline newly seen SUBMITTED / STORES_PENDING: auto-create
        assertEquals(
                PostBaselineAction.AUTO_CREATE,
                RmScIntakePlanner.decidePostBaselineAction(RmScStatus.SUBMITTED, false, null));
        assertEquals(
                PostBaselineAction.AUTO_CREATE,
                RmScIntakePlanner.decidePostBaselineAction(RmScStatus.STORES_PENDING, false, null));

        // Post-baseline PARTIALLY_ISSUED..CLOSED / ACTIVE: register as AVAILABLE_FOR_IMPORT
        for (RmScStatus status : new RmScStatus[] {
            RmScStatus.PARTIALLY_ISSUED,
            RmScStatus.ISSUED,
            RmScStatus.IN_PRODUCTION,
            RmScStatus.ADDITIONAL_REQUEST,
            RmScStatus.COMPLETED,
            RmScStatus.CLOSED,
            RmScStatus.ACTIVE
        }) {
            assertEquals(
                    PostBaselineAction.REGISTER_AVAILABLE_FOR_IMPORT,
                    RmScIntakePlanner.decidePostBaselineAction(status, false, null),
                    "Expected AVAILABLE_FOR_IMPORT for " + status);
        }

        // DRAFT / REJECTED: never auto-create, no attention card
        assertEquals(
                PostBaselineAction.REGISTER_IGNORED_STATUS,
                RmScIntakePlanner.decidePostBaselineAction(RmScStatus.DRAFT, false, null));
        assertEquals(
                PostBaselineAction.REGISTER_IGNORED_STATUS,
                RmScIntakePlanner.decidePostBaselineAction(RmScStatus.REJECTED, false, null));
    }

    @Test
    void mapsEveryMappingIssueCodeToAttentionReasonCode() {
        for (RmMappingIssueCode code : RmMappingIssueCode.values()) {
            RmAttentionReasonCode mapped = RmScIntakePlanner.mapIssueCode(
                    new RmMappingIssue(code, "rm-1", null, "SC-1", "PO-1", "detail", null));
            assertNotNull(mapped);
        }
        assertEquals(
                RmAttentionReasonCode.UNKNOWN_RM_STATUS,
                RmScIntakePlanner.mapIssueCode(RmMappingIssueCode.UNKNOWN_STATUS));
        assertEquals(
                RmAttentionReasonCode.DUPLICATE_PRODUCT_IN_SC,
                RmScIntakePlanner.mapIssueCode(RmMappingIssueCode.DUPLICATE_PART_NAME_IN_SC));
        assertEquals(
                RmAttentionReasonCode.INVALID_CONTRACT_PAYLOAD,
                RmScIntakePlanner.mapIssueCode(RmMappingIssueCode.INVALID_CONTRACT_PAYLOAD));
    }
}
