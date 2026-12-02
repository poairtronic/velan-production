package com.velan.production.integration.internal.infrastructure;

import com.velan.production.integration.api.RmMappingIssue;
import com.velan.production.integration.api.RmScInboxPort;
import com.velan.production.integration.api.domain.RequeueOutcome;
import com.velan.production.integration.api.domain.RmContractVersion;
import com.velan.production.integration.api.domain.RmMappingIssueCode;
import com.velan.production.integration.internal.domain.RmEntityType;
import com.velan.production.integration.internal.domain.RmInboxEventStatus;
import com.velan.production.integration.internal.domain.RmInboxRepository;
import com.velan.production.integration.internal.domain.RmInboxRepository.LatestScInboxRow;
import com.velan.production.integration.internal.domain.RmSyncCursorRepository;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Infrastructure adapter exposing {@link RmScInboxPort} to the {@code order} module.
 */
@Component
class RmScInboxAdapter implements RmScInboxPort {

    private static final int MAX_RAW_REF_LEN = 500;

    private final IntegrationProperties properties;
    private final RmInboxRepository inboxRepository;
    private final RmSyncCursorRepository cursorRepository;
    private final ObjectMapper objectMapper;

    RmScInboxAdapter(
            IntegrationProperties properties,
            RmInboxRepository inboxRepository,
            RmSyncCursorRepository cursorRepository,
            ObjectProvider<ObjectMapper> objectMapperProvider) {
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.inboxRepository = Objects.requireNonNull(inboxRepository, "inboxRepository must not be null");
        this.cursorRepository = Objects.requireNonNull(cursorRepository, "cursorRepository must not be null");
        this.objectMapper = objectMapperProvider.getIfAvailable(() -> JsonMapper.builder().build());
    }

    @Override
    public RmIntakeConfig getIntakeConfig() {
        IntegrationProperties.RmProperties rm = properties.rm();
        IntegrationProperties.RmIntakeProperties intake = rm.intake();
        return new RmIntakeConfig(
                intake.enabled(),
                rm.contract(),
                intake.batchSize(),
                intake.timeBudget(),
                intake.maxRetries(),
                intake.absenceGracePeriod());
    }

    @Override
    public Optional<RmScSyncCursorState> getSizeCardCursorState() {
        return cursorRepository.findByEntityType(RmEntityType.SC)
                .map(c -> new RmScSyncCursorState(
                        c.lastCursor(),
                        c.lastSuccessAt(),
                        c.baselineCompletedAt(),
                        c.lastPollFullSnapshot()));
    }

    @Override
    public void markBaselineCompletedIfPending(Instant completedAt) {
        Objects.requireNonNull(completedAt, "completedAt must not be null");
        cursorRepository.markBaselineCompletedIfPending(RmEntityType.SC, completedAt);
    }

    @Override
    public List<RmPendingScEvent> loadPendingSizeCardEvents(int limit) {
        return inboxRepository.findPendingByEntityType(RmEntityType.SC, limit).stream()
                .map(row -> new RmPendingScEvent(
                        row.id(),
                        row.externalId(),
                        row.externalRef(),
                        row.payloadHash(),
                        row.normalizedPayloadJson(),
                        row.rawPayloadJson(),
                        row.retryCount(),
                        row.firstSeenAt()))
                .toList();
    }

    @Override
    public boolean hasMorePendingSizeCardEvents() {
        return inboxRepository.existsPendingByEntityType(RmEntityType.SC);
    }

    @Override
    public RmScMappingResult mapPendingSizeCardEvent(RmPendingScEvent event, RmContractVersion contractVersion) {
        Objects.requireNonNull(event, "event must not be null");
        RmContractVersion effectiveContract = contractVersion != null ? contractVersion : RmContractVersion.LEGACY;
        String json = (event.rawPayloadJson() != null && !event.rawPayloadJson().isBlank())
                ? event.rawPayloadJson()
                : event.normalizedPayloadJson();
        if (json == null || json.isBlank()) {
            return new RmScMappingResult(
                    Optional.empty(),
                    List.of(new RmMappingIssue(
                            RmMappingIssueCode.INVALID_CONTRACT_PAYLOAD,
                            event.externalId(),
                            null,
                            event.externalRef(),
                            null,
                            "Inbox event has blank payload JSON",
                            null)));
        }

        JsonNode root;
        try {
            root = objectMapper.readTree(json);
        } catch (Exception ex) {
            return new RmScMappingResult(
                    Optional.empty(),
                    List.of(new RmMappingIssue(
                            RmMappingIssueCode.INVALID_CONTRACT_PAYLOAD,
                            event.externalId(),
                            null,
                            event.externalRef(),
                            null,
                            "Malformed JSON in inbox event: " + ex.getMessage(),
                            truncate(json))));
        }

        if (effectiveContract == RmContractVersion.V1) {
            RmContractV1Mapper.ContractSingleOutcome out = RmContractV1Mapper.parseSingleScOrEnvelope(root);
            return new RmScMappingResult(Optional.ofNullable(out.payload()), out.issues());
        }

        RmPayloadMapper.ContractMappingOutcome out = RmPayloadMapper.mapLegacyScNodeToContract(root);
        return new RmScMappingResult(Optional.ofNullable(out.payload()), out.issues());
    }

    @Override
    public int markEventsConsumedBatch(List<UUID> eventIds, Instant consumedAt) {
        return inboxRepository.markConsumedBatch(eventIds, consumedAt);
    }

    @Override
    public int markPendingSizeCardEventsConsumed(String rmScId, Instant consumedAt) {
        return inboxRepository.markPendingConsumedByExternalId(RmEntityType.SC, rmScId, consumedAt);
    }

    @Override
    public Optional<RmPendingScEvent> findLatestSizeCardEvent(String rmScId) {
        return inboxRepository.findLatestSizeCardEvent(rmScId)
                .map(row -> new RmPendingScEvent(
                        row.id(),
                        row.externalId(),
                        row.externalRef(),
                        row.payloadHash(),
                        row.normalizedPayloadJson(),
                        row.rawPayloadJson(),
                        row.retryCount(),
                        row.firstSeenAt()));
    }

    @Override
    public void recordRetryOrFail(
            UUID eventId,
            int newRetryCount,
            boolean markFailed,
            String errorMessage,
            Instant errorAt) {
        inboxRepository.updateRetryOrFail(eventId, newRetryCount, markFailed, errorMessage, errorAt);
    }

    @Override
    public RequeueResult requeueLatestSizeCardEvent(String rmScId) {
        Optional<LatestScInboxRow> latestOpt = inboxRepository.lockLatestSizeCardEventForRequeue(rmScId);
        if (latestOpt.isEmpty()) {
            return new RequeueResult(RequeueOutcome.NOT_FOUND, null, null, null);
        }
        LatestScInboxRow row = latestOpt.get();
        if (row.status() == RmInboxEventStatus.PENDING) {
            return new RequeueResult(
                    RequeueOutcome.ALREADY_PENDING, row.id(), row.externalRef(), row.status().name());
        }
        RmContractVersion contract = properties.rm().contract() != null
                ? properties.rm().contract()
                : RmContractVersion.LEGACY;
        boolean hasRaw = row.rawPayloadJson() != null && !row.rawPayloadJson().isBlank();
        boolean hasNorm = row.normalizedPayloadJson() != null && !row.normalizedPayloadJson().isBlank();
        boolean usable = contract == RmContractVersion.V1 ? (hasRaw || hasNorm) : hasRaw;
        if (!usable) {
            return new RequeueResult(
                    RequeueOutcome.PAYLOAD_UNUSABLE, row.id(), row.externalRef(), row.status().name());
        }
        int updated = inboxRepository.requeueEventToPending(row.id());
        if (updated == 0) {
            return new RequeueResult(
                    RequeueOutcome.ALREADY_PENDING, row.id(), row.externalRef(), row.status().name());
        }
        return new RequeueResult(RequeueOutcome.REQUEUED, row.id(), row.externalRef(), row.status().name());
    }

    private static String truncate(String s) {
        if (s == null) {
            return null;
        }
        return s.length() <= MAX_RAW_REF_LEN ? s : s.substring(0, MAX_RAW_REF_LEN) + "...";
    }
}
