package com.velan.production.order.internal.application;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class RmAbsencePolicyTests {

    private static final Duration GRACE = Duration.ofMinutes(10);
    private static final Instant FULL_POLL_START = Instant.parse("2026-12-02T12:00:00Z");

    @Test
    void returnsTrueWhenLastSeenAtIsNull() {
        assertTrue(RmAbsencePolicy.isAbsentBeyondGrace(null, FULL_POLL_START, GRACE));
    }

    @Test
    void returnsTrueWhenLastSeenBeforeCutoff() {
        Instant beforeCutoff = FULL_POLL_START.minus(GRACE).minusSeconds(1);
        assertTrue(RmAbsencePolicy.isAbsentBeyondGrace(beforeCutoff, FULL_POLL_START, GRACE));
    }

    @Test
    void returnsFalseWhenLastSeenExactlyAtCutoffOrWithinGrace() {
        Instant exactCutoff = FULL_POLL_START.minus(GRACE);
        Instant withinGrace = FULL_POLL_START.minus(Duration.ofMinutes(5));
        Instant afterStart = FULL_POLL_START.plusSeconds(3);

        assertFalse(RmAbsencePolicy.isAbsentBeyondGrace(exactCutoff, FULL_POLL_START, GRACE));
        assertFalse(RmAbsencePolicy.isAbsentBeyondGrace(withinGrace, FULL_POLL_START, GRACE));
        assertFalse(RmAbsencePolicy.isAbsentBeyondGrace(afterStart, FULL_POLL_START, GRACE));
    }
}
