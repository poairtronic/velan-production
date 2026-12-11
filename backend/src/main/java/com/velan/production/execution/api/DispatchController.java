package com.velan.production.execution.api;

import com.velan.production.execution.internal.application.DispatchRepository.DispatchItemRow;
import com.velan.production.execution.internal.application.DispatchRepository.DispatchRecordRow;
import com.velan.production.execution.internal.application.DispatchService;
import com.velan.production.execution.internal.application.DispatchService.DispatchItemSpec;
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

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
        name = "app.completion.manual-fulfilment-enabled",
        havingValue = "true")
@RestController
@RequestMapping("/api/v1/dispatch")
public class DispatchController {

    private final DispatchService service;
    private final PermissionService permissionService;

    public DispatchController(DispatchService service, PermissionService permissionService) {
        this.service = service;
        this.permissionService = permissionService;
    }

    @PostMapping("/sc/{scId}")
    public ResponseEntity<UUID> createDispatch(
            @PathVariable UUID scId,
            @RequestBody CreateDispatchRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        if (!permissionService.has("PLANNING_MANAGE")) {
            throw new AccessDeniedException("Missing permission: PLANNING_MANAGE");
        }
        return ResponseEntity.ok(service.createDispatch(
                scId,
                request.dispatchNumber(),
                request.transporterName(),
                request.vehicleNumber(),
                request.deliveryAddress(),
                request.dispatchDate(),
                request.referenceDoc(),
                request.items(),
                actor.userId()));
    }

    @PostMapping("/{dispatchId}/confirm")
    public ResponseEntity<DispatchRecordRow> confirmDispatch(
            @PathVariable UUID dispatchId,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        if (!permissionService.has("PLANNING_MANAGE")) {
            throw new AccessDeniedException("Missing permission: PLANNING_MANAGE");
        }
        return ResponseEntity.ok(service.confirmDispatch(dispatchId, actor.userId()));
    }

    @GetMapping("/sc/{scId}")
    public ResponseEntity<List<DispatchRecordRow>> listForSc(@PathVariable UUID scId) {
        if (!permissionService.has("SC_STATUS_VIEW")) {
            throw new AccessDeniedException("Missing permission: SC_STATUS_VIEW");
        }
        return ResponseEntity.ok(service.listForSc(scId));
    }

    @GetMapping("/{dispatchId}/items")
    public ResponseEntity<List<DispatchItemRow>> getItems(@PathVariable UUID dispatchId) {
        if (!permissionService.has("SC_STATUS_VIEW")) {
            throw new AccessDeniedException("Missing permission: SC_STATUS_VIEW");
        }
        return ResponseEntity.ok(service.getItems(dispatchId));
    }

    public record CreateDispatchRequest(
            String dispatchNumber,
            String transporterName,
            String vehicleNumber,
            String deliveryAddress,
            Instant dispatchDate,
            String referenceDoc,
            List<DispatchItemSpec> items
    ) {}
}
