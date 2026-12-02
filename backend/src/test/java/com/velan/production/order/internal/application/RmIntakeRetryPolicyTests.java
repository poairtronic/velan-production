package com.velan.production.order.internal.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.velan.production.order.internal.application.RmIntakeRetryPolicy.RetryDecision;
import org.junit.jupiter.api.Test;

class RmIntakeRetryPolicyTests {

    @Test
    void allowsThreeRetriesAcrossCyclesThenMarksFailed() {
        RetryDecision initialFailure = RmIntakeRetryPolicy.onUnexpectedFailure(0, 3);
        assertEquals(1, initialFailure.newRetryCount());
        assertFalse(initialFailure.markFailed());

        RetryDecision retry1Failure = RmIntakeRetryPolicy.onUnexpectedFailure(1, 3);
        assertEquals(2, retry1Failure.newRetryCount());
        assertFalse(retry1Failure.markFailed());

        RetryDecision retry2Failure = RmIntakeRetryPolicy.onUnexpectedFailure(2, 3);
        assertEquals(3, retry2Failure.newRetryCount());
        assertFalse(retry2Failure.markFailed());

        RetryDecision retry3Failure = RmIntakeRetryPolicy.onUnexpectedFailure(3, 3);
        assertEquals(4, retry3Failure.newRetryCount());
        assertTrue(retry3Failure.markFailed());
    }

    @Test
    void marksFailedImmediatelyWhenMaxRetriesIsZeroAndClampsNegatives() {
        RetryDecision zeroMax = RmIntakeRetryPolicy.onUnexpectedFailure(0, 0);
        assertEquals(1, zeroMax.newRetryCount());
        assertTrue(zeroMax.markFailed());

        RetryDecision negative = RmIntakeRetryPolicy.onUnexpectedFailure(-2, -1);
        assertEquals(1, negative.newRetryCount());
        assertTrue(negative.markFailed());
    }
}
