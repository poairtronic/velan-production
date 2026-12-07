package com.velan.production.engineering.internal.application;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StorageCleanupPropertiesTests {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void defaultsPassValidation() {
        StorageCleanupProperties defaults = StorageCleanupProperties.defaults();
        assertTrue(defaults.isPositivePollInterval());
        assertTrue(defaults.isPositiveBatchTimeBudget());
        assertTrue(defaults.isAllRetryDelaysPositive());
        assertTrue(defaults.isStaleThresholdValid());
        assertTrue(defaults.isLockAtMostForValid());
        assertTrue(validator.validate(defaults).isEmpty());
    }

    @Test
    void rejectsInvalidThresholdsAndNonPositiveDurationsOrBatch() {
        StorageCleanupProperties zeroBatch = new StorageCleanupProperties(
                true, 0, Duration.ofSeconds(5), Duration.ofSeconds(60),
                Duration.ofMinutes(5), Duration.ofMinutes(4), StorageCleanupProperties.DEFAULT_RETRY_DELAYS);
        assertFalse(validator.validate(zeroBatch).isEmpty());

        StorageCleanupProperties zeroPoll = new StorageCleanupProperties(
                true, 50, Duration.ZERO, Duration.ofSeconds(60),
                Duration.ofMinutes(5), Duration.ofMinutes(4), StorageCleanupProperties.DEFAULT_RETRY_DELAYS);
        assertFalse(zeroPoll.isPositivePollInterval());
        assertFalse(validator.validate(zeroPoll).isEmpty());

        StorageCleanupProperties zeroBudget = new StorageCleanupProperties(
                true, 50, Duration.ofSeconds(5), Duration.ZERO,
                Duration.ofMinutes(5), Duration.ofMinutes(4), StorageCleanupProperties.DEFAULT_RETRY_DELAYS);
        assertFalse(zeroBudget.isPositiveBatchTimeBudget());
        assertFalse(validator.validate(zeroBudget).isEmpty());

        // staleInFlightAfter must be > 60s + 120s + 10s = 190s (190s exact is rejected)
        StorageCleanupProperties staleTooShort = new StorageCleanupProperties(
                true, 50, Duration.ofSeconds(5), Duration.ofSeconds(60),
                Duration.ofSeconds(190), Duration.ofMinutes(4), StorageCleanupProperties.DEFAULT_RETRY_DELAYS);
        assertFalse(staleTooShort.isStaleThresholdValid());
        assertFalse(validator.validate(staleTooShort).isEmpty());

        // lockAtMostFor must be >= 60s + 120s = 180s (179s is rejected)
        StorageCleanupProperties lockTooShort = new StorageCleanupProperties(
                true, 50, Duration.ofSeconds(5), Duration.ofSeconds(60),
                Duration.ofMinutes(5), Duration.ofSeconds(179), StorageCleanupProperties.DEFAULT_RETRY_DELAYS);
        assertFalse(lockTooShort.isLockAtMostForValid());
        assertFalse(validator.validate(lockTooShort).isEmpty());

        StorageCleanupProperties badRetry = new StorageCleanupProperties(
                true, 50, Duration.ofSeconds(5), Duration.ofSeconds(60),
                Duration.ofMinutes(5), Duration.ofMinutes(4), List.of(Duration.ofSeconds(10), Duration.ZERO));
        assertFalse(badRetry.isAllRetryDelaysPositive());
        assertFalse(validator.validate(badRetry).isEmpty());
    }
}
