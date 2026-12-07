package com.velan.production.order.internal.application;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.time.Duration;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MaterialSyncPropertiesTests {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void defaultsPassValidation() {
        MaterialSyncProperties defaults = MaterialSyncProperties.defaults();
        assertFalse(defaults.enabled());
        assertEquals(20, defaults.maxSizeCardsPerTick());
        assertEquals(Duration.ofSeconds(60), defaults.tickTimeBudget());
        assertTrue(defaults.isPositivePollInterval());
        assertTrue(defaults.isPositiveTickTimeBudget());
        assertTrue(defaults.isLockAtMostForValid());
        assertTrue(defaults.isSingleThreadScheduler());
        assertTrue(validator.validate(defaults).isEmpty());
    }

    @Test
    void rejectsInvalidDurationsBudgetBatchSizeOrPoolSize() {
        MaterialSyncProperties zeroPoll = new MaterialSyncProperties(
                true, Duration.ZERO, 20, Duration.ofSeconds(60), 1, Duration.ofMinutes(4));
        assertFalse(zeroPoll.isPositivePollInterval());
        assertFalse(validator.validate(zeroPoll).isEmpty());

        MaterialSyncProperties zeroBudget = new MaterialSyncProperties(
                true, Duration.ofSeconds(30), 20, Duration.ZERO, 1, Duration.ofMinutes(4));
        assertFalse(zeroBudget.isPositiveTickTimeBudget());
        assertFalse(validator.validate(zeroBudget).isEmpty());

        MaterialSyncProperties zeroBatch = new MaterialSyncProperties(
                true, Duration.ofSeconds(30), 0, Duration.ofSeconds(60), 1, Duration.ofMinutes(4));
        assertFalse(validator.validate(zeroBatch).isEmpty());

        // lockAtMostFor must be >= tickTimeBudget + 120s (60s + 120s = 180s; 179s rejected)
        MaterialSyncProperties lockTooShort = new MaterialSyncProperties(
                true, Duration.ofSeconds(30), 20, Duration.ofSeconds(60), 1, Duration.ofSeconds(179));
        assertFalse(lockTooShort.isLockAtMostForValid());
        assertFalse(validator.validate(lockTooShort).isEmpty());

        MaterialSyncProperties multiThread = new MaterialSyncProperties(
                true, Duration.ofSeconds(30), 20, Duration.ofSeconds(60), 2, Duration.ofMinutes(4));
        assertFalse(multiThread.isSingleThreadScheduler());
        assertFalse(validator.validate(multiThread).isEmpty());
    }
}
