package com.velan.production.execution.internal.application;

import com.velan.production.execution.api.ScLifecyclePort;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Phase 36.4 SC Completion & Lifecycle Engine.
 *
 * <p>Aggregates completion from {@link ProductSetCompletionService} without using
 * percentage averages. Maintains {@code BUILDING} vs {@code PRODUCTION_COMPLETE}
 * in {@code sc_completion_summaries} without modifying {@code sc_headers.status}.
 */
@Service
public class ScCompletionService implements ScLifecyclePort {

    public static final String STAGE_BUILDING = "BUILDING";
    public static final String STAGE_PRODUCTION_COMPLETE = "PRODUCTION_COMPLETE";
    public static final String STAGE_FINAL_QC_PASSED = "FINAL_QC_PASSED";
    public static final String STAGE_PACKING_CONFIRMED = "PACKING_CONFIRMED";
    public static final String STAGE_DISPATCH_PENDING = "DISPATCH_PENDING";
    public static final String STAGE_DISPATCH_CONFIRMED = "DISPATCH_CONFIRMED";
    public static final String STAGE_DELIVERED = "DELIVERED";

    private final ScCompletionRepository repository;
    private final ProductSetCompletionService setCompletionService;
    private final AuditService auditService;

    public ScCompletionService(
            ScCompletionRepository repository,
            ProductSetCompletionService setCompletionService,
            AuditService auditService) {
        this.repository = repository;
        this.setCompletionService = setCompletionService;
        this.auditService = auditService;
    }

    @Transactional
    public ScCompletionResult recalculateForSc(UUID scId, UUID actorId) {
        var setSummaries = setCompletionService.recalculateForSc(scId);

        int totalSets = 0;
        int completedSets = 0;
        for (var s : setSummaries) {
            totalSets += s.orderedSetQty();
            completedSets += s.completedSetQty();
        }
        int pendingSets = totalSets - completedSets;
        boolean allSetsComplete = totalSets > 0 && completedSets == totalSets;
        String targetStage = allSetsComplete ? STAGE_PRODUCTION_COMPLETE : STAGE_BUILDING;

        var existingOpt = repository.findAndLockSummary(scId);
        if (existingOpt.isEmpty()) {
            Instant completedAt = allSetsComplete ? Instant.now() : null;
            repository.insertInitialSummary(scId, targetStage, totalSets, completedSets, pendingSets, completedAt);
            if (allSetsComplete) {
                recordTransitionAudit(scId, STAGE_BUILDING, STAGE_PRODUCTION_COMPLETE, actorId);
            }
            return new ScCompletionResult(scId, targetStage, totalSets, completedSets, pendingSets, completedAt);
        }

        var existing = existingOpt.get();
        String currentStage = existing.lifecycleStage();
        // Do not regress downstream milestones (FINAL_QC_PASSED..DELIVERED) in Phase 36.4
        String nextStage = (STAGE_BUILDING.equals(currentStage) || STAGE_PRODUCTION_COMPLETE.equals(currentStage))
                ? targetStage
                : currentStage;
        Instant completedAt = STAGE_PRODUCTION_COMPLETE.equals(nextStage)
                ? (existing.productionCompletedAt() != null ? existing.productionCompletedAt() : Instant.now())
                : null;

        if (!nextStage.equals(currentStage)
                || totalSets != existing.totalSets()
                || completedSets != existing.completedSets()) {
            repository.updateSummary(scId, nextStage, totalSets, completedSets, pendingSets, completedAt, existing.version());
            if (!nextStage.equals(currentStage)) {
                recordTransitionAudit(scId, currentStage, nextStage, actorId);
            }
        }

        return new ScCompletionResult(scId, nextStage, totalSets, completedSets, pendingSets, completedAt);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<String> findLifecycleStage(UUID scId) {
        return repository.findAndLockSummary(scId).map(row -> row.lifecycleStage());
    }

    @Override
    @Transactional
    public void advanceToFinalQcPassed(UUID scId, UUID actorId) {
        var existing = repository.findAndLockSummary(scId)
                .orElseThrow(() -> new IllegalStateException("SC completion summary not found: " + scId));
        if (STAGE_FINAL_QC_PASSED.equals(existing.lifecycleStage())) {
            return;
        }
        if (!STAGE_PRODUCTION_COMPLETE.equals(existing.lifecycleStage())) {
            throw new IllegalStateException(
                    "SC must be in PRODUCTION_COMPLETE before Final QC approval, current: " + existing.lifecycleStage());
        }
        boolean updated = repository.updateSummary(
                scId,
                STAGE_FINAL_QC_PASSED,
                existing.totalSets(),
                existing.completedSets(),
                existing.pendingSets(),
                existing.productionCompletedAt(),
                existing.version());
        if (!updated) {
            throw new IllegalStateException("Concurrent modification advancing SC to FINAL_QC_PASSED: " + scId);
        }
        recordTransitionAudit(scId, STAGE_PRODUCTION_COMPLETE, STAGE_FINAL_QC_PASSED, actorId);
    }

    @Override
    @Transactional
    public void advanceToPackingConfirmed(UUID scId, UUID actorId) {
        var existing = repository.findAndLockSummary(scId)
                .orElseThrow(() -> new IllegalStateException("SC completion summary not found: " + scId));
        if (STAGE_PACKING_CONFIRMED.equals(existing.lifecycleStage())) {
            return;
        }
        if (!STAGE_FINAL_QC_PASSED.equals(existing.lifecycleStage())) {
            throw new IllegalStateException(
                    "SC must be in FINAL_QC_PASSED before Packing confirmation, current: " + existing.lifecycleStage());
        }
        boolean updated = repository.updateSummary(
                scId,
                STAGE_PACKING_CONFIRMED,
                existing.totalSets(),
                existing.completedSets(),
                existing.pendingSets(),
                existing.productionCompletedAt(),
                existing.version());
        if (!updated) {
            throw new IllegalStateException("Concurrent modification advancing SC to PACKING_CONFIRMED: " + scId);
        }
        recordTransitionAudit(scId, STAGE_FINAL_QC_PASSED, STAGE_PACKING_CONFIRMED, actorId);
    }

    @Override
    @Transactional
    public void advanceToDispatchPending(UUID scId, UUID actorId) {
        var existing = repository.findAndLockSummary(scId)
                .orElseThrow(() -> new IllegalStateException("SC completion summary not found: " + scId));
        if (STAGE_DISPATCH_PENDING.equals(existing.lifecycleStage())
                || STAGE_DISPATCH_CONFIRMED.equals(existing.lifecycleStage())) {
            return;
        }
        if (!STAGE_PACKING_CONFIRMED.equals(existing.lifecycleStage())) {
            throw new IllegalStateException(
                    "SC must be in PACKING_CONFIRMED before Dispatch Pending, current: " + existing.lifecycleStage());
        }
        boolean updated = repository.updateSummary(
                scId, STAGE_DISPATCH_PENDING, existing.totalSets(), existing.completedSets(),
                existing.pendingSets(), existing.productionCompletedAt(), existing.version());
        if (!updated) {
            throw new IllegalStateException("Concurrent modification advancing SC to DISPATCH_PENDING: " + scId);
        }
        recordTransitionAudit(scId, STAGE_PACKING_CONFIRMED, STAGE_DISPATCH_PENDING, actorId);
    }

    @Override
    @Transactional
    public void advanceToDispatchConfirmed(UUID scId, UUID actorId) {
        var existing = repository.findAndLockSummary(scId)
                .orElseThrow(() -> new IllegalStateException("SC completion summary not found: " + scId));
        if (STAGE_DISPATCH_CONFIRMED.equals(existing.lifecycleStage())) {
            return;
        }
        if (!STAGE_DISPATCH_PENDING.equals(existing.lifecycleStage())
                && !STAGE_PACKING_CONFIRMED.equals(existing.lifecycleStage())) {
            throw new IllegalStateException(
                    "SC must be in PACKING_CONFIRMED or DISPATCH_PENDING before Dispatch Confirmed, current: "
                            + existing.lifecycleStage());
        }
        String fromStage = existing.lifecycleStage();
        boolean updated = repository.updateSummary(
                scId, STAGE_DISPATCH_CONFIRMED, existing.totalSets(), existing.completedSets(),
                existing.pendingSets(), existing.productionCompletedAt(), existing.version());
        if (!updated) {
            throw new IllegalStateException("Concurrent modification advancing SC to DISPATCH_CONFIRMED: " + scId);
        }
        recordTransitionAudit(scId, fromStage, STAGE_DISPATCH_CONFIRMED, actorId);
    }

    @Override
    @Transactional
    public void advanceToDelivered(UUID scId, UUID actorId) {
        var existing = repository.findAndLockSummary(scId)
                .orElseThrow(() -> new IllegalStateException("SC completion summary not found: " + scId));
        if (STAGE_DELIVERED.equals(existing.lifecycleStage())) {
            return;
        }
        if (!STAGE_DISPATCH_CONFIRMED.equals(existing.lifecycleStage())) {
            throw new IllegalStateException(
                    "SC must be in DISPATCH_CONFIRMED before Delivery completion, current: "
                            + existing.lifecycleStage());
        }
        boolean updated = repository.updateSummary(
                scId, STAGE_DELIVERED, existing.totalSets(), existing.completedSets(),
                existing.pendingSets(), existing.productionCompletedAt(), existing.version());
        if (!updated) {
            throw new IllegalStateException("Concurrent modification advancing SC to DELIVERED: " + scId);
        }
        recordTransitionAudit(scId, STAGE_DISPATCH_CONFIRMED, STAGE_DELIVERED, actorId);
    }

    private void recordTransitionAudit(UUID scId, String fromStage, String toStage, UUID actorId) {
        if (auditService == null) {
            return;
        }
        auditService.record(
                new AuditEvent(
                        AuditAction.STATUS_CHANGE,
                        "SC_COMPLETION_LIFECYCLE",
                        scId.toString(),
                        scId,
                        Map.of("lifecycleStage", fromStage),
                        Map.of("lifecycleStage", toStage),
                        "SC lifecycle recalculated"),
                actorId,
                null);
    }

    public record ScCompletionResult(
            UUID scId,
            String lifecycleStage,
            int totalSets,
            int completedSets,
            int pendingSets,
            Instant productionCompletedAt
    ) {}
}
