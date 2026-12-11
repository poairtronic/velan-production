package com.velan.production.execution.internal.application;

import com.velan.production.execution.internal.domain.operationcontrol.OperationControlResult;
import com.velan.production.execution.internal.domain.operationcontrol.ReopenCommand;
import com.velan.production.shared.security.AuthenticatedUser;
import org.springframework.stereotype.Service;

@Service
public class OperationReopenService {

    public OperationControlResult execute(ReopenCommand command, String idempotencyKey, AuthenticatedUser actor) {
        throw new UnsupportedOperationException("OperationReopenService will be implemented in Phase 33.3");
    }
}
