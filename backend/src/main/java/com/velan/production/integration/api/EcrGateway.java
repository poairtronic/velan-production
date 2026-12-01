package com.velan.production.integration.api;

import java.util.Objects;
import java.util.UUID;

/**
 * Port for pushing exception notifications to ECR.
 * Called only by the outbox dispatcher.
 */
public interface EcrGateway {

    /**
     * Dispatches an exception payload to ECR with the given idempotency key
     * (typically {@code outbox_events.id}) and returns a granular {@link EcrSendResult}.
     */
    EcrSendResult dispatch(EcrExceptionPayload payload, UUID idempotencyKey);

    /**
     * Backward-compatible convenience method for existing callers.
     */
    default IntegrationResult<EcrAck> send(EcrExceptionPayload payload) {
        Objects.requireNonNull(payload, "payload must not be null");
        return dispatch(payload, payload.productionRef()).toIntegrationResult();
    }
}
