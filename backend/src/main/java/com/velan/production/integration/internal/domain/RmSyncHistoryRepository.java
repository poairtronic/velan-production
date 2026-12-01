package com.velan.production.integration.internal.domain;

import com.velan.production.shared.persistence.PageQuery;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;

/**
 * Persistence port for {@code rm_sync_history}.
 */
public interface RmSyncHistoryRepository {

    void insertStarted(RmSyncRun run);

    void updateFinished(RmSyncRun run);

    Optional<RmSyncRun> findLatestRun();

    Map<RmEntityType, Integer> countConsecutiveFailuresByEntity();

    PageQuery.PageResult<RmSyncRun> findPage(
            RmEntityType entityType,
            RmSyncStatus status,
            RmSyncTriggerType triggerType,
            Instant from,
            Instant to,
            PageQuery pageQuery);
}
