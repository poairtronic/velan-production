package com.velan.production.order.internal.domain;

import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ErrorCode;
import com.velan.production.shared.error.ValidationException;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Pure reason-code group and state-transition policy for RM intake attention items (Phase 18.4 Q2/Q3/Q5).
 */
public final class RmAttentionPolicy {

    public static final int MIN_NOTE_LENGTH = 10;
    public static final String MSG_RM_ONLY_FIX_IN_RM =
            "Fix the data in RM first; the Size Card is re-evaluated automatically when RM sends corrected data";
    public static final String MSG_HANDLED_BY_REVISION_REVIEW = "handled by revision review";
    public static final String MSG_IDENTITY_CHANGE_NO_REEVALUATE =
            "SC/PO identity changes cannot be re-evaluated automatically; fix in RM or dismiss/resolve";
    public static final String MSG_DC_DISMISS_ONLY =
            "Cancelled Size Card DC alerts can only be dismissed";
    public static final String MSG_DC_NO_REEVALUATE =
            "This vendor DC attention item requires PM resolution or dismissal, not re-evaluation";

    public enum ReasonGroup {
        RM_ONLY,
        PRODUCTION_FIXABLE,
        REVISION_18_5,
        VENDOR_DC
    }

    public record AllowedActions(boolean canDismiss, boolean canResolve, boolean canReEvaluate) {
    }

    private static final Map<RmAttentionReasonCode, ReasonGroup> GROUPS = buildGroups();

    private RmAttentionPolicy() {
    }

    private static Map<RmAttentionReasonCode, ReasonGroup> buildGroups() {
        EnumMap<RmAttentionReasonCode, ReasonGroup> map = new EnumMap<>(RmAttentionReasonCode.class);
        // RM-only causes (19)
        map.put(RmAttentionReasonCode.MISSING_RM_SC_ID, ReasonGroup.RM_ONLY);
        map.put(RmAttentionReasonCode.BLANK_SC_NUMBER, ReasonGroup.RM_ONLY);
        map.put(RmAttentionReasonCode.BLANK_PO_NUMBER, ReasonGroup.RM_ONLY);
        map.put(RmAttentionReasonCode.MISSING_RM_ITEM_ID, ReasonGroup.RM_ONLY);
        map.put(RmAttentionReasonCode.BLANK_PART_NAME, ReasonGroup.RM_ONLY);
        map.put(RmAttentionReasonCode.FRACTIONAL_QUANTITY, ReasonGroup.RM_ONLY);
        map.put(RmAttentionReasonCode.NON_POSITIVE_QUANTITY, ReasonGroup.RM_ONLY);
        map.put(RmAttentionReasonCode.INVALID_QUANTITY_FORMAT, ReasonGroup.RM_ONLY);
        map.put(RmAttentionReasonCode.QUANTITY_EXCEEDS_MAX, ReasonGroup.RM_ONLY);
        map.put(RmAttentionReasonCode.SET_QUANTITY_INVALID, ReasonGroup.RM_ONLY);
        map.put(RmAttentionReasonCode.SET_NAME_ALREADY_SUFFIXED, ReasonGroup.RM_ONLY);
        map.put(RmAttentionReasonCode.PRODUCT_NAME_TOO_LONG, ReasonGroup.RM_ONLY);
        map.put(RmAttentionReasonCode.DUPLICATE_PRODUCT_IN_SC, ReasonGroup.RM_ONLY);
        map.put(RmAttentionReasonCode.PRODUCT_CAP_EXCEEDED, ReasonGroup.RM_ONLY);
        map.put(RmAttentionReasonCode.PO_NUMBER_TOO_LONG, ReasonGroup.RM_ONLY);
        map.put(RmAttentionReasonCode.SC_NUMBER_TOO_LONG, ReasonGroup.RM_ONLY);
        map.put(RmAttentionReasonCode.EMPTY_ITEMS, ReasonGroup.RM_ONLY);
        map.put(RmAttentionReasonCode.UNKNOWN_RM_STATUS, ReasonGroup.RM_ONLY);
        map.put(RmAttentionReasonCode.INVALID_CONTRACT_PAYLOAD, ReasonGroup.RM_ONLY);
        map.put(RmAttentionReasonCode.MATERIAL_READY, ReasonGroup.RM_ONLY);

        // Production-fixable causes (11, including RM_SC_IDENTITY_CHANGED, MATERIAL_REDUCED, and QC_FAILED_PENDING_DISPOSITION which allow dismiss/resolve only)
        map.put(RmAttentionReasonCode.SC_NUMBER_CLASH, ReasonGroup.PRODUCTION_FIXABLE);
        map.put(RmAttentionReasonCode.INACTIVE_PRODUCT_MATCH, ReasonGroup.PRODUCTION_FIXABLE);
        map.put(RmAttentionReasonCode.EXTENSION_MISMATCH, ReasonGroup.PRODUCTION_FIXABLE);
        map.put(RmAttentionReasonCode.EXTENSION_CONFLICT_WITH_DYNAMIC_VALUES, ReasonGroup.PRODUCTION_FIXABLE);
        map.put(RmAttentionReasonCode.PO_CANCELLED, ReasonGroup.PRODUCTION_FIXABLE);
        map.put(RmAttentionReasonCode.PO_SC_CAP_EXCEEDED, ReasonGroup.PRODUCTION_FIXABLE);
        map.put(RmAttentionReasonCode.PO_RM_REF_MISMATCH, ReasonGroup.PRODUCTION_FIXABLE);
        map.put(RmAttentionReasonCode.INTAKE_FAILED, ReasonGroup.PRODUCTION_FIXABLE);
        map.put(RmAttentionReasonCode.RM_SC_IDENTITY_CHANGED, ReasonGroup.PRODUCTION_FIXABLE);
        map.put(RmAttentionReasonCode.MATERIAL_REDUCED, ReasonGroup.PRODUCTION_FIXABLE);
        map.put(RmAttentionReasonCode.QC_FAILED_PENDING_DISPOSITION, ReasonGroup.PRODUCTION_FIXABLE);

        // Phase 18.5 revision/tombstone causes (6)
        map.put(RmAttentionReasonCode.TEMPLATE_OR_DYNAMIC_VALUES_WIPE_REQUIRED, ReasonGroup.REVISION_18_5);
        map.put(RmAttentionReasonCode.PRODUCT_SWAP_REQUIRES_CONFIRMATION, ReasonGroup.REVISION_18_5);
        map.put(RmAttentionReasonCode.POST_START_REVISION_PROPOSAL, ReasonGroup.REVISION_18_5);
        map.put(RmAttentionReasonCode.RM_SC_REJECTED, ReasonGroup.REVISION_18_5);
        map.put(RmAttentionReasonCode.RM_SC_DELETED, ReasonGroup.REVISION_18_5);
        map.put(RmAttentionReasonCode.RM_ITEM_DELETED, ReasonGroup.REVISION_18_5);

        // Phase 35 VENDOR_DC consumer causes (12)
        map.put(RmAttentionReasonCode.RM_DC_SC_UNKNOWN, ReasonGroup.VENDOR_DC);
        map.put(RmAttentionReasonCode.RM_DC_SC_MATCH_NON_RM, ReasonGroup.VENDOR_DC);
        map.put(RmAttentionReasonCode.RM_DC_SC_CANCELLED, ReasonGroup.VENDOR_DC);
        map.put(RmAttentionReasonCode.RM_DC_PRODUCT_UNMATCHED, ReasonGroup.VENDOR_DC);
        map.put(RmAttentionReasonCode.RM_DC_SET_SPLIT_REQUIRED, ReasonGroup.VENDOR_DC);
        map.put(RmAttentionReasonCode.RM_DC_STEP_AMBIGUOUS, ReasonGroup.VENDOR_DC);
        map.put(RmAttentionReasonCode.RM_DC_DUPLICATES_MANUAL, ReasonGroup.VENDOR_DC);
        map.put(RmAttentionReasonCode.RM_DC_QTY_BELOW_TAGGED, ReasonGroup.VENDOR_DC);
        map.put(RmAttentionReasonCode.RM_DC_RECEIVED_EXCEEDS_SENT, ReasonGroup.VENDOR_DC);
        map.put(RmAttentionReasonCode.RM_DC_STATUS_REGRESSED, ReasonGroup.VENDOR_DC);
        map.put(RmAttentionReasonCode.RM_DC_PRE_CUTOVER, ReasonGroup.VENDOR_DC);
        map.put(RmAttentionReasonCode.RM_DC_DELETED, ReasonGroup.VENDOR_DC);

        return Map.copyOf(map);
    }

    public static ReasonGroup groupOf(RmAttentionReasonCode reasonCode) {
        Objects.requireNonNull(reasonCode, "reasonCode must not be null");
        ReasonGroup group = GROUPS.get(reasonCode);
        if (group == null) {
            throw new IllegalStateException("No RmAttentionPolicy group defined for " + reasonCode);
        }
        return group;
    }

    public static AllowedActions allowedActions(
            RmAttentionReasonCode reasonCode,
            RmAttentionStatus status,
            String rmScId,
            UUID importedScId) {
        if (status != RmAttentionStatus.OPEN) {
            return new AllowedActions(false, false, false);
        }
        if (reasonCode == RmAttentionReasonCode.RM_SC_IDENTITY_CHANGED
                || reasonCode == RmAttentionReasonCode.MATERIAL_REDUCED
                || reasonCode == RmAttentionReasonCode.QC_FAILED_PENDING_DISPOSITION) {
            return new AllowedActions(true, true, false);
        }
        return switch (groupOf(reasonCode)) {
            case RM_ONLY -> new AllowedActions(true, false, false);
            case PRODUCTION_FIXABLE -> new AllowedActions(
                    true,
                    true,
                    rmScId != null && !rmScId.isBlank() && importedScId == null);
            case REVISION_18_5 -> new AllowedActions(true, true, false);
            case VENDOR_DC -> vendorDcAllowedActions(reasonCode);
        };
    }

    private static AllowedActions vendorDcAllowedActions(RmAttentionReasonCode reasonCode) {
        return switch (reasonCode) {
            case RM_DC_SC_CANCELLED -> new AllowedActions(true, false, false);
            case RM_DC_SC_UNKNOWN,
                 RM_DC_SC_MATCH_NON_RM,
                 RM_DC_PRODUCT_UNMATCHED,
                 RM_DC_STEP_AMBIGUOUS -> new AllowedActions(true, true, true);
            case RM_DC_SET_SPLIT_REQUIRED,
                 RM_DC_DUPLICATES_MANUAL,
                 RM_DC_QTY_BELOW_TAGGED,
                 RM_DC_RECEIVED_EXCEEDS_SENT,
                 RM_DC_STATUS_REGRESSED,
                 RM_DC_PRE_CUTOVER,
                 RM_DC_DELETED -> new AllowedActions(true, true, false);
            default -> throw new IllegalStateException("Unexpected VENDOR_DC reason code: " + reasonCode);
        };
    }

    public static String validateDismiss(
            RmAttentionReasonCode reasonCode,
            RmAttentionStatus currentStatus,
            String rawNote) {
        groupOf(reasonCode);
        requireOpenStatus(currentStatus);
        return requireMinNote(rawNote);
    }

    public static String validateResolve(
            RmAttentionReasonCode reasonCode,
            RmAttentionStatus currentStatus,
            String rawNote) {
        ReasonGroup group = groupOf(reasonCode);
        if (group == ReasonGroup.RM_ONLY) {
            throw new BusinessRuleException(MSG_RM_ONLY_FIX_IN_RM);
        }
        if (reasonCode == RmAttentionReasonCode.RM_DC_SC_CANCELLED) {
            throw new BusinessRuleException(MSG_DC_DISMISS_ONLY);
        }
        requireOpenStatus(currentStatus);
        return requireMinNote(rawNote);
    }

    public static void validateReEvaluate(
            RmAttentionReasonCode reasonCode,
            RmAttentionStatus currentStatus,
            String rmScId,
            UUID importedScId) {
        ReasonGroup group = groupOf(reasonCode);
        if (group == ReasonGroup.RM_ONLY) {
            throw new BusinessRuleException(MSG_RM_ONLY_FIX_IN_RM);
        }
        if (group == ReasonGroup.REVISION_18_5) {
            throw new BusinessRuleException(MSG_HANDLED_BY_REVISION_REVIEW);
        }
        if (group == ReasonGroup.VENDOR_DC) {
            requireOpenStatus(currentStatus);
            if (!vendorDcAllowedActions(reasonCode).canReEvaluate()) {
                throw new BusinessRuleException(MSG_DC_NO_REEVALUATE);
            }
            return;
        }
        if (reasonCode == RmAttentionReasonCode.RM_SC_IDENTITY_CHANGED
                || reasonCode == RmAttentionReasonCode.MATERIAL_REDUCED
                || reasonCode == RmAttentionReasonCode.QC_FAILED_PENDING_DISPOSITION) {
            throw new BusinessRuleException(MSG_IDENTITY_CHANGE_NO_REEVALUATE);
        }
        requireOpenStatus(currentStatus);
        if (rmScId == null || rmScId.isBlank()) {
            throw new BusinessRuleException("Attention item has no rmScId to re-evaluate");
        }
        if (importedScId != null) {
            throw new ConflictException(ErrorCode.ERR_CONFLICT, "Size Card is already imported");
        }
    }

    private static void requireOpenStatus(RmAttentionStatus status) {
        if (status != RmAttentionStatus.OPEN) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Attention item is already " + status + " and cannot be transitioned");
        }
    }

    private static String requireMinNote(String rawNote) {
        String trimmed = rawNote == null ? "" : rawNote.trim();
        if (trimmed.length() < MIN_NOTE_LENGTH) {
            throw new ValidationException("Note must be at least " + MIN_NOTE_LENGTH + " characters");
        }
        return trimmed;
    }
}
