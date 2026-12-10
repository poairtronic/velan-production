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

    record ContinueOutcome(
            ExceptionExecutionResult result,
            UUID scProductId,
            UUID snapshotStepId) {
    }

    List<ExceptionExecutionResult> executeContinueBulk(
            List<ExceptionExecutionCommand> commands,
            UUID actorId,
            Instant now);

    default List<ContinueOutcome> executeContinueBulkWithContext(
            List<ExceptionExecutionCommand> commands,
            UUID actorId,
            Instant now) {
        return executeContinueBulk(commands, actorId, now).stream()
                .map(r -> new ContinueOutcome(r, null, null))
                .toList();
    }
}
