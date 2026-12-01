package com.velan.production.integration.api;

import com.velan.production.shared.persistence.PageQuery;
import java.time.Instant;
import java.util.UUID;

/**
 * Public facade for ECR outbox status, inspection, manual retry, and manual resolve.
 */
public interface EcrOutboxAdminFacade {

    EcrStatusResponse getStatus();

    PageQuery.PageResult<EcrOutboxEventResponse> listOutbox(
            Integer page,
            Integer size,
            String status,
            String aggregateId,
            Instant from,
            Instant to,
            String reportNumber);

    EcrOutboxDetailResponse getOutboxDetail(UUID id);

    EcrOutboxDetailResponse retryOutboxEvent(UUID id, UUID actorId, String actorRole, EcrRetryRequest request);

    EcrOutboxDetailResponse resolveOutboxEvent(UUID id, UUID actorId, String actorRole, EcrResolveRequest request);
}
