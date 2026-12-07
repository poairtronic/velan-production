package com.velan.production.engineering.internal.application;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "app.storage.cleanup")
public record StorageCleanupProperties(
        boolean enabled,
        @Min(1) int batchSize,
        @NotNull Duration pollInterval,
        @NotNull Duration batchTimeBudget,
        @NotNull Duration staleInFlightAfter,
        @NotNull Duration lockAtMostFor,
        @NotEmpty List<Duration> retryDelays) {

    public static final int DEFAULT_BATCH_SIZE = 50;
    public static final Duration DEFAULT_POLL_INTERVAL = Duration.ofSeconds(5);
    public static final Duration DEFAULT_BATCH_TIME_BUDGET = Duration.ofSeconds(60);
    public static final Duration DEFAULT_STALE_IN_FLIGHT_AFTER = Duration.ofMinutes(5);
    public static final Duration DEFAULT_LOCK_AT_MOST_FOR = Duration.ofMinutes(4);
    public static final Duration R2_READ_TIMEOUT_BUDGET = Duration.ofSeconds(120); // 4 x 30s
    public static final Duration STALE_SAFETY_MARGIN = Duration.ofSeconds(10);
    public static final List<Duration> DEFAULT_RETRY_DELAYS = List.of(
            Duration.ofSeconds(10),
            Duration.ofSeconds(30),
            Duration.ofMinutes(2),
            Duration.ofMinutes(5));

    @ConstructorBinding
    public StorageCleanupProperties {
        if (pollInterval == null) {
            pollInterval = DEFAULT_POLL_INTERVAL;
        }
        if (batchTimeBudget == null) {
            batchTimeBudget = DEFAULT_BATCH_TIME_BUDGET;
        }
        if (staleInFlightAfter == null) {
            staleInFlightAfter = DEFAULT_STALE_IN_FLIGHT_AFTER;
        }
        if (lockAtMostFor == null) {
            lockAtMostFor = DEFAULT_LOCK_AT_MOST_FOR;
        }
        retryDelays = retryDelays == null ? DEFAULT_RETRY_DELAYS : List.copyOf(retryDelays);
    }

    public static StorageCleanupProperties defaults() {
        return new StorageCleanupProperties(
                true,
                DEFAULT_BATCH_SIZE,
                DEFAULT_POLL_INTERVAL,
                DEFAULT_BATCH_TIME_BUDGET,
                DEFAULT_STALE_IN_FLIGHT_AFTER,
                DEFAULT_LOCK_AT_MOST_FOR,
                DEFAULT_RETRY_DELAYS);
    }

    @AssertTrue(message = "app.storage.cleanup.poll-interval must be positive")
    public boolean isPositivePollInterval() {
        return pollInterval != null && !pollInterval.isNegative() && !pollInterval.isZero();
    }

    @AssertTrue(message = "app.storage.cleanup.batch-time-budget must be positive")
    public boolean isPositiveBatchTimeBudget() {
        return batchTimeBudget != null && !batchTimeBudget.isNegative() && !batchTimeBudget.isZero();
    }

    @AssertTrue(message = "app.storage.cleanup.retry-delays must all be positive")
    public boolean isAllRetryDelaysPositive() {
        if (retryDelays == null || retryDelays.isEmpty()) {
            return false;
        }
        for (Duration delay : retryDelays) {
            if (delay == null || delay.isNegative() || delay.isZero()) {
                return false;
            }
        }
        return true;
    }

    @AssertTrue(message = "app.storage.cleanup.stale-in-flight-after must be longer than batchTimeBudget + 4x30s + 10s")
    public boolean isStaleThresholdValid() {
        if (staleInFlightAfter == null || batchTimeBudget == null) {
            return false;
        }
        Duration minExclusive = batchTimeBudget.plus(R2_READ_TIMEOUT_BUDGET).plus(STALE_SAFETY_MARGIN);
        return staleInFlightAfter.compareTo(minExclusive) > 0;
    }

    @AssertTrue(message = "app.storage.cleanup.lock-at-most-for must be at least batchTimeBudget + 4x30s")
    public boolean isLockAtMostForValid() {
        if (lockAtMostFor == null || batchTimeBudget == null) {
            return false;
        }
        Duration minInclusive = batchTimeBudget.plus(R2_READ_TIMEOUT_BUDGET);
        return lockAtMostFor.compareTo(minInclusive) >= 0;
    }
}
