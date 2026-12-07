package com.velan.production.integration.internal.infrastructure;

import com.velan.production.integration.api.RmMaterialInboxPort;
import com.velan.production.integration.internal.domain.RmEntityType;
import com.velan.production.integration.internal.domain.RmInboxRepository;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
class RmMaterialInboxAdapter implements RmMaterialInboxPort {

    private final RmInboxRepository inboxRepository;

    RmMaterialInboxAdapter(RmInboxRepository inboxRepository) {
        this.inboxRepository = Objects.requireNonNull(inboxRepository, "inboxRepository must not be null");
    }

    @Override
    public List<PendingMaterialIssueEvent> loadPendingMaterialIssueEvents(int limit) {
        return inboxRepository.findPendingByEntityType(RmEntityType.MATERIAL_ISSUE, limit).stream()
                .map(row -> new PendingMaterialIssueEvent(
                        row.id(),
                        row.externalId(),
                        row.externalRef(),
                        row.payloadHash(),
                        row.normalizedPayloadJson(),
                        row.retryCount(),
                        row.firstSeenAt()))
                .toList();
    }

    @Override
    public void markConsumed(UUID eventId, Instant consumedAt) {
        inboxRepository.markConsumedBatch(List.of(eventId), consumedAt);
    }

    @Override
    public void markConsumedBatch(List<UUID> eventIds, Instant consumedAt) {
        if (eventIds != null && !eventIds.isEmpty()) {
            inboxRepository.markConsumedBatch(eventIds, consumedAt);
        }
    }

    @Override
    public void markIgnored(UUID eventId, String reason, Instant ignoredAt) {
        inboxRepository.markConsumedBatch(List.of(eventId), ignoredAt);
    }

    @Override
    public void markFailedOrRetry(
            UUID eventId, int currentRetryCount, String errorMessage, int maxRetries, Instant failedAt) {
        int nextRetry = currentRetryCount + 1;
        inboxRepository.updateRetryOrFail(eventId, nextRetry, nextRetry >= maxRetries, errorMessage, failedAt);
    }
}
