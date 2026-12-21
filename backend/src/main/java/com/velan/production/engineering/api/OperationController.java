package com.velan.production.engineering.api;

import com.velan.production.engineering.internal.application.OperationService;
import com.velan.production.engineering.internal.domain.OperationKind;
import com.velan.production.shared.persistence.PageQuery;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Master Data - Operations", description = "Admin-managed reusable manufacturing and QC operations")
@RestController
@RequestMapping("/api/v1/operations")
public class OperationController {

    private final OperationService operationService;

    public OperationController(OperationService operationService) {
        this.operationService = operationService;
    }

    @Operation(summary = "List operations with paging, search, and filters")
    @GetMapping
    @PreAuthorize("@permissions.has('MASTER_DATA_VIEW')")
    public PageQuery.PageResult<OperationResponse> list(
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) Boolean active,
            @RequestParam(required = false) UUID sectionId,
            @RequestParam(required = false) OperationKind kind,
            @RequestParam(required = false) UUID operationFamilyId,
            @RequestParam(required = false) String q) {
        return operationService.list(page, size, sort, active, sectionId, kind, operationFamilyId, q);
    }

    @Operation(summary = "Get operation detail with checklists, parameters, effective parameters, machines, and template usage")
    @GetMapping("/{id}")
    @PreAuthorize("@permissions.has('MASTER_DATA_VIEW')")
    public OperationDetailResponse getById(@PathVariable UUID id) {
        return operationService.getById(id);
    }

    @Operation(summary = "Create an operation")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@permissions.has('MASTER_DATA_MANAGE')")
    public OperationResponse create(@Valid @RequestBody OperationCreateRequest request) {
        return operationService.create(request);
    }

    @Operation(summary = "Update operation name, section, and kind (code is immutable)")
    @PutMapping("/{id}")
    @PreAuthorize("@permissions.has('MASTER_DATA_MANAGE')")
    public OperationResponse update(
            @PathVariable UUID id,
            @Valid @RequestBody OperationUpdateRequest request) {
        return operationService.update(id, request);
    }

    @Operation(summary = "Deactivate or reactivate an operation")
    @PatchMapping("/{id}/status")
    @PreAuthorize("@permissions.has('MASTER_DATA_MANAGE')")
    public OperationResponse updateStatus(
            @PathVariable UUID id,
            @Valid @RequestBody MasterDataStatusRequest request) {
        return operationService.updateStatus(id, Boolean.TRUE.equals(request.active()), request.reason());
    }

    @Operation(summary = "Set or clear target_days for an operation")
    @PatchMapping("/{id}/target-days")
    @PreAuthorize("@permissions.has('MASTER_DATA_MANAGE')")
    public OperationResponse updateTargetDays(
            @PathVariable UUID id,
            @RequestBody TargetDaysRequest request) {
        return operationService.updateTargetDays(id, request != null ? request.targetDays() : null);
    }

    @Operation(summary = "Bulk set or clear target_days for multiple operations")
    @PatchMapping("/target-days/bulk")
    @PreAuthorize("@permissions.has('MASTER_DATA_MANAGE')")
    public java.util.Map<String, Integer> bulkUpdateTargetDays(@RequestBody BulkTargetDaysRequest request) {
        if (request == null) {
            throw new com.velan.production.shared.error.ValidationException("Request body is required");
        }
        int updated = operationService.bulkUpdateTargetDays(request.operationIds(), request.targetDays());
        return java.util.Map.of("updatedCount", updated);
    }

    public record TargetDaysRequest(Integer targetDays) {
    }

    public record BulkTargetDaysRequest(java.util.List<UUID> operationIds, Integer targetDays) {
    }
}
