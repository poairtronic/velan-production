package com.velan.production.integration.api;

import com.velan.production.integration.api.RmScContractDtos.RmScContractPayload;
import com.velan.production.integration.api.domain.RequeueOutcome;
import com.velan.production.integration.api.domain.RmContractVersion;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Public integration-module port used by the {@code order} module to consume {@code PENDING}
 * RM Size Card inbox events, map payloads, and track baseline/retry state without crossing internal boundaries.
 */
public interface RmScInboxPort {

    record RmIntakeConfig(
            boolean enabled,
            RmContractVersion contractVersion,
            int batchSize,
            Duration timeBudget,
            int maxRetries,
            Duration absenceGracePeriod) {

        public RmIntakeConfig(
                boolean enabled,
                RmContractVersion contractVersion,
                int batchSize,
                Duration timeBudget,
                int maxRetries) {
            this(enabled, contractVersion, batchSize, timeBudget, maxRetries, Duration.ofMinutes(10));
        }
    }

    record RmPendingScEvent(
            UUID id,
            String externalId,
            String externalRef,
            String payloadHash,
            String normalizedPayloadJson,
            String rawPayloadJson,
            int retryCount,
            Instant firstSeenAt) {
    }

    record RmScSyncCursorState(
            Instant lastCursor,
            Instant lastSuccessAt,
            Instant baselineCompletedAt,
            boolean lastPollFullSnapshot) {
    }

    record RmScMappingResult(
            Optional<RmScContractPayload> payload,
            List<RmMappingIssue> issues) {

        public RmScMappingResult {
            payload = payload == null ? Optional.empty() : payload;
            issues = issues == null ? List.of() : List.copyOf(issues);
        }
    }

    record RequeueResult(
            RequeueOutcome outcome,
            UUID eventId,
            String externalRef,
            String previousStatus) {
    }

    RmIntakeConfig getIntakeConfig();

    Optional<RmScSyncCursorState> getSizeCardCursorState();

    void markBaselineCompletedIfPending(Instant completedAt);

    List<RmPendingScEvent> loadPendingSizeCardEvents(int limit);

    boolean hasMorePendingSizeCardEvents();

    RmScMappingResult mapPendingSizeCardEvent(RmPendingScEvent event, RmContractVersion contractVersion);

    int markEventsConsumedBatch(List<UUID> eventIds, Instant consumedAt);

    int markPendingSizeCardEventsConsumed(String rmScId, Instant consumedAt);

    Optional<RmPendingScEvent> findLatestSizeCardEvent(String rmScId);

    void recordRetryOrFail(
            UUID eventId,
            int newRetryCount,
            boolean markFailed,
            String errorMessage,
            Instant errorAt);

    RequeueResult requeueLatestSizeCardEvent(String rmScId);
}
