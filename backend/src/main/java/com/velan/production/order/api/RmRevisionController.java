package com.velan.production.order.api;

import com.velan.production.order.internal.application.RmRevisionQueryService;
import com.velan.production.shared.persistence.PageQuery;
import com.velan.production.shared.security.AuthenticatedUser;
import jakarta.validation.Valid;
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
@RequestMapping("/api/v1/size-cards/{scId}/rm-revisions")
public class RmRevisionController {

    private final RmRevisionQueryService service;

    public RmRevisionController(RmRevisionQueryService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize("@permissions.has('INTEGRATION_STATUS_VIEW')")
    public PageQuery.PageResult<RmRevisionSummaryResponse> list(
            @PathVariable UUID scId,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return service.list(scId, page, size);
    }

    @GetMapping("/{revisionId}")
    @PreAuthorize("@permissions.has('INTEGRATION_STATUS_VIEW')")
    public RmRevisionDetailResponse detail(
            @PathVariable UUID scId,
            @PathVariable UUID revisionId) {
        return service.getDetail(scId, revisionId);
    }

    @PostMapping("/{revisionId}/acknowledge")
    @PreAuthorize("@permissions.has('SC_RM_IMPORT')")
    public RmRevisionDetailResponse acknowledge(
            @PathVariable UUID scId,
            @PathVariable UUID revisionId,
            @Valid @RequestBody RmRevisionActionRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        return service.acknowledge(scId, revisionId, request.note(), actor);
    }

    @PostMapping("/{revisionId}/dismiss")
    @PreAuthorize("@permissions.has('SC_RM_IMPORT')")
    public RmRevisionDetailResponse dismiss(
            @PathVariable UUID scId,
            @PathVariable UUID revisionId,
            @Valid @RequestBody RmRevisionActionRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        return service.dismiss(scId, revisionId, request.note(), actor);
    }
}
