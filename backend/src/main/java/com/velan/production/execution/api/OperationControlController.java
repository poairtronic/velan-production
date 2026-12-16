package com.velan.production.execution.api;

import com.velan.production.execution.api.OperationControlDtos.AddOperationRequest;
import com.velan.production.execution.api.OperationControlDtos.BypassRequest;
import com.velan.production.execution.api.OperationControlDtos.OperationControlResponse;
import com.velan.production.execution.api.OperationControlDtos.ReopenRequest;
import com.velan.production.execution.api.OperationControlDtos.ResequenceRequest;
import com.velan.production.execution.internal.application.OperationAddService;
import com.velan.production.execution.internal.application.OperationBypassService;
import com.velan.production.execution.internal.application.OperationReopenService;
import com.velan.production.execution.internal.application.OperationResequenceService;
import com.velan.production.execution.internal.application.WaitingQueueService;
import com.velan.production.execution.internal.domain.operationcontrol.AddOperationCommand;
import com.velan.production.execution.internal.domain.operationcontrol.BypassCommand;
import com.velan.production.execution.internal.domain.operationcontrol.DynamicParameterLimit;
import com.velan.production.execution.internal.domain.operationcontrol.OperationControlResult;
import com.velan.production.execution.internal.domain.operationcontrol.ReopenCommand;
import com.velan.production.execution.internal.domain.operationcontrol.ResequenceCommand;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "PM Operation Controls", description = "PM controls to bypass, reopen, add, and resequence operations")
public class OperationControlController {

    private final OperationBypassService bypassService;
    private final OperationReopenService reopenService;
    private final OperationAddService addService;
    private final OperationResequenceService resequenceService;
    private final WaitingQueueService waitingQueueService;

    public OperationControlController(
            OperationBypassService bypassService,
            OperationReopenService reopenService,
            OperationAddService addService,
            OperationResequenceService resequenceService) {
        this(bypassService, reopenService, addService, resequenceService, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public OperationControlController(
            OperationBypassService bypassService,
            OperationReopenService reopenService,
            OperationAddService addService,
            OperationResequenceService resequenceService,
            org.springframework.beans.factory.ObjectProvider<WaitingQueueService> waitingQueueServiceProvider) {
        this.bypassService = bypassService;
        this.reopenService = reopenService;
        this.addService = addService;
        this.resequenceService = resequenceService;
        this.waitingQueueService = waitingQueueServiceProvider != null ? waitingQueueServiceProvider.getIfAvailable() : null;
    }

    @PostMapping("/operations/bypass")
    @PreAuthorize("@permissions.has('OPERATION_CONTROL')")
    @Operation(summary = "Bypass PENDING/READY IN_HOUSE or VENDOR operations with mandatory reason")
    public OperationControlResponse bypass(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody(required = false) BypassRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        if (request == null) {
            throw new BusinessRuleException("Request body is required");
        }
        BypassCommand command = new BypassCommand(
                request.pieceIds(),
                request.scProductId(),
                request.snapshotStepId(),
                request.reason());
        return executeMappingValidation(() -> bypassService.execute(command, idempotencyKey, actor));
    }

    @PostMapping("/operations/reopen")
    @PreAuthorize("@permissions.has('OPERATION_CONTROL')")
    @Operation(summary = "Reopen latest PASSED/CONCESSION_ACCEPTED/BYPASSED operation with mandatory reason")
    public OperationControlResponse reopen(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody(required = false) ReopenRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        if (request == null) {
            throw new BusinessRuleException("Request body is required");
        }
        ReopenCommand command = new ReopenCommand(
                request.pieceIds(),
                request.scProductId(),
                request.snapshotStepId(),
                request.reason());
        return executeMappingValidation(() -> reopenService.execute(command, idempotencyKey, actor));
    }

    @PostMapping("/operations/add")
    @PreAuthorize("@permissions.has('OPERATION_CONTROL')")
    @Operation(summary = "Add an IN_HOUSE or QC operation per piece or product line with mandatory reason")
    public OperationControlResponse add(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody(required = false) AddOperationRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        if (request == null) {
            throw new BusinessRuleException("Request body is required");
        }
        List<DynamicParameterLimit> limits = request.dynamicParameters() == null
                ? List.of()
                : request.dynamicParameters().stream()
                        .map(d -> new DynamicParameterLimit(
                                d.parameterId(), d.minValue(), d.maxValue(), d.targetValue()))
                        .toList();
        AddOperationCommand command = new AddOperationCommand(
                request.pieceIds(),
                request.scProductId(),
                request.insertPosition() == null ? 0 : request.insertPosition(),
                request.masterOperationId(),
                limits,
                request.reason());
        return executeMappingValidation(() -> addService.execute(command, idempotencyKey, actor));
    }

    @PutMapping("/sc-products/{scProductId}/operation-sequence")
    @PreAuthorize("@permissions.has('OPERATION_CONTROL')")
    @Operation(summary = "Resequence unstarted PENDING product-level operations with mandatory reason")
    public OperationControlResponse resequence(
            @PathVariable UUID scProductId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody(required = false) ResequenceRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        if (request == null) {
            throw new BusinessRuleException("Request body is required");
        }
        ResequenceCommand command = new ResequenceCommand(
                scProductId,
                request.orderedStepIds(),
                request.reason());
        return executeMappingValidation(() -> resequenceService.execute(command, idempotencyKey, actor));
    }

    @PostMapping("/pm/waiting-queue/unschedule")
    @PreAuthorize("@permissions.has('PLANNING_MANAGE') or @permissions.has('OPERATION_CONTROL_MANAGE')")
    @Operation(summary = "Unschedule scheduled piece operations back to the waiting hall")
    public java.util.Map<String, Object> unschedule(
            @RequestBody UnscheduleRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        if (waitingQueueService == null) {
            throw new IllegalStateException("WaitingQueueService is not available");
        }
        int count = waitingQueueService.unschedule(request.pieceOperationIds(), request.reason(), actor.userId());
        return java.util.Map.of("unscheduledCount", count);
    }

    @PostMapping("/pm/waiting-queue/reassign")
    @PreAuthorize("@permissions.has('PLANNING_MANAGE') or @permissions.has('OPERATION_CONTROL_MANAGE')")
    @Operation(summary = "Reassign scheduled piece operations to a new operator/machine")
    public java.util.Map<String, Object> reassign(
            @RequestBody ReassignRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        if (waitingQueueService == null) {
            throw new IllegalStateException("WaitingQueueService is not available");
        }
        int count = waitingQueueService.reassign(
                request.pieceOperationIds(), request.operatorId(), request.machineId(), request.reason(), actor.userId());
        return java.util.Map.of("reassignedCount", count);
    }

    public record UnscheduleRequest(List<UUID> pieceOperationIds, String reason) {}

    public record ReassignRequest(List<UUID> pieceOperationIds, UUID operatorId, UUID machineId, String reason) {}

    private static OperationControlResponse executeMappingValidation(
            java.util.function.Supplier<OperationControlResult> action) {
        try {
            return OperationControlResponse.from(action.get());
        } catch (ValidationException ex) {
            throw new BusinessRuleException(ex.getMessage());
        }
    }
}
