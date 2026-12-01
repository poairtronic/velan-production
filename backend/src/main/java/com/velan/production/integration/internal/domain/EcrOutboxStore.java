package com.velan.production.integration.internal.domain;

import com.velan.production.shared.persistence.PageQuery;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Persistence port for ECR outbox dispatch, stale recovery, manual redrive/resolve, and Admin queries.
 */
public interface EcrOutboxStore {

    List<OutboxEvent> claimBatch(int batchSize, Instant now);

    void update(OutboxEvent event);

    int recoverStaleInFlight(Instant staleBefore, String errorMessage);

    Optional<OutboxEvent> findById(UUID id);

    Map<OutboxEventStatus, Long> summarizeByStatus();

    PageQuery.PageResult<OutboxEvent> findPage(OutboxEventStatus status, UUID scId, int page, int size);
}
