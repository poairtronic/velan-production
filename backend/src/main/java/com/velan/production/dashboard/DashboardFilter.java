package com.velan.production.dashboard;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

/**
 * Common dashboard filter parameters (Q39-3, Q39-12).
 * Event-history date filters use IST (Asia/Kolkata) day boundaries converted to UTC Instants.
 */
public record DashboardFilter(
        LocalDate fromDate,
        LocalDate toDate,
        UUID scId,
        UUID productId,
        UUID poId,
        UUID sectionId) {

    public static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    public DashboardFilter {
        if (fromDate != null && toDate != null && fromDate.isAfter(toDate)) {
            throw new IllegalArgumentException("fromDate must not be after toDate");
        }
    }

    /** Inclusive start of {@code fromDate} in IST, converted to UTC {@link Instant}. */
    public Instant fromInstantUtc() {
        return fromDate == null ? null : fromDate.atStartOfDay(IST).toInstant();
    }

    /** Exclusive end of {@code toDate} (start of next day in IST), converted to UTC {@link Instant}. */
    public Instant toExclusiveInstantUtc() {
        return toDate == null ? null : toDate.plusDays(1).atStartOfDay(IST).toInstant();
    }
}
