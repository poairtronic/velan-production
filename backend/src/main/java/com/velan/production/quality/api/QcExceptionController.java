package com.velan.production.quality.api;

import com.velan.production.integration.api.EcrAttentionQueryPort;
import com.velan.production.quality.api.domain.PmDispositionType;
import com.velan.production.quality.api.domain.QcExceptionStatus;
import com.velan.production.quality.internal.application.QcExceptionService;
import com.velan.production.quality.internal.application.S6AttentionWorkflowService;
import com.velan.production.quality.internal.domain.QcExceptionRepository;
import com.velan.production.shared.persistence.PageQuery;
import com.velan.production.shared.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/qc/exceptions")
@Tag(name = "QC Exceptions", description = "Quarantined QC failures and PM disposition decisions (Phase 28)")
public class QcExceptionController {

    private final QcExceptionService service;
    private final EcrAttentionQueryPort ecrAttentionQueryPort;
    @Autowired(required = false)
    private S6AttentionWorkflowService attentionWorkflow;

    @Autowired
    public QcExceptionController(
            QcExceptionService service,
            ObjectProvider<EcrAttentionQueryPort> ecrAttentionQueryProvider) {
        this(service, ecrAttentionQueryProvider != null ? ecrAttentionQueryProvider.getIfAvailable() : null);
    }

    public QcExceptionController(QcExceptionService service) {
        this(service, (EcrAttentionQueryPort) null);
    }

    public QcExceptionController(QcExceptionService service, EcrAttentionQueryPort ecrAttentionQueryPort) {
        this.service = service;
        this.ecrAttentionQueryPort = ecrAttentionQueryPort;
    }

    public record DispositionRequest(
            @NotNull PmDispositionType disposition,
            @NotBlank String reason,
            Long expectedVersion) {
    }

    @GetMapping
    @PreAuthorize("@permissions.has('QC_DISPOSITION_DECIDE') or @permissions.has('PLANNING_MANAGE')")
    @Operation(summary = "List quarantined QC exceptions with filters and paging")
    public List<QcExceptionRepository.QuarantinedPieceItem> list(
            @RequestParam(value = "scId", required = false) UUID scId,
            @RequestParam(value = "scProductId", required = false) UUID scProductId,
            @RequestParam(value = "snapshotStepId", required = false) UUID snapshotStepId,
            @RequestParam(value = "status", required = false) QcExceptionStatus status,
            @RequestParam(value = "page", defaultValue = "0") int page,
            @RequestParam(value = "size", defaultValue = "50") int size) {
        return service.listQuarantined(scId, scProductId, snapshotStepId, status, page, size);
    }

    @GetMapping("/ecr-attention")
    @PreAuthorize("@permissions.has('INTEGRATION_STATUS_VIEW')")
    @Operation(summary = "List executed QC exceptions requiring ECR attention (MISSING_PO, DEAD_LETTER, AMBIGUOUS_TIMEOUT)")
    public PageQuery.PageResult<EcrAttentionQueryPort.EcrAttentionItem> ecrAttention(
            @RequestParam(value = "page", defaultValue = "0") int page,
            @RequestParam(value = "size", defaultValue = "50") int size) {
        if (ecrAttentionQueryPort == null) {
            throw new IllegalStateException("EcrAttentionQueryPort is not available");
        }
        return ecrAttentionQueryPort.findAttentionItems(page, size);
    }

    @GetMapping("/{exceptionId}")
    @PreAuthorize("@permissions.has('QC_DISPOSITION_DECIDE') or @permissions.has('PLANNING_MANAGE')")
    @Operation(summary = "Get QC exception detail with current disposition")
    public QcExceptionRecord detail(@PathVariable UUID exceptionId) {
        return service.getDetail(exceptionId);
    }

    @GetMapping("/attention")
    @PreAuthorize("@permissions.has('QC_DISPOSITION_DECIDE') or @permissions.has('PLANNING_MANAGE')")
    @Operation(summary = "List OPEN failed QC Attention items with operator/QC values and fail description")
    public List<AttentionItemResponse> attentionList(
            @RequestParam(value = "status", required = false) QcExceptionStatus status,
            @RequestParam(value = "page", defaultValue = "0") int page,
            @RequestParam(value = "size", defaultValue = "100") int size) {
        return attentionWorkflow.listAttention(status, page, size);
    }

    @GetMapping("/attention-options")
    @PreAuthorize("@permissions.has('QC_DISPOSITION_DECIDE') or @permissions.has('PLANNING_MANAGE')")
    @Operation(summary = "List earlier operations (for Return) and active operations (for Extra Operation)")
    public java.util.Map<String, Object> attentionOptions(
            @RequestParam(value = "scProductId", required = false) UUID scProductId,
            @RequestParam(value = "snapshotStepId", required = false) UUID snapshotStepId) {
        return attentionWorkflow.getAttentionOptions(scProductId, snapshotStepId);
    }

    @PostMapping("/decide-and-execute")
    @PreAuthorize("@permissions.has('QC_DISPOSITION_DECIDE')")
    @Operation(summary = "One-click bulk decide and execute for selected Attention items of one SC + product + operation")
    public java.util.Map<String, Object> decideAndExecute(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody DecideAndExecuteRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        return attentionWorkflow.decideAndExecuteBulk(request, idempotencyKey, actor);
    }

    @PostMapping("/{exceptionId}/disposition")
    @PreAuthorize("@permissions.has('QC_DISPOSITION_DECIDE')")
    @Operation(
            summary = "Record or update PM disposition on an OPEN or DECIDED QC exception (idempotent)",
            description = "Records CONTINUE, EXTRA_PROCESS, RETURN, or REJECT_AND_RESTART without executing rework/scrap. Requires Idempotency-Key and reason > 10 characters. Rejects with 409 once EXECUTED or on version mismatch.")
    public DecideQcExceptionResponse decide(
            @PathVariable UUID exceptionId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody DispositionRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        return service.decide(
                new DecideQcExceptionCommand(exceptionId, request.disposition(), request.reason(), request.expectedVersion()),
                idempotencyKey,
                actor);
    }
}
