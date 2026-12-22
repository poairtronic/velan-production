package com.velan.production.execution.internal.api;

import com.velan.production.execution.internal.application.WaitingQueueService;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Tag(name = "Execution - Waiting Queue", description = "Phase 52.3 calculated waiting queue and scheduling to PENDING")
@RestController
@RequestMapping("/api/v1/pm/waiting-queue")
public class WaitingQueueController {

    private final WaitingQueueService waitingQueueService;

    public WaitingQueueController(WaitingQueueService waitingQueueService) {
        this.waitingQueueService = waitingQueueService;
    }

    @Operation(summary = "List grouped, paged waiting queue items")
    @GetMapping
    @PreAuthorize("@permissions.has('OPERATION_CONTROL_MANAGE')")
    public WaitingQueueService.WaitingQueuePageResponse listWaitingQueue(
            @RequestParam(required = false) UUID operationFamilyId,
            @RequestParam(required = false) UUID operationId,
            @RequestParam(required = false) UUID productId,
            @RequestParam(required = false) String scNumber,
            @RequestParam(required = false) String poNumber,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        return waitingQueueService.listWaitingQueue(
                operationFamilyId, operationId, productId, scNumber, poNumber, page, size);
    }

    @Operation(summary = "Schedule selected waiting piece operations to PENDING")
    @PostMapping("/schedule")
    @PreAuthorize("@permissions.has('OPERATION_CONTROL_MANAGE')")
    public Map<String, Integer> scheduleToPending(
            @RequestBody ScheduleRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        if (request == null) {
            throw new ValidationException("Request body is required");
        }
        int scheduled = waitingQueueService.scheduleToPending(
                request.pieceOperationIds(),
                request.machineId(),
                request.operatorId(),
                actor != null ? actor.userId() : null);
        return Map.of("scheduledCount", scheduled);
    }

    @Operation(summary = "List active products for waiting queue filter")
    @GetMapping("/products")
    @PreAuthorize("@permissions.has('OPERATION_CONTROL_MANAGE')")
    public List<WaitingQueueService.EligibleUserItem> listProducts() {
        return waitingQueueService.listProducts();
    }

    @Operation(summary = "List eligible active users for a section and operation kind")
    @GetMapping("/eligible-users")
    @PreAuthorize("@permissions.has('OPERATION_CONTROL_MANAGE')")
    public List<WaitingQueueService.EligibleUserItem> listEligibleUsers(
            @RequestParam UUID sectionId,
            @RequestParam(required = false) String operationKind) {
        return waitingQueueService.listEligibleUsers(sectionId, operationKind);
    }

    @Operation(summary = "Schedule split-quantity allocations to daily priorities")
    @PostMapping("/schedule-allocations")
    @PreAuthorize("@permissions.has('OPERATION_CONTROL_MANAGE')")
    public WaitingQueueService.ScheduleAllocationsResponse scheduleAllocations(
            @RequestBody ScheduleAllocationsRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        if (request == null || request.allocations() == null || request.allocations().isEmpty()) {
            throw new ValidationException("allocations are required");
        }
        return waitingQueueService.scheduleAllocations(
                request.allocations(),
                actor != null ? actor.userId() : null);
    }

    public record ScheduleRequest(List<UUID> pieceOperationIds, UUID machineId, UUID operatorId) {
    }

    public record ScheduleAllocationsRequest(List<WaitingQueueService.AllocationItem> allocations) {
    }
}
