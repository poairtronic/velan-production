package com.velan.production.order.internal.application;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.time.Duration;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MaterialSyncPropertiesTests {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void defaultsPassValidation() {
        MaterialSyncProperties defaults = MaterialSyncProperties.defaults();
        assertFalse(defaults.enabled());
        assertTrue(defaults.isPositivePollInterval());
        assertTrue(defaults.isLockAtMostForValid());
        assertTrue(defaults.isSingleThreadScheduler());
        assertTrue(validator.validate(defaults).isEmpty());
    }

    @Test
    void rejectsInvalidDurationsBatchSizeOrPoolSize() {
        MaterialSyncProperties zeroPoll = new MaterialSyncProperties(
                true, Duration.ZERO, 50, 1, Duration.ofMinutes(4));
        assertFalse(zeroPoll.isPositivePollInterval());
        assertFalse(validator.validate(zeroPoll).isEmpty());

        MaterialSyncProperties zeroBatch = new MaterialSyncProperties(
                true, Duration.ofSeconds(30), 0, 1, Duration.ofMinutes(4));
        assertFalse(validator.validate(zeroBatch).isEmpty());

        MaterialSyncProperties lockTooShort = new MaterialSyncProperties(
                true, Duration.ofSeconds(30), 50, 1, Duration.ofSeconds(30));
        assertFalse(lockTooShort.isLockAtMostForValid());
        assertFalse(validator.validate(lockTooShort).isEmpty());

        MaterialSyncProperties multiThread = new MaterialSyncProperties(
                true, Duration.ofSeconds(30), 50, 2, Duration.ofMinutes(4));
        assertFalse(multiThread.isSingleThreadScheduler());
        assertFalse(validator.validate(multiThread).isEmpty());
    }
}
