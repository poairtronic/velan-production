package com.velan.production.quality.internal.application;

import com.velan.production.execution.api.ScLifecyclePort;
import com.velan.production.quality.internal.application.FinalQcRepository.FinalQcInspectionRow;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Phase 36.5 SC-level Final QC Completion Integration.
 */
@Service
public class FinalQcService {

    public static final String DECISION_PASSED = "PASSED";
    public static final String DECISION_FAILED = "FAILED";

    private final FinalQcRepository repository;
    private final ScLifecyclePort scLifecyclePort;
    private final AuditService auditService;

    public FinalQcService(
            FinalQcRepository repository,
            ScLifecyclePort scLifecyclePort,
            AuditService auditService) {
        this.repository = repository;
        this.scLifecyclePort = scLifecyclePort;
        this.auditService = auditService;
    }

    @Transactional
    public FinalQcResult submitFinalQc(UUID scId, UUID inspectorId, String decision, String notes) {
        if (!DECISION_PASSED.equals(decision) && !DECISION_FAILED.equals(decision)) {
            throw new IllegalArgumentException("decision must be PASSED or FAILED");
        }
        String stage = scLifecyclePort.findLifecycleStage(scId)
                .orElseThrow(() -> new IllegalStateException("SC completion summary not found: " + scId));

        if (!"PRODUCTION_COMPLETE".equals(stage)) {
            throw new IllegalStateException("Final QC requires SC to be in PRODUCTION_COMPLETE, current: " + stage);
        }
        if (repository.hasPassedFinalQc(scId)) {
            throw new IllegalStateException("Final QC has already been approved for SC: " + scId);
        }

        Instant now = Instant.now();
        UUID inspectionId = repository.insertInspection(scId, inspectorId, decision, notes, now);

        if (DECISION_PASSED.equals(decision)) {
            scLifecyclePort.advanceToFinalQcPassed(scId, inspectorId);
        }

        if (auditService != null) {
            auditService.record(
                    new AuditEvent(
                            AuditAction.STATUS_CHANGE,
                            "SC_FINAL_QC",
                            inspectionId.toString(),
                            scId,
                            Map.of("lifecycleStage", stage),
                            Map.of("decision", decision, "lifecycleStage", DECISION_PASSED.equals(decision) ? "FINAL_QC_PASSED" : stage),
                            notes != null ? notes : "SC Final QC " + decision),
                    inspectorId,
                    null);
        }

        return new FinalQcResult(
                inspectionId,
                scId,
                decision,
                DECISION_PASSED.equals(decision) ? "FINAL_QC_PASSED" : stage,
                now
        );
    }

    @Transactional(readOnly = true)
    public List<FinalQcInspectionRow> getHistory(UUID scId) {
        return repository.findHistoryByScId(scId);
    }

    public record FinalQcResult(
            UUID inspectionId,
            UUID scId,
            String decision,
            String lifecycleStage,
            Instant inspectedAt
    ) {}
}
