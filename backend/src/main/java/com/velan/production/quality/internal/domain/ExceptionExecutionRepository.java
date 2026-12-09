package com.velan.production.quality.internal.domain;

import com.velan.production.quality.api.ExceptionExecutionCommand;
import com.velan.production.quality.api.ExceptionExecutionResult;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public interface ExceptionExecutionRepository {

    int MAX_BULK_EXECUTE = 150;

    ExceptionExecutionResult executeExtraProcess(
            ExceptionExecutionCommand command,
            UUID actorId,
            Instant executedAt);

    ExceptionExecutionResult executeReturn(
            ExceptionExecutionCommand command,
            UUID actorId,
            Instant executedAt);

    List<ExceptionExecutionResult> executeBulk(
            List<ExceptionExecutionCommand> commands,
            UUID actorId,
            Instant executedAt);

    record RejectAndRestartOutcome(
            ExceptionExecutionResult result,
            UUID scId,
            UUID scProductId,
            UUID snapshotStepId) {
    }

    default List<ExceptionExecutionResult> executeRejectAndRestartBulk(
            List<ExceptionExecutionCommand> commands,
            UUID actorId,
            Instant executedAt) {
        return executeRejectAndRestartBulkWithContext(commands, actorId, executedAt).stream()
                .map(RejectAndRestartOutcome::result)
                .toList();
    }

    default List<RejectAndRestartOutcome> executeRejectAndRestartBulkWithContext(
            List<ExceptionExecutionCommand> commands,
            UUID actorId,
            Instant executedAt) {
        throw new UnsupportedOperationException("Implemented in Phase 30.3");
    }

    default int resolveExtraProcessOnQcPass(
            List<UUID> extraPieceOperationIds,
            UUID actorId,
            Instant occurredAt) {
        return 0;
    }

    default int resolveExecutedExtraExceptionsOnQcFail(
            List<UUID> extraPieceOperationIds,
            UUID actorId,
            Instant occurredAt) {
        return 0;
    }

    default Set<UUID> resolveReturnOnQcPass(
            List<UUID> passedPieceOperationIds,
            UUID actorId,
            Instant occurredAt) {
        return Set.of();
    }

    default int resolveReturnOnQcFail(
            List<UUID> failedPieceOperationIds,
            UUID actorId,
            Instant occurredAt) {
        return 0;
    }
}
