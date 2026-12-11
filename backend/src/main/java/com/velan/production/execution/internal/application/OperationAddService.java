package com.velan.production.execution.internal.application;

import com.velan.production.execution.internal.domain.operationcontrol.AddOperationCommand;
import com.velan.production.execution.internal.domain.operationcontrol.OperationControlResult;
import com.velan.production.shared.security.AuthenticatedUser;
import org.springframework.stereotype.Service;

@Service
public class OperationAddService {

    public OperationControlResult execute(AddOperationCommand command, String idempotencyKey, AuthenticatedUser actor) {
        throw new UnsupportedOperationException("OperationAddService will be implemented in Phase 33.4");
    }
}
