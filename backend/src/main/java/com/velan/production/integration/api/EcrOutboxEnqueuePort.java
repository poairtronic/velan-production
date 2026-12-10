package com.velan.production.integration.api;

import java.util.List;
import java.util.UUID;

/**
 * Cross-module port for idempotently enqueuing executed QC exceptions into the ECR outbox.
 */
public interface EcrOutboxEnqueuePort {

    record EnqueueResult(
            int enqueued,
            int skippedAlreadyQueued,
            int skippedMissingPo,
            int skippedNotExecuted) {

        public EnqueueResult(int enqueued, int skippedAlreadyQueued, int skippedMissingPo) {
            this(enqueued, skippedAlreadyQueued, skippedMissingPo, 0);
        }
    }

    EnqueueResult enqueue(List<UUID> exceptionIds);
}
