package com.velan.production.execution.api;

import com.velan.production.execution.internal.application.DeliveryRepository.DeliveryItemRow;
import com.velan.production.execution.internal.application.DeliveryRepository.DeliveryRecordRow;
import com.velan.production.execution.internal.application.DeliveryService;
import com.velan.production.execution.internal.application.DeliveryService.DeliveryItemSpec;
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
@RequestMapping("/api/v1/delivery")
public class DeliveryController {

    private final DeliveryService service;
    private final PermissionService permissionService;

    public DeliveryController(DeliveryService service, PermissionService permissionService) {
        this.service = service;
        this.permissionService = permissionService;
    }

    @PostMapping("/sc/{scId}")
    public ResponseEntity<UUID> createDelivery(
            @PathVariable UUID scId,
            @RequestBody CreateDeliveryRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        if (!permissionService.has("PLANNING_MANAGE")) {
            throw new AccessDeniedException("Missing permission: PLANNING_MANAGE");
        }
        return ResponseEntity.ok(service.createDelivery(
                scId,
                request.deliveryNumber(),
                request.receiverName(),
                request.receivedAt(),
                request.deliveryReference(),
                request.remarks(),
                request.items(),
                actor.userId()));
    }

    @PostMapping("/{deliveryId}/confirm")
    public ResponseEntity<DeliveryRecordRow> confirmDelivery(
            @PathVariable UUID deliveryId,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        if (!permissionService.has("PLANNING_MANAGE")) {
            throw new AccessDeniedException("Missing permission: PLANNING_MANAGE");
        }
        return ResponseEntity.ok(service.confirmDelivery(deliveryId, actor.userId()));
    }

    @PostMapping("/{deliveryId}/cancel")
    public ResponseEntity<Void> cancelDraftDelivery(
            @PathVariable UUID deliveryId,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        if (!permissionService.has("PLANNING_MANAGE")) {
            throw new AccessDeniedException("Missing permission: PLANNING_MANAGE");
        }
        service.cancelDraftDelivery(deliveryId, actor.userId());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/sc/{scId}")
    public ResponseEntity<List<DeliveryRecordRow>> listForSc(@PathVariable UUID scId) {
        if (!permissionService.has("SC_STATUS_VIEW")) {
            throw new AccessDeniedException("Missing permission: SC_STATUS_VIEW");
        }
        return ResponseEntity.ok(service.listForSc(scId));
    }

    @GetMapping("/{deliveryId}/items")
    public ResponseEntity<List<DeliveryItemRow>> getItems(@PathVariable UUID deliveryId) {
        if (!permissionService.has("SC_STATUS_VIEW")) {
            throw new AccessDeniedException("Missing permission: SC_STATUS_VIEW");
        }
        return ResponseEntity.ok(service.getItems(deliveryId));
    }

    public record CreateDeliveryRequest(
            String deliveryNumber,
            String receiverName,
            Instant receivedAt,
            String deliveryReference,
            String remarks,
            List<DeliveryItemSpec> items
    ) {}
}
