package com.velan.production.execution.internal.application;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DelayCalculatorTests {

    @Test
    void withinTarget() {
        Instant entered = Instant.parse("2026-12-15T04:00:00Z");
        Instant now = Instant.parse("2026-12-16T10:00:00Z");
        DelayCalculator.DelayResult res = DelayCalculator.calculate(entered, null, 3, now);
        assertEquals(DelayCalculator.DelayState.WITHIN_TARGET, res.state());
        assertEquals(0, res.daysOver());
    }

    @Test
    void delayedOneDayOver() {
        Instant entered = Instant.parse("2026-12-10T04:00:00Z");
        Instant now = Instant.parse("2026-12-13T10:00:00Z");
        DelayCalculator.DelayResult res = DelayCalculator.calculate(entered, null, 2, now);
        assertEquals(DelayCalculator.DelayState.DELAYED_OPEN, res.state());
        assertEquals(1, res.daysOver());
    }

    @Test
    void delayedThreeDaysOver() {
        Instant entered = Instant.parse("2026-12-10T04:00:00Z");
        Instant now = Instant.parse("2026-12-15T10:00:00Z");
        DelayCalculator.DelayResult res = DelayCalculator.calculate(entered, null, 2, now);
        assertEquals(DelayCalculator.DelayState.DELAYED_OPEN, res.state());
        assertEquals(3, res.daysOver());
    }

    @Test
    void exactlyOnTargetDayIsNotDelayed() {
        Instant entered = Instant.parse("2026-12-14T04:00:00Z");
        Instant now = Instant.parse("2026-12-16T10:00:00Z");
        DelayCalculator.DelayResult res = DelayCalculator.calculate(entered, null, 2, now);
        assertEquals(DelayCalculator.DelayState.WITHIN_TARGET, res.state());
        assertEquals(0, res.daysOver());
    }

    @Test
    void emptyTargetDaysIsNotApplicable() {
        Instant now = Instant.parse("2026-12-16T10:00:00Z");
        assertEquals(DelayCalculator.DelayState.NOT_APPLICABLE,
                DelayCalculator.calculate(now, null, null, now).state());
    }

    @Test
    void emptyWaitingRoomEnteredAtIsNotApplicable() {
        Instant now = Instant.parse("2026-12-16T10:00:00Z");
        assertEquals(DelayCalculator.DelayState.NOT_APPLICABLE,
                DelayCalculator.calculate(null, null, 3, now).state());
    }

    @Test
    void completedOnTime() {
        Instant entered = Instant.parse("2026-12-10T04:00:00Z");
        Instant resolved = Instant.parse("2026-12-12T10:00:00Z");
        assertEquals(DelayCalculator.DelayState.COMPLETED_ON_TIME,
                DelayCalculator.calculate(entered, resolved, 2, resolved).state());
    }

    @Test
    void completedLate() {
        Instant entered = Instant.parse("2026-12-10T04:00:00Z");
        Instant resolved = Instant.parse("2026-12-14T10:00:00Z");
        DelayCalculator.DelayResult late = DelayCalculator.calculate(entered, resolved, 2, resolved);
        assertEquals(DelayCalculator.DelayState.COMPLETED_LATE, late.state());
        assertEquals(2, late.daysOver());
    }

    @Test
    void istMidnightBoundary() {
        // 23:50 IST on 2026-12-15 = 18:20 UTC on 2026-12-15
        Instant entered = Instant.parse("2026-12-15T18:20:00Z");
        // 00:10 IST on 2026-12-16 = 18:40 UTC on 2026-12-15 (1 elapsed IST day)
        Instant now = Instant.parse("2026-12-15T18:40:00Z");
        assertEquals(DelayCalculator.DelayState.WITHIN_TARGET,
                DelayCalculator.calculate(entered, null, 1, now).state());
    }

    @Test
    void scAggregationWorstOperationMaxDaysOverOldestWaiting() {
        Instant t1 = Instant.parse("2026-12-10T04:00:00Z");
        Instant t2 = Instant.parse("2026-12-12T04:00:00Z");
        DelayCalculator.ScDelayAggregate agg = DelayCalculator.aggregateSc(List.of(
                new DelayCalculator.OpDelaySample("Milling", 1, t2),
                new DelayCalculator.OpDelaySample("Turning", 4, t1)));
        assertEquals("Turning", agg.worstOperationName());
        assertEquals(4, agg.maxDaysOver());
        assertEquals(t1, agg.oldestWaitingSince());
    }

    @Test
    void resolvedWithoutTimestampIsNotApplicable() {
        Instant entered = Instant.parse("2026-12-10T04:00:00Z");
        Instant now = Instant.parse("2026-12-16T10:00:00Z");
        assertEquals(DelayCalculator.DelayState.NOT_APPLICABLE,
                DelayCalculator.calculate(entered, null, true, 2, now).state());
    }
}
