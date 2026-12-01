package com.velan.production.integration.api;

import com.velan.production.shared.persistence.PageQuery;
import com.velan.production.shared.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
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

@Tag(name = "Integration - ECR Outbox", description = "Admin and PM visibility into ECR exception outbox, plus Admin retry and resolve")
@RestController
@RequestMapping("/api/v1/admin/integrations/ecr")
public class EcrOutboxAdminController {

    private final EcrOutboxAdminFacade facade;

    public EcrOutboxAdminController(EcrOutboxAdminFacade facade) {
        this.facade = facade;
    }

    @Operation(summary = "Get ECR sender mode, schedule, queue counts, attention count, and oldest pending age")
    @GetMapping("/status")
    @PreAuthorize("@permissions.has('INTEGRATION_STATUS_VIEW')")
    public EcrStatusResponse getStatus() {
        return facade.getStatus();
    }

    @Operation(summary = "List paged ECR outbox events newest first without payloads (Admin and PM)")
    @GetMapping("/outbox")
    @PreAuthorize("@permissions.has('INTEGRATION_STATUS_VIEW')")
    public PageQuery.PageResult<EcrOutboxEventResponse> listOutbox(
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String aggregateId,
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to,
            @RequestParam(required = false) String reportNumber) {
        return facade.listOutbox(page, size, status, aggregateId, from, to, reportNumber);
    }

    @Operation(summary = "Get full ECR outbox event detail including stored JSON payload (Admin only)")
    @GetMapping("/outbox/{id}")
    @PreAuthorize("@permissions.has('INTEGRATION_SYNC_MANAGE')")
    public EcrOutboxDetailResponse getOutboxDetail(@PathVariable UUID id) {
        return facade.getOutboxDetail(id);
    }

    @Operation(summary = "Manually redrive a DEAD_LETTER or AMBIGUOUS_TIMEOUT ECR outbox event (Admin only)")
    @PostMapping("/outbox/{id}/retry")
    @PreAuthorize("@permissions.has('INTEGRATION_SYNC_MANAGE')")
    public EcrOutboxDetailResponse retryOutboxEvent(
            @PathVariable UUID id,
            @AuthenticationPrincipal AuthenticatedUser actor,
            @RequestBody(required = false) EcrRetryRequest request) {
        UUID actorId = actor != null ? actor.userId() : null;
        String actorRole = actor != null && !actor.roles().isEmpty() ? actor.roles().getFirst() : null;
        return facade.retryOutboxEvent(id, actorId, actorRole, request);
    }

    @Operation(summary = "Manually resolve a DEAD_LETTER or AMBIGUOUS_TIMEOUT ECR outbox event with a verified ECR reportNumber (Admin only)")
    @PostMapping("/outbox/{id}/resolve")
    @PreAuthorize("@permissions.has('INTEGRATION_SYNC_MANAGE')")
    public EcrOutboxDetailResponse resolveOutboxEvent(
            @PathVariable UUID id,
            @AuthenticationPrincipal AuthenticatedUser actor,
            @RequestBody(required = false) EcrResolveRequest request) {
        UUID actorId = actor != null ? actor.userId() : null;
        String actorRole = actor != null && !actor.roles().isEmpty() ? actor.roles().getFirst() : null;
        return facade.resolveOutboxEvent(id, actorId, actorRole, request);
    }
}
