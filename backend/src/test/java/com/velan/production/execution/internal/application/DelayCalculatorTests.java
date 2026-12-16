package com.velan.production.execution.internal.application;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DelayCalculatorTests {

    @Test
    void emptyTargetDaysOrWaitingRoomReturnsNotApplicable() {
        Instant now = Instant.parse("2026-12-16T10:00:00Z");
        assertEquals(DelayCalculator.DelayState.NOT_APPLICABLE,
                DelayCalculator.calculate(now, null, null, now).state());
        assertEquals(DelayCalculator.DelayState.NOT_APPLICABLE,
                DelayCalculator.calculate(null, null, 3, now).state());
    }

    @Test
    void withinTargetAndExactlyOnTargetDayAreNotDelayed() {
        Instant entered = Instant.parse("2026-12-14T04:00:00Z"); // 2026-12-14 IST
        Instant onTarget = Instant.parse("2026-12-16T10:00:00Z"); // 2026-12-16 IST (elapsed = 2, target = 2)
        DelayCalculator.DelayResult res = DelayCalculator.calculate(entered, null, 2, onTarget);
        assertEquals(DelayCalculator.DelayState.WITHIN_TARGET, res.state());
        assertEquals(0, res.daysOver());
    }

    @Test
    void delayedByOneAndThreeDays() {
        Instant entered = Instant.parse("2026-12-10T04:00:00Z"); // 2026-12-10 IST
        Instant oneOver = Instant.parse("2026-12-13T10:00:00Z"); // elapsed = 3, target = 2 -> 1 over
        Instant threeOver = Instant.parse("2026-12-15T10:00:00Z"); // elapsed = 5, target = 2 -> 3 over

        DelayCalculator.DelayResult r1 = DelayCalculator.calculate(entered, null, 2, oneOver);
        assertEquals(DelayCalculator.DelayState.DELAYED_OPEN, r1.state());
        assertEquals(1, r1.daysOver());

        DelayCalculator.DelayResult r3 = DelayCalculator.calculate(entered, null, 2, threeOver);
        assertEquals(DelayCalculator.DelayState.DELAYED_OPEN, r3.state());
        assertEquals(3, r3.daysOver());
    }

    @Test
    void completedOnTimeAndCompletedLate() {
        Instant entered = Instant.parse("2026-12-10T04:00:00Z"); // 2026-12-10 IST
        Instant resolvedOnTime = Instant.parse("2026-12-12T10:00:00Z"); // elapsed = 2, target = 2
        Instant resolvedLate = Instant.parse("2026-12-14T10:00:00Z"); // elapsed = 4, target = 2

        assertEquals(DelayCalculator.DelayState.COMPLETED_ON_TIME,
                DelayCalculator.calculate(entered, resolvedOnTime, 2, resolvedLate).state());

        DelayCalculator.DelayResult late = DelayCalculator.calculate(entered, resolvedLate, 2, resolvedLate);
        assertEquals(DelayCalculator.DelayState.COMPLETED_LATE, late.state());
        assertEquals(2, late.daysOver());
    }

    @Test
    void istMidnightBoundaryUsesIstDate() {
        // 2026-12-14 18:35 UTC = 2026-12-15 00:05 IST
        Instant enteredIst15 = Instant.parse("2026-12-14T18:35:00Z");
        // 2026-12-16 18:20 UTC = 2026-12-16 23:50 IST (elapsed = 1, target = 1 -> WITHIN_TARGET)
        Instant nowIst16 = Instant.parse("2026-12-16T18:20:00Z");
        assertEquals(DelayCalculator.DelayState.WITHIN_TARGET,
                DelayCalculator.calculate(enteredIst15, null, 1, nowIst16).state());
    }

    @Test
    void scAggregationFindsWorstOperationAndMaxDaysOver() {
        Instant t1 = Instant.parse("2026-12-10T04:00:00Z");
        Instant t2 = Instant.parse("2026-12-12T04:00:00Z");
        DelayCalculator.ScDelayAggregate agg = DelayCalculator.aggregateSc(List.of(
                new DelayCalculator.OpDelaySample("Milling", 1, t2),
                new DelayCalculator.OpDelaySample("Turning", 4, t1)));
        assertEquals("Turning", agg.worstOperationName());
        assertEquals(4, agg.maxDaysOver());
        assertEquals(t1, agg.oldestWaitingSince());
    }
}
