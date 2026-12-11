package com.velan.production.execution.internal.application;

import com.velan.production.execution.internal.domain.operationcontrol.BypassCommand;
import com.velan.production.execution.internal.domain.operationcontrol.OperationControlResult;
import com.velan.production.shared.security.AuthenticatedUser;
import org.springframework.stereotype.Service;

@Service
public class OperationBypassService {

    public OperationControlResult execute(BypassCommand command, String idempotencyKey, AuthenticatedUser actor) {
        throw new UnsupportedOperationException("OperationBypassService will be implemented in Phase 33.3");
    }
}
