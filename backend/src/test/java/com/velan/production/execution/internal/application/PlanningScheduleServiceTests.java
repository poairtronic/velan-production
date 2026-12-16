package com.velan.production.execution.internal.application;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlanningScheduleServiceTests {

    @Test
    void calculateDaysNeededReturnsZeroWhenNoRemainingOps() {
        assertEquals(0, PlanningScheduleService.calculateDaysNeeded(0, 30, 50));
    }

    @Test
    void calculateDaysNeededRoundsUpByDailyCapacity() {
        assertEquals(1, PlanningScheduleService.calculateDaysNeeded(50, 30, 50));
        assertEquals(2, PlanningScheduleService.calculateDaysNeeded(51, 30, 50));
    }

    @Test
    void isOverCapacityWarnsOnlyWhenScheduledExceedsLimit() {
        assertFalse(PlanningScheduleService.isOverCapacity(49, 50));
        assertFalse(PlanningScheduleService.isOverCapacity(50, 50));
        assertTrue(PlanningScheduleService.isOverCapacity(51, 50));
    }

    @Test
    void forecastCompletionDateAddsEstimatedDaysToToday() {
        LocalDate today = LocalDate.of(2026, 12, 16);
        int estimatedDays = PlanningScheduleService.calculateDaysNeeded(100, 30, 50);
        assertEquals(2, estimatedDays);
        assertEquals(LocalDate.of(2026, 12, 18), today.plusDays(estimatedDays));
    }
}
