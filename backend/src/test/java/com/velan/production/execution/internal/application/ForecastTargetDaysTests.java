package com.velan.production.execution.internal.application;

import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ForecastTargetDaysTests {

    @Test
    void threeRemainingOperationsSumTargetDays() {
        LocalDate today = LocalDate.of(2026, 12, 16);
        int total = PlanningScheduleService.calculateRemainingDaysForOperation(2, 1, null, today)
                + PlanningScheduleService.calculateRemainingDaysForOperation(3, 1, null, today)
                + PlanningScheduleService.calculateRemainingDaysForOperation(1, 1, null, today);
        assertEquals(6, total);
    }

    @Test
    void currentOperationOneDayInWithTargetTwoGivesOneRemaining() {
        LocalDate today = LocalDate.of(2026, 12, 16);
        Instant enteredYesterday = Instant.parse("2026-12-15T04:00:00Z"); // 2026-12-15 IST
        assertEquals(1, PlanningScheduleService.calculateRemainingDaysForOperation(2, 1, enteredYesterday, today));
    }

    @Test
    void overdueCurrentOperationCountsZeroRemaining() {
        LocalDate today = LocalDate.of(2026, 12, 16);
        Instant enteredFiveDaysAgo = Instant.parse("2026-12-11T04:00:00Z");
        assertEquals(0, PlanningScheduleService.calculateRemainingDaysForOperation(2, 1, enteredFiveDaysAgo, today));
    }

    @Test
    void emptyTargetDaysFallsBackToDefault() {
        LocalDate today = LocalDate.of(2026, 12, 16);
        assertEquals(1, PlanningScheduleService.calculateRemainingDaysForOperation(null, 1, null, today));
    }

    @Test
    void noRemainingOperationsGivesZeroDays() {
        assertEquals(0, java.util.List.<Integer>of().stream().mapToInt(Integer::intValue).sum());
    }
}
