package com.velan.production.integration.api;

import com.velan.production.integration.api.domain.EcrSendOutcome;
import java.util.Objects;

/**
 * Detailed outcome of dispatching an exception payload to ECR, distinguishing
 * retryable failures, ambiguous timeouts (BR-062), fatal 4xx errors, and disabled mode.
 */
public record EcrSendResult(
        EcrSendOutcome outcome,
        EcrAck ack,
        Integer httpStatus,
        String message) {

    public EcrSendResult {
        Objects.requireNonNull(outcome, "outcome must not be null");
        if (outcome == EcrSendOutcome.SENT && ack == null) {
            throw new IllegalArgumentException("ack must not be null when outcome is SENT");
        }
        if (outcome != EcrSendOutcome.SENT && ack != null) {
            throw new IllegalArgumentException("ack must be null when outcome is " + outcome);
        }
        if (outcome == EcrSendOutcome.FATAL && httpStatus == null) {
            throw new IllegalArgumentException("httpStatus must not be null when outcome is FATAL");
        }
        if ((outcome == EcrSendOutcome.RETRYABLE_FAILURE
                || outcome == EcrSendOutcome.AMBIGUOUS_TIMEOUT
                || outcome == EcrSendOutcome.FATAL)
                && (message == null || message.isBlank())) {
            throw new IllegalArgumentException("message must not be blank when outcome is " + outcome);
        }
    }

    public static EcrSendResult sent(EcrAck ack) {
        return new EcrSendResult(EcrSendOutcome.SENT, ack, 201, null);
    }

    public static EcrSendResult retryableFailure(Integer httpStatus, String message) {
        return new EcrSendResult(EcrSendOutcome.RETRYABLE_FAILURE, null, httpStatus, message);
    }

    public static EcrSendResult ambiguousTimeout(Integer httpStatus, String message) {
        return new EcrSendResult(EcrSendOutcome.AMBIGUOUS_TIMEOUT, null, httpStatus, message);
    }

    public static EcrSendResult fatal(int httpStatus, String message) {
        return new EcrSendResult(EcrSendOutcome.FATAL, null, httpStatus, message);
    }

    public static EcrSendResult disabled() {
        return new EcrSendResult(EcrSendOutcome.DISABLED, null, null, "Integration is disabled");
    }

    public IntegrationResult<EcrAck> toIntegrationResult() {
        return switch (outcome) {
            case SENT -> IntegrationResult.available(ack);
            case DISABLED -> IntegrationResult.disabled();
            case RETRYABLE_FAILURE, AMBIGUOUS_TIMEOUT, FATAL -> IntegrationResult.failed(message);
        };
    }
}
