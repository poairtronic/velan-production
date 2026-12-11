package com.velan.production.execution.internal.application;

import com.velan.production.execution.internal.domain.operationcontrol.OperationControlResult;
import com.velan.production.execution.internal.domain.operationcontrol.ResequenceCommand;
import com.velan.production.shared.security.AuthenticatedUser;
import org.springframework.stereotype.Service;

@Service
public class OperationResequenceService {

    public OperationControlResult execute(ResequenceCommand command, String idempotencyKey, AuthenticatedUser actor) {
        throw new UnsupportedOperationException("OperationResequenceService will be implemented in Phase 33.4");
    }
}
