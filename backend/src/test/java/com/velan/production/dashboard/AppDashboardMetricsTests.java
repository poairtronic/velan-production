package com.velan.production.dashboard;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AppDashboardMetricsTests {

    @Test
    void passRateComputesPercentageOrZero() {
        assertEquals(0.0, AppDashboardMetrics.passRate(0, 0));
        assertEquals(95.0, AppDashboardMetrics.passRate(19, 20));
    }

    @Test
    void averageHoursComputesMeanHours() {
        assertEquals(0.0, AppDashboardMetrics.averageHours(List.of()));
        assertEquals(2.5, AppDashboardMetrics.averageHours(List.of(3600L, 14400L)));
    }

    @Test
    void progressPercentClampsTo100() {
        assertEquals(0, AppDashboardMetrics.progressPercent(0, 0));
        assertEquals(60, AppDashboardMetrics.progressPercent(3, 5));
        assertEquals(100, AppDashboardMetrics.progressPercent(6, 5));
    }

    @Test
    void vendorDcOverdueChecksCalendarDays() {
        Instant created = Instant.parse("2026-12-01T04:00:00Z");
        Instant onDay7 = Instant.parse("2026-12-08T10:00:00Z");
        Instant onDay8 = Instant.parse("2026-12-09T10:00:00Z");
        assertFalse(AppDashboardMetrics.isVendorDcOverdue(created, 7, onDay7));
        assertTrue(AppDashboardMetrics.isVendorDcOverdue(created, 7, onDay8));
    }

    @Test
    void inHouseStageLabelAppendsDashI() {
        assertEquals("Milling-I", AppDashboardMetrics.inHouseStageLabel("Milling"));
        assertEquals("", AppDashboardMetrics.inHouseStageLabel("  "));
    }
}
