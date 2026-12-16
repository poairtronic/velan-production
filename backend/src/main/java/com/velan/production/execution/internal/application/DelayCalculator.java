package com.velan.production.execution.internal.application;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;

/**
 * Pure, DB-free delay calculator using IST calendar dates.
 */
public final class DelayCalculator {

    public static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    public enum DelayState {
        NOT_APPLICABLE,
        WITHIN_TARGET,
        DELAYED_OPEN,
        COMPLETED_ON_TIME,
        COMPLETED_LATE
    }

    public record DelayResult(DelayState state, int daysOver) {
    }

    public record ScDelayAggregate(String worstOperationName, int maxDaysOver, Instant oldestWaitingSince) {
    }

    public record OpDelaySample(String operationName, int daysOver, Instant waitingRoomEnteredAt) {
    }

    private DelayCalculator() {
    }

    public static DelayResult calculate(
            Instant waitingRoomEnteredAt,
            Instant resolvedAt,
            Integer targetDays,
            Instant now) {
        return calculate(waitingRoomEnteredAt, resolvedAt, resolvedAt != null, targetDays, now);
    }

    public static DelayResult calculate(
            Instant waitingRoomEnteredAt,
            Instant resolvedAt,
            boolean isResolvedStatus,
            Integer targetDays,
            Instant now) {
        if (targetDays == null || targetDays <= 0 || waitingRoomEnteredAt == null) {
            return new DelayResult(DelayState.NOT_APPLICABLE, 0);
        }
        if (isResolvedStatus && resolvedAt == null) {
            return new DelayResult(DelayState.NOT_APPLICABLE, 0);
        }
        LocalDate enteredDate = waitingRoomEnteredAt.atZone(IST).toLocalDate();
        if (resolvedAt != null) {
            LocalDate resolvedDate = resolvedAt.atZone(IST).toLocalDate();
            int elapsed = (int) ChronoUnit.DAYS.between(enteredDate, resolvedDate);
            if (elapsed > targetDays) {
                return new DelayResult(DelayState.COMPLETED_LATE, elapsed - targetDays);
            }
            return new DelayResult(DelayState.COMPLETED_ON_TIME, 0);
        }
        LocalDate today = (now != null ? now : Instant.now()).atZone(IST).toLocalDate();
        int elapsed = (int) ChronoUnit.DAYS.between(enteredDate, today);
        if (elapsed > targetDays) {
            return new DelayResult(DelayState.DELAYED_OPEN, elapsed - targetDays);
        }
        return new DelayResult(DelayState.WITHIN_TARGET, 0);
    }

    public static ScDelayAggregate aggregateSc(List<OpDelaySample> delayedOps) {
        if (delayedOps == null || delayedOps.isEmpty()) {
            return new ScDelayAggregate(null, 0, null);
        }
        OpDelaySample worst = delayedOps.stream()
                .max(Comparator.comparingInt(OpDelaySample::daysOver))
                .orElseThrow();
        Instant oldest = delayedOps.stream()
                .map(OpDelaySample::waitingRoomEnteredAt)
                .filter(t -> t != null)
                .min(Instant::compareTo)
                .orElse(null);
        return new ScDelayAggregate(worst.operationName(), worst.daysOver(), oldest);
    }
}
