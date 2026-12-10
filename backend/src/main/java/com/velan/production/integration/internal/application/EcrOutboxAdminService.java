package com.velan.production.integration.internal.application;

import com.velan.production.integration.api.EcrReportDelivered;
import com.velan.production.integration.internal.domain.EcrOutboxStore;
import com.velan.production.integration.internal.domain.OutboxEvent;
import com.velan.production.integration.internal.domain.OutboxEventStatus;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.NotFoundException;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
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

    public static final Pattern REPORT_NUMBER_PATTERN = Pattern.compile("^AGIPL-\\d{4}-ERR-\\d{5,}$");
    public static final int MIN_REASON_LENGTH = 10;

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
        return redrive(id, actorId, actorRole, ambiguousConfirmed, "Manual ECR outbox redrive");
    }

    @Transactional
    public OutboxEvent redrive(
            UUID id,
            UUID actorId,
            String actorRole,
            boolean ambiguousConfirmed,
            String reason) {
        Objects.requireNonNull(id, "id must not be null");
        String normalizedReason = validateReason(reason);

        OutboxEvent current = store.findById(id)
                .orElseThrow(() -> new NotFoundException("ECR outbox event not found: " + id));

        if (current.status() != OutboxEventStatus.DEAD_LETTER
                && current.status() != OutboxEventStatus.AMBIGUOUS_TIMEOUT) {
            throw new ConflictException(
                    "Cannot redrive outbox event from status " + current.status()
                            + "; only DEAD_LETTER or AMBIGUOUS_TIMEOUT events can be retried");
        }

        if (current.status() == OutboxEventStatus.AMBIGUOUS_TIMEOUT && !ambiguousConfirmed) {
            throw new BusinessRuleException(
                    "Re-driving an AMBIGUOUS_TIMEOUT outbox event requires explicit confirmation that ECR has no existing report");
        }

        Instant now = Instant.now(clock);
        OutboxEvent redriven = current.redrive(now);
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
                        normalizedReason),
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
        return manualResolve(id, actorId, actorRole, reportNumber, reportId, "Manual ECR outbox resolve");
    }

    @Transactional
    public OutboxEvent manualResolve(
            UUID id,
            UUID actorId,
            String actorRole,
            String reportNumber,
            String reportId,
            String reason) {
        Objects.requireNonNull(id, "id must not be null");
        String normalizedReason = validateReason(reason);

        if (reportNumber == null || reportNumber.isBlank()) {
            throw new BusinessRuleException("reportNumber must not be blank");
        }
        String trimmedReportNumber = reportNumber.trim();
        if (!REPORT_NUMBER_PATTERN.matcher(trimmedReportNumber).matches()) {
            throw new BusinessRuleException(
                    "reportNumber must match ECR format AGIPL-YYYY-ERR-NNNNN (got: " + trimmedReportNumber + ")");
        }

        OutboxEvent current = store.findById(id)
                .orElseThrow(() -> new NotFoundException("ECR outbox event not found: " + id));

        if (current.status() != OutboxEventStatus.DEAD_LETTER
                && current.status() != OutboxEventStatus.AMBIGUOUS_TIMEOUT) {
            throw new ConflictException(
                    "Cannot manually resolve outbox event from status " + current.status()
                            + "; only DEAD_LETTER or AMBIGUOUS_TIMEOUT events can be resolved");
        }

        if (store.existsByEcrReportNumberAndIdNot(trimmedReportNumber, id)) {
            throw new ConflictException(
                    "ECR reportNumber " + trimmedReportNumber + " is already linked to another outbox event");
        }

        Instant now = Instant.now(clock);
        OutboxEvent resolved = current.manualResolve(now, trimmedReportNumber, reportId);
        store.updateManualResolve(resolved);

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
                        normalizedReason),
                actorId,
                actorRole);

        EcrReportDelivered delivered = new EcrReportDelivered(
                resolved.id(),
                resolved.aggregateType(),
                resolved.aggregateId(),
                resolved.scId(),
                resolved.ecrReportNumber(),
                resolved.ecrReportId(),
                resolved.sentAt(),
                true);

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

    private static String validateReason(String reason) {
        if (reason == null || reason.trim().length() < MIN_REASON_LENGTH) {
            throw new BusinessRuleException(
                    "reason is required and must be at least " + MIN_REASON_LENGTH + " characters");
        }
        return reason.trim();
    }
}
