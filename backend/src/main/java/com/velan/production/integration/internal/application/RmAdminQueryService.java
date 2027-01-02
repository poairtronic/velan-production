package com.velan.production.integration.internal.application;

import com.velan.production.integration.api.RmInboxDetailResponse;
import com.velan.production.integration.api.RmInboxEventResponse;
import com.velan.production.integration.api.RmInboxSummaryResponse;
import com.velan.production.integration.api.RmRefreshRequest;
import com.velan.production.integration.api.RmRefreshResponse;
import com.velan.production.integration.api.RmStatusResponse;
import com.velan.production.integration.api.RmSyncAdminFacade;
import com.velan.production.integration.api.RmSyncRunResponse;
import com.velan.production.integration.api.domain.RmConnectorMode;
import com.velan.production.integration.internal.domain.RmEntityType;
import com.velan.production.integration.internal.domain.RmInboxEvent;
import com.velan.production.integration.internal.domain.RmInboxEventStatus;
import com.velan.production.integration.internal.domain.RmInboxRepository;
import com.velan.production.integration.internal.domain.RmSyncHistoryRepository;
import com.velan.production.integration.internal.domain.RmSyncOutcome;
import com.velan.production.integration.internal.domain.RmSyncRun;
import com.velan.production.integration.internal.domain.RmSyncStatus;
import com.velan.production.integration.internal.domain.RmSyncTriggerType;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.persistence.PageQuery;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Application service backing {@code /api/v1/admin/integrations/rm/*} endpoints.
 * All read endpoints are strictly read-only; only {@link #triggerManualRefresh} initiates a sync and records an audit event.
 */
@Service
public class RmAdminQueryService implements RmSyncAdminFacade {

    private final RmSyncStatusService statusService;
    private final RmSyncConfigPort configPort;
    private final RmSyncHistoryRepository historyRepository;
    private final RmInboxRepository inboxRepository;
    private final RmSyncService syncService;
    private final AuditService auditService;
    private final Clock clock;

    public RmAdminQueryService(
            RmSyncStatusService statusService,
            RmSyncConfigPort configPort,
            RmSyncHistoryRepository historyRepository,
            RmInboxRepository inboxRepository,
            RmSyncService syncService,
            AuditService auditService,
            ObjectProvider<Clock> clockProvider) {
        this.statusService = Objects.requireNonNull(statusService, "statusService must not be null");
        this.configPort = Objects.requireNonNull(configPort, "configPort must not be null");
        this.historyRepository = Objects.requireNonNull(historyRepository, "historyRepository must not be null");
        this.inboxRepository = Objects.requireNonNull(inboxRepository, "inboxRepository must not be null");
        this.syncService = Objects.requireNonNull(syncService, "syncService must not be null");
        this.auditService = Objects.requireNonNull(auditService, "auditService must not be null");
        this.clock = clockProvider.getIfAvailable(Clock::systemUTC);
    }

    @Transactional(readOnly = true)
    public RmStatusResponse getStatus() {
        RmSyncStatusService.RmSyncDetailedStatus detailed = statusService.getStatus();
        var snap = detailed.snapshot();
        Duration pollInterval = configPort.pollInterval();

        Instant nextScheduledRun = null;
        if (snap.mode() == RmConnectorMode.LIVE && configPort.schedulingEnabled()) {
            Instant anchor = snap.lastRunFinishedAt() != null ? snap.lastRunFinishedAt() : clock.instant();
            nextScheduledRun = anchor.plus(pollInterval);
        }

        Map<String, Integer> failures = new LinkedHashMap<>();
        detailed.consecutiveFailuresByEntity().forEach((k, v) -> failures.put(k.name(), v));

        return new RmStatusResponse(
                snap.mode(),
                snap.enabled(),
                pollInterval.toString(),
                nextScheduledRun,
                snap.lastSuccessByEntity(),
                Map.copyOf(failures),
                snap.lastRunStatus(),
                snap.lastRunStartedAt(),
                snap.lastRunFinishedAt(),
                snap.lastRunError());
    }

    @Transactional(readOnly = true)
    public PageQuery.PageResult<RmSyncRunResponse> listRuns(
            Integer page,
            Integer size,
            String entityType,
            String status,
            String triggerType,
            Instant from,
            Instant to) {
        PageQuery pq = parsePageQuery(page, size);
        RmEntityType parsedEntity = parseEnum(entityType, RmEntityType.class, "entityType");
        RmSyncStatus parsedStatus = parseEnum(status, RmSyncStatus.class, "status");
        RmSyncTriggerType parsedTrigger = parseEnum(triggerType, RmSyncTriggerType.class, "triggerType");

        PageQuery.PageResult<RmSyncRun> result = historyRepository.findPage(
                parsedEntity, parsedStatus, parsedTrigger, from, to, pq);
        List<RmSyncRunResponse> mapped = result.items().stream()
                .map(RmAdminQueryService::toRunResponse)
                .toList();
        return new PageQuery.PageResult<>(mapped, result.page(), result.size(), result.totalElements(), result.totalPages());
    }

    @Transactional(readOnly = true)
    public RmInboxSummaryResponse getInboxSummary() {
        Map<String, Map<String, Long>> counts = new LinkedHashMap<>();
        for (RmEntityType et : RmEntityType.values()) {
            Map<String, Long> byStatus = new LinkedHashMap<>();
            for (RmInboxEventStatus st : RmInboxEventStatus.values()) {
                byStatus.put(st.name(), 0L);
            }
            counts.put(et.name(), byStatus);
        }

        for (RmInboxRepository.InboxSummaryRow row : inboxRepository.summarizeCounts()) {
            counts.get(row.entityType().name()).put(row.status().name(), row.count());
        }

        Instant oldestPending = inboxRepository.findOldestPendingFirstSeenAt().orElse(null);
        Long ageSeconds = oldestPending != null
                ? Math.max(0L, Duration.between(oldestPending, clock.instant()).getSeconds())
                : null;

        return new RmInboxSummaryResponse(counts, oldestPending, ageSeconds);
    }

    @Transactional(readOnly = true)
    public PageQuery.PageResult<RmInboxEventResponse> listInbox(
            Integer page,
            Integer size,
            String entityType,
            String status,
            String externalRef) {
        PageQuery pq = parsePageQuery(page, size);
        RmEntityType parsedEntity = parseEnum(entityType, RmEntityType.class, "entityType");
        RmInboxEventStatus parsedStatus = parseEnum(status, RmInboxEventStatus.class, "status");

        PageQuery.PageResult<RmInboxEvent> result = inboxRepository.findPage(
                parsedEntity, parsedStatus, externalRef, pq);
        List<RmInboxEventResponse> mapped = result.items().stream()
                .map(RmAdminQueryService::toInboxEventResponse)
                .toList();
        return new PageQuery.PageResult<>(mapped, result.page(), result.size(), result.totalElements(), result.totalPages());
    }

    @Transactional(readOnly = true)
    public RmInboxDetailResponse getInboxDetail(UUID id) {
        RmInboxEvent event = inboxRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("RM inbox event not found: " + id));
        return new RmInboxDetailResponse(
                event.id(),
                event.entityType().name(),
                event.externalId(),
                event.externalRef(),
                event.payloadHash(),
                event.normalizedPayloadJson(),
                event.rawPayloadJson(),
                event.status().name(),
                event.firstSeenAt(),
                event.lastSeenAt(),
                event.consumedAt(),
                event.errorMessage());
    }

    @Override
    public RmSyncAdminFacade.RmRefreshResult triggerManualRefresh(UUID actorUserId, RmRefreshRequest request) {
        Set<RmEntityType> targets = EnumSet.allOf(RmEntityType.class);
        if (request != null && request.entityTypes() != null && !request.entityTypes().isEmpty()) {
            targets = EnumSet.noneOf(RmEntityType.class);
            for (String raw : request.entityTypes()) {
                RmEntityType parsed = parseEnum(raw, RmEntityType.class, "entityTypes");
                if (parsed == null) {
                    throw new ValidationException("entityTypes must not contain blank values");
                }
                targets.add(parsed);
            }
        }

        RmSyncService.RmSyncExecutionResult result = syncService.runSync(RmSyncTriggerType.MANUAL, actorUserId, targets);

        Map<String, String> statusMap = new LinkedHashMap<>();
        result.entityStatuses().forEach((k, v) -> statusMap.put(k.name(), v.name()));

        auditService.recordIndependent(AuditEvent.of(
                AuditAction.CREATE,
                "rm_sync_history",
                "MANUAL_REFRESH",
                null,
                null,
                Map.of(
                        "triggeredBy", actorUserId != null ? actorUserId.toString() : "SYSTEM",
                        "triggeredAt", clock.instant().toString(),
                        "entityTypes", targets.stream().map(e -> e.name()).toList(),
                        "outcome", result.outcome().name(),
                        "entityStatuses", statusMap),
                "Manual RM sync refresh"));

        return new RmSyncAdminFacade.RmRefreshResult(
                result.outcome() == RmSyncOutcome.COMPLETED || result.outcome() == RmSyncOutcome.PARTIAL_FAILURE,
                new RmRefreshResponse(
                        result.outcome().name(),
                        Map.copyOf(statusMap),
                        result.message(),
                        result.autoImportFailures()));
    }

    private static RmSyncRunResponse toRunResponse(RmSyncRun run) {
        String entityType = run.syncType().startsWith("RM_POLL_")
                ? run.syncType().substring("RM_POLL_".length())
                : run.syncType();
        return new RmSyncRunResponse(
                run.id(),
                run.syncType(),
                entityType,
                run.startedAt(),
                run.finishedAt(),
                run.status().name(),
                run.recordsRead(),
                run.recordsWritten(),
                run.errorMessage(),
                run.cursorBefore(),
                run.cursorAfter(),
                run.triggerType().name(),
                run.triggeredBy(),
                run.durationMs());
    }

    private static RmInboxEventResponse toInboxEventResponse(RmInboxEvent event) {
        return new RmInboxEventResponse(
                event.id(),
                event.entityType().name(),
                event.externalId(),
                event.externalRef(),
                event.payloadHash(),
                event.normalizedPayloadJson(),
                event.status().name(),
                event.firstSeenAt(),
                event.lastSeenAt(),
                event.consumedAt(),
                event.errorMessage());
    }

    private static PageQuery parsePageQuery(Integer page, Integer size) {
        try {
            return PageQuery.of(page, size, null);
        } catch (IllegalArgumentException ex) {
            throw new ValidationException(ex.getMessage());
        }
    }

    private static <E extends Enum<E>> E parseEnum(String raw, Class<E> enumType, String fieldName) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Enum.valueOf(enumType, raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new ValidationException("Invalid " + fieldName + ": " + raw);
        }
    }
}
