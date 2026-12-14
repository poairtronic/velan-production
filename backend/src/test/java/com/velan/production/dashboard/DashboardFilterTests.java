package com.velan.production.dashboard;

import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DashboardFilterTests {

    @Test
    void convertsIstDayBoundariesToUtcInstants() {
        LocalDate day = LocalDate.of(2026, 12, 14);
        DashboardFilter filter = new DashboardFilter(day, day, null, null, null, null);

        // 2026-12-14 00:00:00 IST (+05:30) == 2026-12-13T18:30:00Z
        assertEquals(Instant.parse("2026-12-13T18:30:00Z"), filter.fromInstantUtc());
        // Exclusive end: 2026-12-15 00:00:00 IST (+05:30) == 2026-12-14T18:30:00Z
        assertEquals(Instant.parse("2026-12-14T18:30:00Z"), filter.toExclusiveInstantUtc());
    }

    @Test
    void nullDatesYieldNullInstants() {
        DashboardFilter filter = new DashboardFilter(null, null, null, null, null, null);
        assertNull(filter.fromInstantUtc());
        assertNull(filter.toExclusiveInstantUtc());
    }

    @Test
    void rejectsFromDateAfterToDate() {
        LocalDate from = LocalDate.of(2026, 12, 15);
        LocalDate to = LocalDate.of(2026, 12, 14);
        assertThrows(IllegalArgumentException.class,
                () -> new DashboardFilter(from, to, null, null, null, null));
    }
}
