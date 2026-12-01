package com.velan.production.integration.internal.infrastructure;

import com.velan.production.integration.api.EcrExceptionPayload;
import com.velan.production.integration.api.EcrGateway;
import com.velan.production.integration.api.EcrSendResult;
import java.util.UUID;

/**
 * Disabled stub for ECR exception gateway.
 */
class DisabledEcrGateway implements EcrGateway {

    @Override
    public EcrSendResult dispatch(EcrExceptionPayload payload, UUID idempotencyKey) {
        return EcrSendResult.disabled();
    }
}
