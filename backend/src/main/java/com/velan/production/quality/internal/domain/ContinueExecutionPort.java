package com.velan.production.quality.internal.domain;

import com.velan.production.quality.api.ExceptionExecutionCommand;
import com.velan.production.quality.api.ExceptionExecutionResult;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Port for set-based bulk execution of {@code CONTINUE} (concession) dispositions (Phase 32.4).
 */
public interface ContinueExecutionPort {

    List<ExceptionExecutionResult> executeContinueBulk(
            List<ExceptionExecutionCommand> commands,
            UUID actorId,
            Instant now);
}
