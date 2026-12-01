package com.velan.production.integration.internal.application;

import com.velan.production.integration.api.EcrReportDelivered;
import com.velan.production.integration.internal.domain.EcrOutboxStore;
import com.velan.production.integration.internal.domain.OutboxEvent;
import com.velan.production.integration.internal.domain.OutboxEventStatus;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.error.ValidationException;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Audited administrative operations for ECR outbox recovery (manual redrive and manual resolve).
 */
@Service
public class EcrOutboxAdminService {

    private final EcrOutboxStore store;
    private final AuditService auditService;
    private final ApplicationEventPublisher eventPublisher;
    private final Clock clock;

    public EcrOutboxAdminService(
            EcrOutboxStore store,
            AuditService auditService,
            ApplicationEventPublisher eventPublisher,
            ObjectProvider<Clock> clockProvider) {
        this.store = Objects.requireNonNull(store, "store must not be null");
        this.auditService = Objects.requireNonNull(auditService, "auditService must not be null");
        this.eventPublisher = Objects.requireNonNull(eventPublisher, "eventPublisher must not be null");
        this.clock = clockProvider.getIfAvailable(Clock::systemUTC);
    }

    @Transactional
    public OutboxEvent redrive(UUID id, UUID actorId, String actorRole, boolean ambiguousConfirmed) {
        Objects.requireNonNull(id, "id must not be null");
        OutboxEvent current = store.findById(id)
                .orElseThrow(() -> new NotFoundException("ECR outbox event not found: " + id));

        if (current.status() == OutboxEventStatus.AMBIGUOUS_TIMEOUT && !ambiguousConfirmed) {
            throw new ValidationException(
                    "Re-driving an AMBIGUOUS_TIMEOUT outbox event requires explicit confirmation that ECR has no existing report");
        }

        Instant now = Instant.now(clock);
        OutboxEvent redriven;
        try {
            redriven = current.redrive(now);
        } catch (IllegalStateException ex) {
            throw new ValidationException(ex.getMessage());
        }

        store.update(redriven);

        Map<String, Object> oldVal = new LinkedHashMap<>();
        oldVal.put("status", current.status().name());
        oldVal.put("attempts", current.attempts());
        oldVal.put("lastError", current.lastError() == null ? "" : current.lastError());

        Map<String, Object> newVal = new LinkedHashMap<>();
        newVal.put("status", redriven.status().name());
        newVal.put("attempts", redriven.attempts());
        newVal.put("ambiguousConfirmed", ambiguousConfirmed);

        auditService.record(
                AuditEvent.of(
                        AuditAction.STATUS_CHANGE,
                        "OUTBOX_EVENT",
                        id.toString(),
                        current.scId(),
                        oldVal,
                        newVal,
                        "Manual ECR outbox redrive"),
                actorId,
                actorRole);

        return redriven;
    }

    @Transactional
    public OutboxEvent manualResolve(
            UUID id,
            UUID actorId,
            String actorRole,
            String reportNumber,
            String reportId) {
        Objects.requireNonNull(id, "id must not be null");
        if (reportNumber == null || reportNumber.isBlank()) {
            throw new ValidationException("reportNumber must not be blank");
        }

        OutboxEvent current = store.findById(id)
                .orElseThrow(() -> new NotFoundException("ECR outbox event not found: " + id));

        Instant now = Instant.now(clock);
        OutboxEvent resolved;
        try {
            resolved = current.manualResolve(now, reportNumber, reportId);
        } catch (IllegalStateException | IllegalArgumentException ex) {
            throw new ValidationException(ex.getMessage());
        }

        store.update(resolved);

        Map<String, Object> oldVal = new LinkedHashMap<>();
        oldVal.put("status", current.status().name());
        oldVal.put("attempts", current.attempts());
        oldVal.put("lastError", current.lastError() == null ? "" : current.lastError());

        Map<String, Object> newVal = new LinkedHashMap<>();
        newVal.put("status", resolved.status().name());
        newVal.put("ecrReportNumber", resolved.ecrReportNumber());
        if (resolved.ecrReportId() != null) {
            newVal.put("ecrReportId", resolved.ecrReportId());
        }

        auditService.record(
                AuditEvent.of(
                        AuditAction.STATUS_CHANGE,
                        "OUTBOX_EVENT",
                        id.toString(),
                        current.scId(),
                        oldVal,
                        newVal,
                        "Manual ECR outbox resolve"),
                actorId,
                actorRole);

        EcrReportDelivered delivered = new EcrReportDelivered(
                resolved.id(),
                resolved.aggregateType(),
                resolved.aggregateId(),
                resolved.scId(),
                resolved.ecrReportNumber(),
                resolved.ecrReportId(),
                resolved.sentAt());

        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    eventPublisher.publishEvent(delivered);
                }
            });
        } else {
            eventPublisher.publishEvent(delivered);
        }

        return resolved;
    }
}
