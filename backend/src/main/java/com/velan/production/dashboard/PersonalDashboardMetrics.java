package com.velan.production.dashboard;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;

public final class PersonalDashboardMetrics {

    private PersonalDashboardMetrics() {}

    public static double rejectRate(long failed, long total) {
        if (total <= 0) {
            return 0.0;
        }
        return Math.round((failed * 1000.0) / total) / 10.0;
    }

    public static LocalDate startOfWeekMonday(LocalDate date) {
        return date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    }

    public static LocalDate startOfMonth(LocalDate date) {
        return date.withDayOfMonth(1);
    }
}
