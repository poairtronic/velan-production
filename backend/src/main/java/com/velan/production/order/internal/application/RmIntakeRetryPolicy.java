package com.velan.production.order.internal.application;

/**
 * Pure retry policy for unexpected RM intake failures (Po decision Q5).
 * Validation/mapping rejections are consumed immediately and never enter this policy.
 */
public final class RmIntakeRetryPolicy {

    public record RetryDecision(int newRetryCount, boolean markFailed) {
    }

    private RmIntakeRetryPolicy() {
    }

    /**
     * Computes the next retry count and terminal status after an unexpected failure.
     * With {@code maxRetries = 3}, initial failure (0 -> 1) and retries 1 -> 2, 2 -> 3 stay PENDING;
     * the failure after 3 retries (3 -> 4) marks the event FAILED.
     */
    public static RetryDecision onUnexpectedFailure(int currentRetryCount, int maxRetries) {
        int safeCurrent = Math.max(0, currentRetryCount);
        int safeMax = Math.max(0, maxRetries);
        int next = safeCurrent + 1;
        boolean markFailed = next > safeMax;
        return new RetryDecision(next, markFailed);
    }
}
