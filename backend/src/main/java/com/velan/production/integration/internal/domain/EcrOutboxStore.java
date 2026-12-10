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

    record StatusMetrics(
            Map<OutboxEventStatus, Long> countsByStatus,
            Instant oldestPendingOrRetryAt,
            Instant lastPublishedAt) {
    }

    List<OutboxEvent> claimBatch(int batchSize, Instant now);

    void update(OutboxEvent event);

    default void updateManualResolve(OutboxEvent event) {
        update(event);
    }

    int recoverStaleInFlight(Instant staleBefore, String errorMessage);

    Optional<OutboxEvent> findById(UUID id);

    boolean existsByEcrReportNumberAndIdNot(String reportNumber, UUID excludeId);

    Map<OutboxEventStatus, Long> summarizeByStatus();

    StatusMetrics getStatusMetrics();

    PageQuery.PageResult<OutboxEvent> findPage(OutboxEventStatus status, UUID scId, int page, int size);

    PageQuery.PageResult<OutboxEvent> findPageFiltered(
            OutboxEventStatus status,
            String aggregateId,
            Instant from,
            Instant to,
            String reportNumberSearch,
            int page,
            int size);
}
