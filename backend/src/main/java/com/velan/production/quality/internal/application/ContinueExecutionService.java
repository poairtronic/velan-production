package com.velan.production.quality.internal.application;

import com.velan.production.quality.api.ExceptionExecutionCommand;
import com.velan.production.quality.api.ExceptionExecutionResult;
import com.velan.production.shared.security.AuthenticatedUser;
import java.util.List;
import org.springframework.stereotype.Service;

/**
 * Stub service for {@code CONTINUE} (concession) execution; implemented in Phase 32.4.
 */
@Service
public class ContinueExecutionService {

    public ExceptionExecutionResult execute(
            ExceptionExecutionCommand command,
            String idempotencyKey,
            AuthenticatedUser actor) {
        throw new UnsupportedOperationException("CONTINUE execution is not implemented yet (Phase 32.4)");
    }

    public List<ExceptionExecutionResult> executeBulk(
            List<ExceptionExecutionCommand> commands,
            String idempotencyKey,
            AuthenticatedUser actor) {
        throw new UnsupportedOperationException("CONTINUE execution is not implemented yet (Phase 32.4)");
    }
}
