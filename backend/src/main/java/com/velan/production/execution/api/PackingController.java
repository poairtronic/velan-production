package com.velan.production.execution.api;

import com.velan.production.execution.internal.application.PackingRepository.PackingItemRow;
import com.velan.production.execution.internal.application.PackingRepository.PackingRecordRow;
import com.velan.production.execution.internal.application.PackingService;
import com.velan.production.execution.internal.application.PackingService.PackingItemSpec;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
        name = "app.completion.manual-fulfilment-enabled",
        havingValue = "true")
@RestController
@RequestMapping("/api/v1/packing")
public class PackingController {

    private final PackingService service;
    private final PermissionService permissionService;

    public PackingController(PackingService service, PermissionService permissionService) {
        this.service = service;
        this.permissionService = permissionService;
    }

    @PostMapping("/sc/{scId}")
    public ResponseEntity<UUID> createPacking(
            @PathVariable UUID scId,
            @RequestBody CreatePackingRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        if (!permissionService.has("PLANNING_MANAGE")) {
            throw new AccessDeniedException("Missing permission: PLANNING_MANAGE");
        }
        return ResponseEntity.ok(service.createPacking(scId, request.packingNumber(), request.items(), actor.userId()));
    }

    @PostMapping("/{packingId}/confirm")
    public ResponseEntity<PackingRecordRow> confirmPacking(
            @PathVariable UUID packingId,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        if (!permissionService.has("PLANNING_MANAGE")) {
            throw new AccessDeniedException("Missing permission: PLANNING_MANAGE");
        }
        return ResponseEntity.ok(service.confirmPacking(packingId, actor.userId()));
    }

    @GetMapping("/sc/{scId}")
    public ResponseEntity<List<PackingRecordRow>> listForSc(@PathVariable UUID scId) {
        if (!permissionService.has("SC_STATUS_VIEW")) {
            throw new AccessDeniedException("Missing permission: SC_STATUS_VIEW");
        }
        return ResponseEntity.ok(service.listForSc(scId));
    }

    @GetMapping("/{packingId}/items")
    public ResponseEntity<List<PackingItemRow>> getItems(@PathVariable UUID packingId) {
        if (!permissionService.has("SC_STATUS_VIEW")) {
            throw new AccessDeniedException("Missing permission: SC_STATUS_VIEW");
        }
        return ResponseEntity.ok(service.getItems(packingId));
    }

    public record CreatePackingRequest(String packingNumber, List<PackingItemSpec> items) {}
}
