package com.velan.production.shared.tolerance;

import com.velan.production.shared.tolerance.domain.ToleranceFlag;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class D8ToleranceWarningTests {

    @Test
    void staticMismatchProducesStaticMismatchWarningFlag() {
        String result = ValueToleranceEvaluator.evaluateResult(
                "STATIC",
                "NUMERIC",
                new BigDecimal("10.00"),
                null,
                null,
                null,
                null,
                new BigDecimal("11.00"),
                null,
                null,
                null,
                null);
        assertEquals("FAIL", result);
        assertEquals(ToleranceFlag.STATIC_MISMATCH, ValueToleranceEvaluator.deriveToleranceFlag("STATIC", result));
    }

    @Test
    void dynamicOutOfRangeProducesOutOfToleranceFlag() {
        String result = ValueToleranceEvaluator.evaluateResult(
                "DYNAMIC",
                "NUMERIC",
                null,
                null,
                null,
                new BigDecimal("9.50"),
                new BigDecimal("10.50"),
                new BigDecimal("10.75"),
                null,
                null,
                null,
                null);
        assertEquals("FAIL", result);
        assertEquals(ToleranceFlag.OUT_OF_TOLERANCE, ValueToleranceEvaluator.deriveToleranceFlag("DYNAMIC", result));
    }

    @Test
    void dynamicWithinRangePassesWithNoWarningFlag() {
        String result = ValueToleranceEvaluator.evaluateResult(
                "DYNAMIC",
                "NUMERIC",
                null,
                null,
                null,
                new BigDecimal("9.50"),
                new BigDecimal("10.50"),
                new BigDecimal("10.00"),
                null,
                null,
                null,
                null);
        assertEquals("PASS", result);
        assertNull(ValueToleranceEvaluator.deriveToleranceFlag("DYNAMIC", result));
    }
}
