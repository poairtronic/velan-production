package com.velan.production.dashboard;

import java.time.Instant;

/**
 * Common response envelope for dashboard endpoints.
 */
public record DashboardResponse<T>(
        T data,
        Instant generatedAt,
        boolean cached) {

    public static <T> DashboardResponse<T> live(T data) {
        return new DashboardResponse<>(data, Instant.now(), false);
    }

    public static <T> DashboardResponse<T> cached(T data, Instant generatedAt) {
        return new DashboardResponse<>(data, generatedAt, true);
    }
}
