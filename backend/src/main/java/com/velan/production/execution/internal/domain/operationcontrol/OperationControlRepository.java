package com.velan.production.execution.internal.domain.operationcontrol;

import java.time.Instant;
import java.util.UUID;

public interface OperationControlRepository {

    int MAX_BULK_ITEMS = OperationControlValidator.MAX_BULK_ITEMS;

    OperationControlResult bypass(BypassCommand command, UUID actorId, Instant executedAt);

    OperationControlResult reopen(ReopenCommand command, UUID actorId, Instant executedAt);

    OperationControlResult addOperation(AddOperationCommand command, UUID actorId, Instant executedAt);

    OperationControlResult resequence(ResequenceCommand command, UUID actorId, Instant executedAt);
}
