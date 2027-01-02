package com.velan.production.reconciliation.api;

import com.velan.production.reconciliation.internal.application.ReconciliationRepository;
import com.velan.production.reconciliation.internal.application.ReconciliationRepository.DashboardCounts;
import com.velan.production.reconciliation.internal.application.ReconciliationRepository.RunItemRow;
import com.velan.production.reconciliation.internal.application.ReconciliationRepository.RunSummary;
import com.velan.production.reconciliation.internal.application.ReconciliationRunService;
import com.velan.production.reconciliation.internal.domain.ReconciliationResolutionCategory;
import com.velan.production.reconciliation.internal.domain.ReconciliationTriggerType;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.persistence.PageQuery;
import com.velan.production.shared.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/reconciliation")
@Tag(name = "Reconciliation", description = "Cross-system reconciliation runs, items, acknowledgements, and dashboard counts")
public class ReconciliationController {

    private final ReconciliationRunService runService;
    private final ReconciliationRepository repository;
    private final AuditService auditService;

    public ReconciliationController(
            ReconciliationRunService runService,
            ReconciliationRepository repository,
            AuditService auditService) {
        this.runService = runService;
        this.repository = repository;
        this.auditService = auditService;
    }

    @PostMapping("/runs")
    @PreAuthorize("@permissions.has('RECONCILIATION_MANAGE')")
    @Operation(summary = "Start an on-demand reconciliation run (Admin and PM only)")
    public Map<String, Object> startRun(@AuthenticationPrincipal AuthenticatedUser actor) {
        UUID actorId = actor != null ? actor.userId() : null;
        UUID runId = runService.executeRun(ReconciliationTriggerType.MANUAL, actorId, null);
        return Map.of("runId", runId);
    }

    @GetMapping("/runs")
    @PreAuthorize("@permissions.has('RECONCILIATION_VIEW')")
    @Operation(summary = "List paged reconciliation runs newest first (Admin and PM only)")
    public PageQuery.PageResult<RunSummary> listRuns(
            @RequestParam(required = false, defaultValue = "0") int page,
            @RequestParam(required = false, defaultValue = "20") int size) {
        return repository.listRuns(page, size);
    }

    @GetMapping("/runs/{runId}/items")
    @PreAuthorize("@permissions.has('RECONCILIATION_VIEW')")
    @Operation(summary = "List mismatch items for a reconciliation run with acknowledgement state and filters")
    public PageQuery.PageResult<RunItemRow> listRunItems(
            @PathVariable UUID runId,
            @RequestParam(required = false) String severity,
            @RequestParam(required = false) String mismatchType,
            @RequestParam(required = false) String ackStatus,
            @RequestParam(required = false) String search,
            @RequestParam(required = false, defaultValue = "0") int page,
            @RequestParam(required = false, defaultValue = "50") int size) {
        return repository.listRunItems(runId, severity, mismatchType, ackStatus, search, page, size);
    }

    @PostMapping("/items/{fingerprint}/acknowledge")
    @PreAuthorize("@permissions.has('RECONCILIATION_MANAGE')")
    @Operation(summary = "Acknowledge a reconciliation item by fingerprint with category and mandatory note (>= 10 chars)")
    public Map<String, Object> acknowledge(
            @PathVariable String fingerprint,
            @Valid @RequestBody AcknowledgeRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        String trimmed = request.note() == null ? "" : request.note().trim();
        if (trimmed.length() < 10) {
            throw new ValidationException("Acknowledgement note must be at least 10 characters");
        }
        ReconciliationResolutionCategory category = request.resolutionCategory() != null
                ? request.resolutionCategory()
                : ReconciliationResolutionCategory.UNDER_INVESTIGATION;
        String linkedRef = request.linkedReferenceId() != null && !request.linkedReferenceId().isBlank()
                ? request.linkedReferenceId().trim()
                : null;
        if (linkedRef != null && linkedRef.length() > 100) {
            throw new ValidationException("Linked reference ID must be at most 100 characters");
        }
        String valueHash = repository.findLatestValueHashForFingerprint(fingerprint)
                .orElseThrow(() -> new NotFoundException("Reconciliation item not found for fingerprint: " + fingerprint));
        UUID actorId = actor != null ? actor.userId() : null;
        Instant now = Instant.now();
        repository.upsertAcknowledgement(fingerprint, valueHash, category.name(), trimmed, linkedRef, actorId, now);
        Map<String, Object> auditData = new java.util.LinkedHashMap<>();
        auditData.put("fingerprint", fingerprint);
        auditData.put("valueHash", valueHash);
        auditData.put("resolutionCategory", category.name());
        auditData.put("note", trimmed);
        if (linkedRef != null) {
            auditData.put("linkedReferenceId", linkedRef);
        }
        auditService.record(
                AuditEvent.of(
                        AuditAction.UPDATE,
                        "reconciliation_acknowledgements",
                        fingerprint,
                        null,
                        null,
                        auditData,
                        trimmed),
                actorId,
                actor != null && !actor.roles().isEmpty() ? actor.roles().getFirst() : null);
        return Map.of(
                "fingerprint", fingerprint,
                "status", "ACKNOWLEDGED",
                "resolutionCategory", category.name());
    }

    @GetMapping("/dashboard-counts")
    @PreAuthorize("@permissions.has('RECONCILIATION_VIEW')")
    @Operation(summary = "Get unacknowledged mismatch counts from the last completed run (Admin, PM, and Management)")
    public DashboardCounts dashboardCounts() {
        return repository.getLastCompletedDashboardCounts();
    }

    public record AcknowledgeRequest(
            @NotBlank String note,
            ReconciliationResolutionCategory resolutionCategory,
            String linkedReferenceId) {
        public AcknowledgeRequest(String note) {
            this(note, ReconciliationResolutionCategory.UNDER_INVESTIGATION, null);
        }
    }
}
