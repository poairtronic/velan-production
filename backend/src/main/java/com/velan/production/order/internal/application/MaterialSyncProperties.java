package com.velan.production.order.internal.application;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.validation.annotation.Validated;

/**
 * Configuration properties for Phase 22 RM material-issue polling and dedicated single-thread scheduler.
 * Feature-flagged off by default ({@code MATERIAL_SYNC_ENABLED=false}).
 */
@Validated
@ConfigurationProperties(prefix = "app.material.sync")
public record MaterialSyncProperties(
        boolean enabled,
        @NotNull Duration pollInterval,
        @NotNull @Min(1) Integer maxSizeCardsPerTick,
        @NotNull Duration tickTimeBudget,
        @NotNull @Min(1) Integer schedulerPoolSize,
        @NotNull Duration lockAtMostFor) {

    public static final Duration DEFAULT_POLL_INTERVAL = Duration.ofSeconds(30);
    public static final int DEFAULT_MAX_SIZE_CARDS_PER_TICK = 20;
    public static final Duration DEFAULT_TICK_TIME_BUDGET = Duration.ofSeconds(60);
    public static final int DEFAULT_SCHEDULER_POOL_SIZE = 1;
    public static final Duration DEFAULT_LOCK_AT_MOST_FOR = Duration.ofMinutes(4);
    public static final Duration LOCK_SAFETY_MARGIN = Duration.ofSeconds(120);

    @ConstructorBinding
    public MaterialSyncProperties {
        if (pollInterval == null) {
            pollInterval = DEFAULT_POLL_INTERVAL;
        }
        if (maxSizeCardsPerTick == null) {
            maxSizeCardsPerTick = DEFAULT_MAX_SIZE_CARDS_PER_TICK;
        }
        if (tickTimeBudget == null) {
            tickTimeBudget = DEFAULT_TICK_TIME_BUDGET;
        }
        if (schedulerPoolSize == null) {
            schedulerPoolSize = DEFAULT_SCHEDULER_POOL_SIZE;
        }
        if (lockAtMostFor == null) {
            lockAtMostFor = DEFAULT_LOCK_AT_MOST_FOR;
        }
    }

    public static MaterialSyncProperties defaults() {
        return new MaterialSyncProperties(
                false,
                DEFAULT_POLL_INTERVAL,
                DEFAULT_MAX_SIZE_CARDS_PER_TICK,
                DEFAULT_TICK_TIME_BUDGET,
                DEFAULT_SCHEDULER_POOL_SIZE,
                DEFAULT_LOCK_AT_MOST_FOR);
    }

    @AssertTrue(message = "app.material.sync.poll-interval must be positive")
    public boolean isPositivePollInterval() {
        return pollInterval != null && !pollInterval.isNegative() && !pollInterval.isZero();
    }

    @AssertTrue(message = "app.material.sync.tick-time-budget must be positive")
    public boolean isPositiveTickTimeBudget() {
        return tickTimeBudget != null && !tickTimeBudget.isNegative() && !tickTimeBudget.isZero();
    }

    @AssertTrue(message = "app.material.sync.lock-at-most-for must be at least tick-time-budget + 120s")
    public boolean isLockAtMostForValid() {
        return lockAtMostFor != null
                && tickTimeBudget != null
                && !lockAtMostFor.isNegative()
                && !lockAtMostFor.isZero()
                && lockAtMostFor.compareTo(tickTimeBudget.plus(LOCK_SAFETY_MARGIN)) >= 0;
    }

    @AssertTrue(message = "app.material.sync.scheduler-pool-size must be 1 (dedicated single-thread scheduler)")
    public boolean isSingleThreadScheduler() {
        return schedulerPoolSize != null && schedulerPoolSize == 1;
    }
}
