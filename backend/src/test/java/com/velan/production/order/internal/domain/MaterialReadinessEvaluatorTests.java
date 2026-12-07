package com.velan.production.order.internal.domain;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MaterialReadinessEvaluatorTests {

    @Test
    void evaluatesBoundariesExactEqualityAndDecimals() {
        var zeroIssued = MaterialReadinessEvaluator.evaluate(
                new BigDecimal("10.000"), BigDecimal.ZERO, null, null);
        assertEquals(MaterialStatus.NOT_ISSUED, zeroIssued.status());
        assertEquals(MaterialSource.RM, zeroIssued.source());
        assertFalse(zeroIssued.rmShowsLess());

        var tinyPartial = MaterialReadinessEvaluator.evaluate(
                new BigDecimal("10.000"), new BigDecimal("0.001"), null, null);
        assertEquals(MaterialStatus.PARTIALLY_ISSUED, tinyPartial.status());
        assertFalse(tinyPartial.rmShowsLess());

        var almostFull = MaterialReadinessEvaluator.evaluate(
                new BigDecimal("10.000"), new BigDecimal("9.999"), MaterialStatus.NOT_ISSUED, MaterialSource.RM);
        assertEquals(MaterialStatus.PARTIALLY_ISSUED, almostFull.status());

        var exact = MaterialReadinessEvaluator.evaluate(
                new BigDecimal("12.345"), new BigDecimal("12.345"), MaterialStatus.PARTIALLY_ISSUED, MaterialSource.RM);
        assertEquals(MaterialStatus.ISSUED, exact.status());
        assertEquals(MaterialSource.RM, exact.source());
        assertFalse(exact.rmShowsLess());

        var overIssued = MaterialReadinessEvaluator.evaluate(
                new BigDecimal("10.000"), new BigDecimal("11.500"), null, null);
        assertEquals(MaterialStatus.ISSUED, overIssued.status());
        assertFalse(overIssued.rmShowsLess());
    }

    @Test
    void setHalvesShareOneRmItemRequestedQtyAndUnblockTogether() {
        // RM item total NOS = 100 (50 hm + 50 lm); both halves evaluate against requestedQty = 100
        BigDecimal rmItemRequestedQty = new BigDecimal("100.000");
        var partial = MaterialReadinessEvaluator.evaluate(
                rmItemRequestedQty, new BigDecimal("50.000"), null, null);
        assertEquals(MaterialStatus.PARTIALLY_ISSUED, partial.status());

        var full = MaterialReadinessEvaluator.evaluate(
                rmItemRequestedQty, new BigDecimal("100.000"), MaterialStatus.PARTIALLY_ISSUED, MaterialSource.RM);
        assertEquals(MaterialStatus.ISSUED, full.status());
    }

    @Test
    void manualIssuedIsNeverDowngradedByRmPollShowingLessAndFlagsAlert() {
        var res = MaterialReadinessEvaluator.evaluate(
                new BigDecimal("100"), new BigDecimal("40"), MaterialStatus.ISSUED, MaterialSource.MANUAL);
        assertEquals(MaterialStatus.ISSUED, res.status());
        assertEquals(MaterialSource.MANUAL, res.source());
        assertTrue(res.rmShowsLess());

        var zeroRm = MaterialReadinessEvaluator.evaluate(
                new BigDecimal("100"), BigDecimal.ZERO, MaterialStatus.ISSUED, MaterialSource.MANUAL);
        assertEquals(MaterialStatus.ISSUED, zeroRm.status());
        assertEquals(MaterialSource.MANUAL, zeroRm.source());
        assertTrue(zeroRm.rmShowsLess());
    }

    @Test
    void rmIssuedReducedOnLaterPollFlagsRmShowsLess() {
        var reduced = MaterialReadinessEvaluator.evaluate(
                new BigDecimal("100"), new BigDecimal("80"), MaterialStatus.ISSUED, MaterialSource.RM);
        assertEquals(MaterialStatus.PARTIALLY_ISSUED, reduced.status());
        assertTrue(reduced.rmShowsLess());
    }

    @Test
    void rejectsNullNegativeAndZeroRequestedQuantities() {
        assertThrows(NullPointerException.class,
                () -> MaterialReadinessEvaluator.evaluate(null, BigDecimal.ONE, null, null));
        assertThrows(NullPointerException.class,
                () -> MaterialReadinessEvaluator.evaluate(BigDecimal.ONE, null, null, null));
        assertThrows(IllegalArgumentException.class,
                () -> MaterialReadinessEvaluator.evaluate(BigDecimal.ZERO, BigDecimal.ONE, null, null));
        assertThrows(IllegalArgumentException.class,
                () -> MaterialReadinessEvaluator.evaluate(new BigDecimal("-1"), BigDecimal.ONE, null, null));
        assertThrows(IllegalArgumentException.class,
                () -> MaterialReadinessEvaluator.evaluate(BigDecimal.TEN, new BigDecimal("-0.001"), null, null));
    }
}
