package com.velan.production.reconciliation.api;

import com.velan.production.reconciliation.internal.application.ReconciliationRepository;
import com.velan.production.reconciliation.internal.application.ReconciliationRepository.DashboardCounts;
import com.velan.production.reconciliation.internal.application.ReconciliationRepository.RunSummary;
import com.velan.production.reconciliation.internal.application.ReconciliationRunService;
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

    @PostMapping("/items/{fingerprint}/acknowledge")
    @PreAuthorize("@permissions.has('RECONCILIATION_MANAGE')")
    @Operation(summary = "Acknowledge a reconciliation item by fingerprint with mandatory note (>= 10 chars)")
    public Map<String, Object> acknowledge(
            @PathVariable String fingerprint,
            @Valid @RequestBody AcknowledgeRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        String trimmed = request.note() == null ? "" : request.note().trim();
        if (trimmed.length() < 10) {
            throw new ValidationException("Acknowledgement note must be at least 10 characters");
        }
        String valueHash = repository.findLatestValueHashForFingerprint(fingerprint)
                .orElseThrow(() -> new NotFoundException("Reconciliation item not found for fingerprint: " + fingerprint));
        UUID actorId = actor != null ? actor.userId() : null;
        Instant now = Instant.now();
        repository.upsertAcknowledgement(fingerprint, valueHash, trimmed, actorId, now);
        auditService.record(
                AuditEvent.of(
                        AuditAction.UPDATE,
                        "reconciliation_acknowledgements",
                        fingerprint,
                        null,
                        null,
                        Map.of("fingerprint", fingerprint, "valueHash", valueHash, "note", trimmed),
                        trimmed),
                actorId,
                actor != null && !actor.roles().isEmpty() ? actor.roles().getFirst() : null);
        return Map.of("fingerprint", fingerprint, "status", "ACKNOWLEDGED");
    }

    @GetMapping("/dashboard-counts")
    @PreAuthorize("@permissions.has('RECONCILIATION_VIEW')")
    @Operation(summary = "Get unacknowledged mismatch counts from the last completed run (Admin and PM only)")
    public DashboardCounts dashboardCounts() {
        return repository.getLastCompletedDashboardCounts();
    }

    public record AcknowledgeRequest(@NotBlank String note) {}
}
