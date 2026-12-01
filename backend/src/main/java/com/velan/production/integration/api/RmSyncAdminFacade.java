package com.velan.production.integration.api;

import com.velan.production.shared.persistence.PageQuery;
import java.time.Instant;
import java.util.UUID;

/**
 * Public facade for RM connector status, run history, inbox inspection, and manual refresh.
 */
public interface RmSyncAdminFacade {

    RmStatusResponse getStatus();

    PageQuery.PageResult<RmSyncRunResponse> listRuns(
            Integer page,
            Integer size,
            String entityType,
            String status,
            String triggerType,
            Instant from,
            Instant to);

    RmInboxSummaryResponse getInboxSummary();

    PageQuery.PageResult<RmInboxEventResponse> listInbox(
            Integer page,
            Integer size,
            String entityType,
            String status,
            String externalRef);

    RmInboxDetailResponse getInboxDetail(UUID id);

    RmRefreshResult triggerManualRefresh(UUID actorUserId, RmRefreshRequest request);

    record RmRefreshResult(boolean completed, RmRefreshResponse response) {
    }
}
