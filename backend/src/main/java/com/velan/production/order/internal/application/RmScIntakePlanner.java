package com.velan.production.order.internal.application;

import com.velan.production.integration.api.RmMappingIssue;
import com.velan.production.integration.api.RmScInboxPort.RmScSyncCursorState;
import com.velan.production.integration.api.domain.RmMappingIssueCode;
import com.velan.production.integration.api.domain.RmScStatus;
import com.velan.production.order.internal.domain.RmAttentionReasonCode;
import java.util.Objects;
import java.util.UUID;

/**
 * Pure, stateless intake planning/decision rules for Phase 18.3 (zero DB access).
 */
public final class RmScIntakePlanner {

    public enum CycleMode {
        BASELINE,
        AWAIT_FULL_POLL,
        POST_BASELINE
    }

    public enum PostBaselineAction {
        /** Already imported in Production (registry.importedScId != null or sc_headers.rm_sc_ref present): Q7 registry-only update in 18.3. */
        ALREADY_IMPORTED_REGISTRY_ONLY,
        /** Registered during baseline (is_baseline = true) and not yet imported: never auto-created (Q8). */
        BASELINE_REGISTRY_ONLY,
        /** First seen post-baseline as SUBMITTED or STORES_PENDING: validate and auto-create PO + SC + products. */
        AUTO_CREATE,
        /** First seen post-baseline as PARTIALLY_ISSUED..CLOSED/ACTIVE: register as AVAILABLE_FOR_IMPORT with no attention card. */
        REGISTER_AVAILABLE_FOR_IMPORT,
        /** DRAFT or REJECTED when not imported: never auto-create, no attention card. */
        REGISTER_IGNORED_STATUS
    }

    private RmScIntakePlanner() {
    }

    public static CycleMode decideCycleMode(RmScSyncCursorState cursorState) {
        if (cursorState == null) {
            return CycleMode.AWAIT_FULL_POLL;
        }
        if (cursorState.baselineCompletedAt() != null) {
            return CycleMode.POST_BASELINE;
        }
        return cursorState.lastPollFullSnapshot()
                ? CycleMode.BASELINE
                : CycleMode.AWAIT_FULL_POLL;
    }

    public static boolean isBaselineEligible(RmScStatus status) {
        Objects.requireNonNull(status, "status must not be null");
        return status != RmScStatus.DRAFT && status != RmScStatus.REJECTED;
    }

    public static boolean shouldStampBaselineCompleted(boolean hasMorePendingEvents) {
        return !hasMorePendingEvents;
    }

    public static PostBaselineAction decidePostBaselineAction(
            RmScStatus status,
            boolean isBaselineRegistryEntry,
            UUID importedScId) {
        Objects.requireNonNull(status, "status must not be null");
        if (importedScId != null) {
            return PostBaselineAction.ALREADY_IMPORTED_REGISTRY_ONLY;
        }
        if (isBaselineRegistryEntry) {
            return PostBaselineAction.BASELINE_REGISTRY_ONLY;
        }
        return switch (status) {
            case SUBMITTED, STORES_PENDING -> PostBaselineAction.AUTO_CREATE;
            case PARTIALLY_ISSUED, ISSUED, IN_PRODUCTION, ADDITIONAL_REQUEST, COMPLETED, CLOSED, ACTIVE ->
                    PostBaselineAction.REGISTER_AVAILABLE_FOR_IMPORT;
            case DRAFT, REJECTED -> PostBaselineAction.REGISTER_IGNORED_STATUS;
        };
    }

    public static RmAttentionReasonCode mapIssueCode(RmMappingIssue issue) {
        Objects.requireNonNull(issue, "issue must not be null");
        return mapIssueCode(issue.reasonCode());
    }

    public static RmAttentionReasonCode mapIssueCode(RmMappingIssueCode code) {
        Objects.requireNonNull(code, "code must not be null");
        return switch (code) {
            case MISSING_RM_SC_ID -> RmAttentionReasonCode.MISSING_RM_SC_ID;
            case BLANK_SC_NUMBER -> RmAttentionReasonCode.BLANK_SC_NUMBER;
            case BLANK_PO_NUMBER -> RmAttentionReasonCode.BLANK_PO_NUMBER;
            case UNKNOWN_STATUS -> RmAttentionReasonCode.UNKNOWN_RM_STATUS;
            case EMPTY_ITEMS -> RmAttentionReasonCode.EMPTY_ITEMS;
            case MISSING_RM_ITEM_ID -> RmAttentionReasonCode.MISSING_RM_ITEM_ID;
            case BLANK_PART_NAME -> RmAttentionReasonCode.BLANK_PART_NAME;
            case INVALID_QUANTITY_FORMAT -> RmAttentionReasonCode.INVALID_QUANTITY_FORMAT;
            case FRACTIONAL_QUANTITY -> RmAttentionReasonCode.FRACTIONAL_QUANTITY;
            case NON_POSITIVE_QUANTITY -> RmAttentionReasonCode.NON_POSITIVE_QUANTITY;
            case DUPLICATE_PART_NAME_IN_SC -> RmAttentionReasonCode.DUPLICATE_PRODUCT_IN_SC;
            case INVALID_CONTRACT_PAYLOAD, INVALID_TOMBSTONE -> RmAttentionReasonCode.INVALID_CONTRACT_PAYLOAD;
        };
    }
}
