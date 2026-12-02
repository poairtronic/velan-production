package com.velan.production.order.internal.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.velan.production.order.internal.application.SetProductSplitter.SplitProduct;
import com.velan.production.order.internal.domain.SetHalf;
import com.velan.production.order.internal.domain.SetProductOrigin;
import com.velan.production.shared.error.BusinessRuleException;
import java.util.List;
import org.junit.jupiter.api.Test;

class ConvertToSetValidatorTests {

    private final SetProductSplitter splitter = new SetProductSplitter();

    @Test
    void splitsEligibleRmNonSetLineIntoHmAndLm() {
        List<SplitProduct> split = ConvertToSetValidator.validateAndSplit(
                "SRG", 100, "rm-item-1", null, false, 15, splitter);

        assertEquals(2, split.size());
        assertEquals("SRG hm", split.get(0).productName());
        assertEquals(50, split.get(0).quantity());
        assertEquals(SetProductOrigin.SET_HM, split.get(0).origin());
        assertEquals("SRG lm", split.get(1).productName());
        assertEquals(50, split.get(1).quantity());
        assertEquals(SetProductOrigin.SET_LM, split.get(1).origin());
    }

    @Test
    void rejectsManualRowsAndAlreadySplitSetRows() {
        BusinessRuleException manualEx = assertThrows(BusinessRuleException.class,
                () -> ConvertToSetValidator.validateAndSplit(
                        "SRG", 10, null, null, false, 1, splitter));
        assertEquals(ConvertToSetValidator.MSG_RM_LINKED_NON_SET_ONLY, manualEx.getMessage());

        BusinessRuleException blankEx = assertThrows(BusinessRuleException.class,
                () -> ConvertToSetValidator.validateAndSplit(
                        "SRG", 10, "   ", null, false, 1, splitter));
        assertEquals(ConvertToSetValidator.MSG_RM_LINKED_NON_SET_ONLY, blankEx.getMessage());

        BusinessRuleException halfEx = assertThrows(BusinessRuleException.class,
                () -> ConvertToSetValidator.validateAndSplit(
                        "SRG hm", 10, "rm-item-1", SetHalf.HM, false, 2, splitter));
        assertEquals(ConvertToSetValidator.MSG_RM_LINKED_NON_SET_ONLY, halfEx.getMessage());
    }

    @Test
    void rejectsStartedOperationsSixteenProductCapInvalidQuantityAndSuffixedName() {
        assertThrows(BusinessRuleException.class, () -> ConvertToSetValidator.validateAndSplit(
                "SRG", 10, "rm-item-1", null, true, 1, splitter));

        assertThrows(BusinessRuleException.class, () -> ConvertToSetValidator.validateAndSplit(
                "SRG", 10, "rm-item-1", null, false, 16, splitter));

        assertThrows(BusinessRuleException.class, () -> ConvertToSetValidator.validateAndSplit(
                "SRG", 1, "rm-item-1", null, false, 1, splitter));

        assertThrows(BusinessRuleException.class, () -> ConvertToSetValidator.validateAndSplit(
                "SRG", 15, "rm-item-1", null, false, 1, splitter));

        assertThrows(BusinessRuleException.class, () -> ConvertToSetValidator.validateAndSplit(
                "SRG", 302, "rm-item-1", null, false, 1, splitter));

        assertThrows(BusinessRuleException.class, () -> ConvertToSetValidator.validateAndSplit(
                "SRG hm", 10, "rm-item-1", null, false, 1, splitter));
    }
}
