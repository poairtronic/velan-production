package com.velan.production.integration.internal.application;

import com.velan.production.integration.api.RmSyncStatusSnapshot;
import com.velan.production.integration.internal.domain.RmEntityType;
import com.velan.production.integration.internal.domain.RmSyncCursor;
import com.velan.production.integration.internal.domain.RmSyncCursorRepository;
import com.velan.production.integration.internal.domain.RmSyncHistoryRepository;
import com.velan.production.integration.internal.domain.RmSyncRun;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Builds read-only RM sync status snapshots and consecutive failure counts for Admin status APIs (13.6).
 */
@Service
public class RmSyncStatusService {

    public record RmSyncDetailedStatus(
            RmSyncStatusSnapshot snapshot,
            Map<RmEntityType, Integer> consecutiveFailuresByEntity) {
    }

    private final RmLiveFetchPort liveFetchPort;
    private final RmSyncCursorRepository cursorRepository;
    private final RmSyncHistoryRepository historyRepository;

    public RmSyncStatusService(
            RmLiveFetchPort liveFetchPort,
            RmSyncCursorRepository cursorRepository,
            RmSyncHistoryRepository historyRepository) {
        this.liveFetchPort = Objects.requireNonNull(liveFetchPort, "liveFetchPort must not be null");
        this.cursorRepository = Objects.requireNonNull(cursorRepository, "cursorRepository must not be null");
        this.historyRepository = Objects.requireNonNull(historyRepository, "historyRepository must not be null");
    }

    @Transactional(readOnly = true)
    public RmSyncDetailedStatus getStatus() {
        Map<String, Instant> lastSuccessByEntity = new LinkedHashMap<>();
        for (RmSyncCursor cursor : cursorRepository.findAll()) {
            if (cursor.lastSuccessAt() != null) {
                lastSuccessByEntity.put(cursor.entityType().name(), cursor.lastSuccessAt());
            }
        }

        RmSyncRun latest = historyRepository.findLatestRun().orElse(null);
        RmSyncStatusSnapshot snapshot = new RmSyncStatusSnapshot(
                liveFetchPort.effectiveMode(),
                liveFetchPort.isEnabled(),
                lastSuccessByEntity,
                latest != null ? latest.status().name() : null,
                latest != null ? latest.startedAt() : null,
                latest != null ? latest.finishedAt() : null,
                latest != null ? latest.errorMessage() : null);

        Map<RmEntityType, Integer> consecutiveFailures = historyRepository.countConsecutiveFailuresByEntity();
        return new RmSyncDetailedStatus(snapshot, consecutiveFailures);
    }
}
