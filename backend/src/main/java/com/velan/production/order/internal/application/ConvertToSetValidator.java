package com.velan.production.order.internal.application;

import com.velan.production.order.internal.application.SetProductSplitter.SplitProduct;
import com.velan.production.order.internal.domain.IntakeConstraints;
import com.velan.production.order.internal.domain.SetHalf;
import com.velan.production.shared.error.MasterDataErrors;
import java.util.List;

/**
 * Pure validation helper for pre-start RM product convert-to-set (Phase 18.4 Q6).
 */
public final class ConvertToSetValidator {

    public static final String MSG_RM_LINKED_NON_SET_ONLY =
            "Only RM-linked non-set product lines can be converted to a set";

    private ConvertToSetValidator() {
    }

    public static List<SplitProduct> validateAndSplit(
            String productName,
            int totalQuantity,
            String rmItemId,
            SetHalf setHalf,
            boolean hasStartedOperations,
            long currentScProductCount,
            SetProductSplitter splitter) {
        if (rmItemId == null || rmItemId.isBlank() || setHalf != null) {
            throw MasterDataErrors.businessRule(MSG_RM_LINKED_NON_SET_ONLY);
        }
        if (hasStartedOperations) {
            throw MasterDataErrors.businessRule(
                    "Cannot convert product to set after operations have started");
        }
        if (currentScProductCount + 1 > IntakeConstraints.MAX_PRODUCTS_PER_SIZE_CARD) {
            throw MasterDataErrors.businessRule(
                    "Size Card cannot exceed " + IntakeConstraints.MAX_PRODUCTS_PER_SIZE_CARD
                            + " products after set split");
        }
        return splitter.splitSingle(productName, totalQuantity, true);
    }
}
