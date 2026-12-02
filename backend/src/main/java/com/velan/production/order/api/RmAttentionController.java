package com.velan.production.order.api;

import com.velan.production.order.internal.application.RmAttentionService;
import com.velan.production.order.internal.domain.RmAttentionReasonCode;
import com.velan.production.order.internal.domain.RmAttentionSeverity;
import com.velan.production.order.internal.domain.RmAttentionStatus;
import com.velan.production.shared.persistence.PageQuery;
import com.velan.production.shared.security.AuthenticatedUser;
import jakarta.validation.Valid;
import java.time.Instant;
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
@RequestMapping("/api/v1/rm-intake/attention")
public class RmAttentionController {

    private final RmAttentionService service;

    public RmAttentionController(RmAttentionService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize("@permissions.has('INTEGRATION_STATUS_VIEW')")
    public PageQuery.PageResult<RmAttentionSummaryResponse> list(
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) RmAttentionStatus status,
            @RequestParam(required = false) RmAttentionSeverity severity,
            @RequestParam(required = false) RmAttentionReasonCode reasonCode,
            @RequestParam(required = false) String rmScId,
            @RequestParam(required = false) String scNumber,
            @RequestParam(required = false) Instant createdFrom,
            @RequestParam(required = false) Instant createdTo) {
        return service.list(page, size, sort, status, severity, reasonCode, rmScId, scNumber, createdFrom, createdTo);
    }

    @GetMapping("/summary")
    @PreAuthorize("@permissions.has('INTEGRATION_STATUS_VIEW')")
    public RmAttentionQueueSummaryResponse summary() {
        return service.getSummary();
    }

    @GetMapping("/{id}")
    @PreAuthorize("@permissions.has('INTEGRATION_STATUS_VIEW')")
    public RmAttentionDetailResponse detail(@PathVariable UUID id) {
        return service.getDetail(id);
    }

    @PostMapping("/{id}/dismiss")
    @PreAuthorize("@permissions.has('SC_RM_IMPORT')")
    public RmAttentionDetailResponse dismiss(
            @PathVariable UUID id,
            @Valid @RequestBody RmAttentionNoteRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        return service.dismiss(id, request.note(), actor);
    }

    @PostMapping("/{id}/resolve")
    @PreAuthorize("@permissions.has('SC_RM_IMPORT')")
    public RmAttentionDetailResponse resolve(
            @PathVariable UUID id,
            @Valid @RequestBody RmAttentionNoteRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        return service.resolve(id, request.note(), actor);
    }

    @PostMapping("/{id}/re-evaluate")
    @PreAuthorize("@permissions.has('SC_RM_IMPORT')")
    public RmAttentionDetailResponse reEvaluate(
            @PathVariable UUID id,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        return service.reEvaluate(id, actor);
    }
}
