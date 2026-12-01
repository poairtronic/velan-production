package com.velan.production.integration.internal.application;

import com.velan.production.integration.api.EcrOutboxAdminFacade;
import com.velan.production.integration.api.EcrOutboxDetailResponse;
import com.velan.production.integration.api.EcrOutboxEventResponse;
import com.velan.production.integration.api.EcrResolveRequest;
import com.velan.production.integration.api.EcrRetryRequest;
import com.velan.production.integration.api.EcrStatusResponse;
import com.velan.production.integration.api.domain.EcrConnectorMode;
import com.velan.production.integration.internal.domain.EcrOutboxStore;
import com.velan.production.integration.internal.domain.OutboxEvent;
import com.velan.production.integration.internal.domain.OutboxEventStatus;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.persistence.PageQuery;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Application query and command facade implementation for ECR outbox Admin/PM APIs.
 */
@Service
public class EcrOutboxQueryService implements EcrOutboxAdminFacade {

    private final EcrOutboxStore store;
    private final EcrDispatchConfigPort configPort;
    private final EcrOutboxAdminService adminService;
    private final Clock clock;

    public EcrOutboxQueryService(
            EcrOutboxStore store,
            EcrDispatchConfigPort configPort,
            EcrOutboxAdminService adminService,
            ObjectProvider<Clock> clockProvider) {
        this.store = Objects.requireNonNull(store, "store must not be null");
        this.configPort = Objects.requireNonNull(configPort, "configPort must not be null");
        this.adminService = Objects.requireNonNull(adminService, "adminService must not be null");
        this.clock = clockProvider.getIfAvailable(Clock::systemUTC);
    }

    @Override
    @Transactional(readOnly = true)
    public EcrStatusResponse getStatus() {
        EcrConnectorMode mode = configPort.effectiveMode();
        EcrOutboxStore.StatusMetrics metrics = store.getStatusMetrics();

        Map<String, Long> counts = new LinkedHashMap<>();
        for (OutboxEventStatus s : OutboxEventStatus.values()) {
            counts.put(s.name(), metrics.countsByStatus().getOrDefault(s, 0L));
        }

        long attentionCount = metrics.countsByStatus().getOrDefault(OutboxEventStatus.DEAD_LETTER, 0L)
                + metrics.countsByStatus().getOrDefault(OutboxEventStatus.AMBIGUOUS_TIMEOUT, 0L);

        Instant oldestAt = metrics.oldestPendingOrRetryAt();
        Long oldestAgeSeconds = oldestAt == null
                ? null
                : Math.max(0L, Duration.between(oldestAt, Instant.now(clock)).getSeconds());

        List<String> retryDelays = configPort.retryDelays().stream()
                .map(Duration::toString)
                .toList();

        return new EcrStatusResponse(
                mode,
                mode != EcrConnectorMode.DISABLED,
                configPort.pollInterval().toString(),
                retryDelays,
                Map.copyOf(counts),
                attentionCount,
                oldestAt,
                oldestAgeSeconds,
                metrics.lastPublishedAt());
    }

    @Override
    @Transactional(readOnly = true)
    public PageQuery.PageResult<EcrOutboxEventResponse> listOutbox(
            Integer page,
            Integer size,
            String status,
            String aggregateId,
            Instant from,
            Instant to,
            String reportNumber) {
        PageQuery pq = PageQuery.of(page, size, null);
        OutboxEventStatus statusEnum = parseStatus(status);
        PageQuery.PageResult<OutboxEvent> result = store.findPageFiltered(
                statusEnum, aggregateId, from, to, reportNumber, pq.page(), pq.size());
        List<EcrOutboxEventResponse> items = result.items().stream()
                .map(EcrOutboxQueryService::toSummary)
                .toList();
        return new PageQuery.PageResult<>(
                items, result.page(), result.size(), result.totalElements(), result.totalPages());
    }

    @Override
    @Transactional(readOnly = true)
    public EcrOutboxDetailResponse getOutboxDetail(UUID id) {
        Objects.requireNonNull(id, "id must not be null");
        OutboxEvent event = store.findById(id)
                .orElseThrow(() -> new NotFoundException("ECR outbox event not found: " + id));
        return toDetail(event);
    }

    @Override
    public EcrOutboxDetailResponse retryOutboxEvent(
            UUID id,
            UUID actorId,
            String actorRole,
            EcrRetryRequest request) {
        boolean confirmed = request != null && request.ambiguousConfirmed();
        String reason = request == null ? null : request.reason();
        OutboxEvent redriven = adminService.redrive(id, actorId, actorRole, confirmed, reason);
        return toDetail(redriven);
    }

    @Override
    public EcrOutboxDetailResponse resolveOutboxEvent(
            UUID id,
            UUID actorId,
            String actorRole,
            EcrResolveRequest request) {
        String reportNumber = request == null ? null : request.reportNumber();
        String reportId = request == null ? null : request.reportId();
        String reason = request == null ? null : request.reason();
        OutboxEvent resolved = adminService.manualResolve(id, actorId, actorRole, reportNumber, reportId, reason);
        return toDetail(resolved);
    }

    private static OutboxEventStatus parseStatus(String status) {
        if (status == null || status.isBlank()) {
            return null;
        }
        try {
            return OutboxEventStatus.valueOf(status.trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            throw new ValidationException("Invalid outbox status filter: " + status);
        }
    }

    private static EcrOutboxEventResponse toSummary(OutboxEvent e) {
        return new EcrOutboxEventResponse(
                e.id(),
                e.aggregateType(),
                e.aggregateId(),
                e.status().name(),
                e.attempts(),
                e.lastHttpStatus(),
                e.lastError(),
                e.ecrReportNumber(),
                e.createdAt(),
                e.sentAt(),
                e.nextRetryAt(),
                e.attemptStartedAt());
    }

    private static EcrOutboxDetailResponse toDetail(OutboxEvent e) {
        return new EcrOutboxDetailResponse(
                e.id(),
                e.aggregateType(),
                e.aggregateId(),
                e.eventType(),
                e.scId(),
                e.status().name(),
                e.attempts(),
                e.lastHttpStatus(),
                e.lastError(),
                e.ecrReportNumber(),
                e.ecrReportId(),
                e.createdAt(),
                e.sentAt(),
                e.nextRetryAt(),
                e.attemptStartedAt(),
                e.payloadJson());
    }
}
