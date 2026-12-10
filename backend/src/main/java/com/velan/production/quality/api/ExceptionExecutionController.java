package com.velan.production.quality.api;

import com.velan.production.quality.api.domain.AwaitingAssignmentReasonCode;
import com.velan.production.quality.api.domain.ExecutionType;
import com.velan.production.quality.internal.application.ExceptionExecutionDispatcherService;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.persistence.PageQuery;
import com.velan.production.shared.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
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
@Tag(name = "QC Exception Execution", description = "Execute EXTRA_PROCESS, RETURN, REJECT_AND_RESTART, and CONTINUE dispositions and read awaiting-assignment items")
public class ExceptionExecutionController {

    private final ExceptionExecutionDispatcherService dispatcher;

    public ExceptionExecutionController(ExceptionExecutionDispatcherService dispatcher) {
        this.dispatcher = dispatcher;
    }

    @PostMapping("/{exceptionId}/execute")
    @PreAuthorize("@permissions.has('QC_DISPOSITION_DECIDE')")
    @Operation(summary = "Execute a decided PM disposition (EXTRA_PROCESS, RETURN, REJECT_AND_RESTART, or CONTINUE)")
    public ExceptionExecutionResult executeSingle(
            @PathVariable UUID exceptionId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody ExecuteExceptionRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        ExceptionExecutionCommand command = toCommand(
                exceptionId,
                request.executionType(),
                request.targetSnapshotStepId(),
                request.extraOperationId(),
                request.instructions(),
                request.expectedVersion(),
                request.dynamicLimits());
        return dispatcher.execute(command, idempotencyKey, actor);
    }

    @PostMapping("/execute")
    @PreAuthorize("@permissions.has('QC_DISPOSITION_DECIDE')")
    @Operation(summary = "Bulk execute 1 to 150 decided PM dispositions of the same type (all-or-nothing)")
    public BulkExecuteExceptionsResponse executeBulk(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody BulkExecuteExceptionsRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        List<ExceptionExecutionCommand> commands = request.exceptions().stream()
                .map(ref -> toCommand(
                        ref.exceptionId(),
                        request.executionType(),
                        request.targetSnapshotStepId(),
                        request.extraOperationId(),
                        request.instructions(),
                        ref.expectedVersion(),
                        request.dynamicLimits()))
                .toList();
        List<ExceptionExecutionResult> results = dispatcher.executeBulk(commands, idempotencyKey, actor);
        return new BulkExecuteExceptionsResponse(results.size(), request.executionType(), results);
    }

    @GetMapping("/awaiting-assignment")
    @PreAuthorize("@permissions.has('PLANNING_VIEW') or @permissions.has('PLANNING_MANAGE')")
    @Operation(summary = "List READY operations created by EXTRA_PROCESS or RETURN execution awaiting Daily Priority assignment")
    public PageQuery.PageResult<AwaitingAssignmentItemResponse> awaitingAssignment(
            @RequestParam(value = "scId", required = false) UUID scId,
            @RequestParam(value = "scProductId", required = false) UUID scProductId,
            @RequestParam(value = "reasonCode", required = false) AwaitingAssignmentReasonCode reasonCode,
            @RequestParam(value = "page", defaultValue = "0") int page,
            @RequestParam(value = "size", defaultValue = "50") int size) {
        return dispatcher.listAwaitingAssignment(scId, scProductId, reasonCode, page, size);
    }

    @GetMapping("/awaiting-replacement-release")
    @PreAuthorize("@permissions.has('PLANNING_VIEW') or @permissions.has('PLANNING_MANAGE')")
    @Operation(summary = "List replacement pieces in AWAITING_REPLACEMENT_RELEASE created by REJECT_AND_RESTART")
    public PageQuery.PageResult<AwaitingReplacementReleaseItemResponse> awaitingReplacementRelease(
            @RequestParam(value = "scId", required = false) UUID scId,
            @RequestParam(value = "scProductId", required = false) UUID scProductId,
            @RequestParam(value = "page", defaultValue = "0") int page,
            @RequestParam(value = "size", defaultValue = "50") int size) {
        return dispatcher.listAwaitingReplacementRelease(scId, scProductId, page, size);
    }

    private static ExceptionExecutionCommand toCommand(
            UUID exceptionId,
            ExecutionType executionType,
            UUID targetSnapshotStepId,
            UUID extraOperationId,
            String instructions,
            Long expectedVersion,
            List<DynamicLimitInput> dynamicLimits) {
        try {
            return new ExceptionExecutionCommand(
                    exceptionId,
                    executionType,
                    targetSnapshotStepId,
                    extraOperationId,
                    instructions,
                    expectedVersion,
                    dynamicLimits);
        } catch (IllegalArgumentException ex) {
            throw new ValidationException(ex.getMessage());
        }
    }
}
