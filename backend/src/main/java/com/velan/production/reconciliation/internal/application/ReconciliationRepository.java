package com.velan.production.reconciliation.internal.application;

import com.velan.production.reconciliation.internal.domain.ReconciliationRunStatus;
import com.velan.production.reconciliation.internal.domain.ReconciliationTriggerType;
import com.velan.production.shared.persistence.PageQuery;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public interface ReconciliationRepository {

    UUID insertRun(ReconciliationTriggerType triggerType, Instant startedAt, UUID triggeredBy);

    void markRunCompleted(UUID runId, Instant completedAt, int total, int high, int medium, int low);

    void markRunFailed(UUID runId, Instant completedAt, String errorMessage);

    Set<String> findFingerprintsInEarlierCompletedRuns(UUID excludeRunId);

    Map<String, AckState> findAcknowledgementsByFingerprints(Set<String> fingerprints);

    void reopenAcknowledgement(String fingerprint, Instant now);

    void insertItemsBatch(UUID runId, List<ItemInsert> items);

    int deleteRunsOlderThan(Instant cutoff);

    void upsertAcknowledgement(String fingerprint, String valueHash, String note, UUID actorId, Instant now);

    default void upsertAcknowledgement(
            String fingerprint,
            String valueHash,
            String resolutionCategory,
            String note,
            String linkedReferenceId,
            UUID actorId,
            Instant now) {
        upsertAcknowledgement(fingerprint, valueHash, note, actorId, now);
    }

    Optional<String> findLatestValueHashForFingerprint(String fingerprint);

    PageQuery.PageResult<RunSummary> listRuns(int page, int size);

    default PageQuery.PageResult<RunItemRow> listRunItems(
            UUID runId,
            String severity,
            String mismatchType,
            String ackStatus,
            String search,
            int page,
            int size) {
        return new PageQuery.PageResult<>(List.of(), Math.max(0, page), Math.min(100, Math.max(1, size)), 0L, 0);
    }

    DashboardCounts getLastCompletedDashboardCounts();

    record AckState(String valueHash, String status) {}
    record ItemInsert(ReconciliationFinding finding, boolean isNewHigh) {}
    record RunSummary(
            UUID id,
            ReconciliationTriggerType triggerType,
            ReconciliationRunStatus status,
            Instant startedAt,
            Instant completedAt,
            int totalItems,
            int highCount,
            int mediumCount,
            int lowCount,
            String errorMessage) {}
    record RunItemRow(
            UUID id,
            UUID runId,
            String mismatchType,
            String severity,
            String fingerprint,
            String valueHash,
            String entityRef,
            String summary,
            String detailJson,
            boolean isNewHigh,
            String ackStatus,
            String resolutionCategory,
            String ackNote,
            String linkedReferenceId,
            UUID acknowledgedBy,
            String acknowledgedByName,
            Instant acknowledgedAt,
            Instant reopenedAt,
            Instant createdAt) {}
    record DashboardCounts(int high, int medium, int low) {}
}
