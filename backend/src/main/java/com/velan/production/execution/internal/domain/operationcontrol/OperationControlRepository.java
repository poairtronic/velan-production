package com.velan.production.execution.internal.domain.operationcontrol;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface OperationControlRepository {

    int MAX_BULK_ITEMS = OperationControlValidator.MAX_BULK_ITEMS;

    record ProductStepContext(UUID scId, UUID scProductId, UUID snapshotStepId) {
    }

    record OperationControlOutcome(
            OperationControlResult result,
            List<ProductStepContext> stepContexts
    ) {
    }

    default OperationControlResult bypass(BypassCommand command, UUID actorId, Instant executedAt) {
        return bypassWithContext(command, actorId, executedAt).result();
    }

    OperationControlOutcome bypassWithContext(BypassCommand command, UUID actorId, Instant executedAt);

    default OperationControlResult reopen(ReopenCommand command, UUID actorId, Instant executedAt) {
        return reopenWithContext(command, actorId, executedAt).result();
    }

    OperationControlOutcome reopenWithContext(ReopenCommand command, UUID actorId, Instant executedAt);

    default OperationControlResult addOperation(AddOperationCommand command, UUID actorId, Instant executedAt) {
        return addOperationWithContext(command, actorId, executedAt).result();
    }

    OperationControlOutcome addOperationWithContext(AddOperationCommand command, UUID actorId, Instant executedAt);

    default OperationControlResult resequence(ResequenceCommand command, UUID actorId, Instant executedAt) {
        return resequenceWithContext(command, actorId, executedAt).result();
    }

    OperationControlOutcome resequenceWithContext(ResequenceCommand command, UUID actorId, Instant executedAt);
}
