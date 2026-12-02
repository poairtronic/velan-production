package com.velan.production.order.internal.application;

import com.velan.production.integration.api.domain.RmScStatus;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ErrorCode;
import java.util.UUID;

/**
 * Pure Phase 18.6 policy governing {@code AVAILABLE_FOR_IMPORT} eligibility and
 * on-demand import guards per owner decision Q7.
 */
public final class RmAvailableIntakePolicy {

    private RmAvailableIntakePolicy() {
    }

    public static boolean isEligibleForOnDemandImport(String rawStatus, UUID importedScId) {
        if (importedScId != null) {
            return false;
        }
        RmScStatus parsed = RmScStatus.parseOrNull(rawStatus);
        return parsed != null && parsed != RmScStatus.DRAFT && parsed != RmScStatus.REJECTED;
    }

    public static void validateForOnDemandImport(String rmScId, String rawStatus, UUID importedScId) {
        if (importedScId != null) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Size Card has already been imported from RM: " + rmScId);
        }
        RmScStatus parsed = RmScStatus.parseOrNull(rawStatus);
        if (parsed == null || parsed == RmScStatus.DRAFT || parsed == RmScStatus.REJECTED) {
            throw new BusinessRuleException(
                    "RM Size Card in status '" + rawStatus
                            + "' cannot be imported on-demand; only active non-DRAFT/non-REJECTED SCs are eligible");
        }
    }
}
