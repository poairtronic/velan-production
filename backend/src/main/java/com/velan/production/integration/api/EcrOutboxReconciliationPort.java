package com.velan.production.integration.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Read-only port for reconciliation to inspect ECR outbox events without crossing module boundaries.
 */
public interface EcrOutboxReconciliationPort {

    List<EcrOutboxSnapshot> findEcrOutboxSnapshots();

    record EcrOutboxSnapshot(
            UUID outboxEventId,
            UUID aggregateId,
            String status,
            String ecrReportNumber,
            Instant createdAt) {
    }
}
