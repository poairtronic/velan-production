package com.velan.production.dashboard;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PersonalDashboardMetricsTests {

    @Test
    void rejectRateComputesPercentageOrZero() {
        assertEquals(0.0, PersonalDashboardMetrics.rejectRate(0, 0));
        assertEquals(25.0, PersonalDashboardMetrics.rejectRate(1, 4));
        assertEquals(100.0, PersonalDashboardMetrics.rejectRate(5, 5));
    }

    @Test
    void startOfWeekMondayReturnsMonday() {
        LocalDate wednesday = LocalDate.of(2026, 12, 16);
        assertEquals(LocalDate.of(2026, 12, 14), PersonalDashboardMetrics.startOfWeekMonday(wednesday));
        LocalDate monday = LocalDate.of(2026, 12, 14);
        assertEquals(monday, PersonalDashboardMetrics.startOfWeekMonday(monday));
    }

    @Test
    void startOfMonthReturnsFirstDay() {
        assertEquals(LocalDate.of(2026, 12, 1), PersonalDashboardMetrics.startOfMonth(LocalDate.of(2026, 12, 17)));
    }
}
