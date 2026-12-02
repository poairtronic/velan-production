package com.velan.production.order.internal.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.velan.production.order.internal.domain.SetProductOrigin;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class SetProductSplitterTests {

    private final SetProductSplitter splitter = new SetProductSplitter();

    @Test
    void plainLinePassesThroughWithTrimmedName() {
        List<SetProductSplitter.SplitProduct> result = splitter.splitSingle("  APG Body  ", 50, false);
        assertEquals(1, result.size());
        assertEquals(new SetProductSplitter.SplitProduct("APG Body", 50, SetProductOrigin.PLAIN), result.getFirst());
    }

    @Test
    void setLineSplitsEvenlyIntoHmAndLm() {
        List<SetProductSplitter.SplitProduct> result = splitter.splitSingle("  SRG Ring  ", 100, true);
        assertEquals(2, result.size());
        assertEquals(new SetProductSplitter.SplitProduct("SRG Ring hm", 50, SetProductOrigin.SET_HM), result.get(0));
        assertEquals(new SetProductSplitter.SplitProduct("SRG Ring lm", 50, SetProductOrigin.SET_LM), result.get(1));
    }

    @Test
    void setAllowsUpTo300TotalNosWhenEachHalfIs150() {
        List<SetProductSplitter.SplitProduct> result = splitter.splitSingle("SRG", 300, true);
        assertEquals(150, result.get(0).quantity());
        assertEquals(150, result.get(1).quantity());
    }

    @Test
    void oddSetTotalRejected422() {
        assertThrows(BusinessRuleException.class, () -> splitter.splitSingle("SRG", 101, true));
    }

    @Test
    void setTotalBelow2Rejected422() {
        assertThrows(BusinessRuleException.class, () -> splitter.splitSingle("SRG", 1, true));
        assertThrows(BusinessRuleException.class, () -> splitter.splitSingle("SRG", 0, true));
    }

    @Test
    void setHalfQuantityOver150Rejected422() {
        assertThrows(BusinessRuleException.class, () -> splitter.splitSingle("SRG", 302, true));
    }

    @Test
    void plainQuantityOutOfRangeRejected422() {
        assertThrows(BusinessRuleException.class, () -> splitter.splitSingle("APG", 0, false));
        assertThrows(BusinessRuleException.class, () -> splitter.splitSingle("APG", 151, false));
    }

    @Test
    void setWithNameAlreadyEndingInHmOrLmRejected422() {
        assertThrows(BusinessRuleException.class, () -> splitter.splitSingle("SRG hm", 10, true));
        assertThrows(BusinessRuleException.class, () -> splitter.splitSingle("SRGhm", 10, true));
        assertThrows(BusinessRuleException.class, () -> splitter.splitSingle("SRG LM", 10, true));
        assertThrows(BusinessRuleException.class, () -> splitter.splitSingle("SRGlm", 10, true));
    }

    @Test
    void plainWithHmOrLmNameAllowed() {
        List<SetProductSplitter.SplitProduct> result = splitter.splitSingle("SRG hm", 25, false);
        assertEquals("SRG hm", result.getFirst().productName());
        assertEquals(SetProductOrigin.PLAIN, result.getFirst().origin());
    }

    @Test
    void blankNameRejected422() {
        assertThrows(BusinessRuleException.class, () -> splitter.splitSingle("   ", 10, false));
        assertThrows(BusinessRuleException.class, () -> splitter.splitSingle(null, 10, true));
    }

    @Test
    void collidingDerivedNamesInSameSizeCardRejected409() {
        assertThrows(ConflictException.class, () -> splitter.split(List.of(
                new SetProductSplitter.LineInput("SRG", 10, true),
                new SetProductSplitter.LineInput("srg  hm", 5, false))));
        assertThrows(ConflictException.class, () -> splitter.split(List.of(
                new SetProductSplitter.LineInput("SRG", 10, true),
                new SetProductSplitter.LineInput("SRG ", 20, true))));
    }

    @Test
    void moreThan16ResultingProductsRejected422() {
        List<SetProductSplitter.LineInput> eightSets = new ArrayList<>();
        for (int i = 1; i <= 8; i++) {
            eightSets.add(new SetProductSplitter.LineInput("Set-" + i, 10, true));
        }
        assertEquals(16, splitter.split(eightSets).size());

        List<SetProductSplitter.LineInput> seventeen = new ArrayList<>(eightSets);
        seventeen.add(new SetProductSplitter.LineInput("Extra", 5, false));
        assertThrows(BusinessRuleException.class, () -> splitter.split(seventeen));
    }
}
