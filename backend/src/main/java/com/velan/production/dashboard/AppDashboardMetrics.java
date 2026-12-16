package com.velan.production.dashboard;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;

public final class AppDashboardMetrics {

    public static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    private AppDashboardMetrics() {
    }

    public static double passRate(long passed, long inspected) {
        if (inspected <= 0) {
            return 0.0;
        }
        return Math.round((passed * 1000.0) / inspected) / 10.0;
    }

    public static double averageHours(List<Long> durationSeconds) {
        if (durationSeconds == null || durationSeconds.isEmpty()) {
            return 0.0;
        }
        long sum = 0;
        for (long s : durationSeconds) {
            sum += Math.max(0, s);
        }
        return Math.round((sum / 3600.0 / durationSeconds.size()) * 10.0) / 10.0;
    }

    public static int progressPercent(long completed, long total) {
        if (total <= 0) {
            return 0;
        }
        return (int) Math.min(100, Math.round((completed * 100.0) / total));
    }

    public static boolean isVendorDcOverdue(Instant createdAt, int overdueDays, Instant now) {
        if (createdAt == null || overdueDays <= 0) {
            return false;
        }
        LocalDate createdDate = createdAt.atZone(IST).toLocalDate();
        LocalDate today = (now != null ? now : Instant.now()).atZone(IST).toLocalDate();
        return ChronoUnit.DAYS.between(createdDate, today) > overdueDays;
    }

    public static String inHouseStageLabel(String operationName) {
        if (operationName == null || operationName.isBlank()) {
            return "";
        }
        return operationName.trim() + "-I";
    }
}
