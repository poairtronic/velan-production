package com.velan.production.engineering.api;

import com.velan.production.engineering.internal.application.ProcessTemplateService;
import com.velan.production.engineering.internal.domain.ProcessTemplateStatus;
import com.velan.production.shared.persistence.PageQuery;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Engineering - Process Templates", description = "Reusable sequential process templates and ordered operation steps")
@RestController
@RequestMapping("/api/v1/process-templates")
public class ProcessTemplateController {

    private final ProcessTemplateService service;

    public ProcessTemplateController(ProcessTemplateService service) {
        this.service = service;
    }

    @Operation(summary = "List process templates with paging, filters, usage count, step count, and needs-attention flag")
    @GetMapping
    @PreAuthorize("@permissions.has('TEMPLATE_VIEW')")
    public PageQuery.PageResult<ProcessTemplateResponse> list(
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) ProcessTemplateStatus status,
            @RequestParam(required = false) Boolean active,
            @RequestParam(required = false) Boolean needsAttention,
            @RequestParam(required = false) String q) {
        return service.list(page, size, sort, status, active, needsAttention, q);
    }

    @Operation(summary = "Get process template detail with ordered steps and operation metadata")
    @GetMapping("/{id}")
    @PreAuthorize("@permissions.has('TEMPLATE_VIEW')")
    public ProcessTemplateDetailResponse getById(@PathVariable UUID id) {
        return service.getById(id);
    }

    @Operation(summary = "Create a process template in DRAFT status")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@permissions.has('TEMPLATE_MANAGE')")
    public ProcessTemplateDetailResponse create(@Valid @RequestBody ProcessTemplateCreateRequest request) {
        return service.create(request);
    }

    @Operation(summary = "Update template name/description and optionally replace the full ordered step list")
    @PutMapping("/{id}")
    @PreAuthorize("@permissions.has('TEMPLATE_MANAGE')")
    public ProcessTemplateDetailResponse update(
            @PathVariable UUID id,
            @Valid @RequestBody ProcessTemplateUpdateRequest request) {
        return service.update(id, request);
    }

    @Operation(summary = "Activate a DRAFT process template (requires >= 1 step and all operations active)")
    @PostMapping("/{id}/activate")
    @PreAuthorize("@permissions.has('TEMPLATE_MANAGE')")
    public ProcessTemplateDetailResponse activate(
            @PathVariable UUID id,
            @Valid @RequestBody ProcessTemplateVersionRequest request) {
        return service.activate(id, request);
    }

    @Operation(summary = "Deactivate an ACTIVE process template (Admin only)")
    @PostMapping("/{id}/deactivate")
    @PreAuthorize("@permissions.has('TEMPLATE_DEACTIVATE')")
    public ProcessTemplateDetailResponse deactivate(
            @PathVariable UUID id,
            @Valid @RequestBody ProcessTemplateVersionRequest request) {
        return service.deactivate(id, request);
    }

    @Operation(summary = "Reactivate an INACTIVE process template (Admin only; requires >= 1 active operation step)")
    @PostMapping("/{id}/reactivate")
    @PreAuthorize("@permissions.has('TEMPLATE_DEACTIVATE')")
    public ProcessTemplateDetailResponse reactivate(
            @PathVariable UUID id,
            @Valid @RequestBody ProcessTemplateVersionRequest request) {
        return service.reactivate(id, request);
    }

    @Operation(summary = "Clone an existing process template into a new DRAFT template")
    @PostMapping("/{id}/clone")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@permissions.has('TEMPLATE_MANAGE')")
    public ProcessTemplateDetailResponse cloneTemplate(
            @PathVariable UUID id,
            @Valid @RequestBody ProcessTemplateCloneRequest request) {
        return service.cloneTemplate(id, request);
    }

    @Operation(summary = "Check whether a template can start a new Size Card and return blocking reasons if not")
    @GetMapping("/{id}/startability")
    @PreAuthorize("@permissions.has('TEMPLATE_VIEW')")
    public TemplateStartabilityResponse checkStartability(@PathVariable UUID id) {
        return service.checkStartability(id);
    }

    @Operation(summary = "Get paged Size Card products using this template and counts by Size Card status")
    @GetMapping("/{id}/usage")
    @PreAuthorize("@permissions.has('TEMPLATE_VIEW')")
    public TemplateUsageResponse getUsage(
            @PathVariable UUID id,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return service.getUsage(id, page, size);
    }

    @Operation(summary = "Add a step at a given 1-based position (or at the end)")
    @PostMapping("/{id}/steps")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@permissions.has('TEMPLATE_MANAGE')")
    public ProcessTemplateDetailResponse addStep(
            @PathVariable UUID id,
            @Valid @RequestBody ProcessTemplateStepAddRequest request) {
        return service.addStep(id, request);
    }

    @Operation(summary = "Replace the full ordered step list of a template atomically")
    @PutMapping("/{id}/steps")
    @PreAuthorize("@permissions.has('TEMPLATE_MANAGE')")
    public ProcessTemplateDetailResponse replaceSteps(
            @PathVariable UUID id,
            @Valid @RequestBody ProcessTemplateStepsReplaceRequest request) {
        return service.replaceSteps(id, request);
    }

    @Operation(summary = "Atomically reorder all existing steps via a full ordered list of stepIds")
    @PutMapping("/{id}/steps/reorder")
    @PreAuthorize("@permissions.has('TEMPLATE_MANAGE')")
    public ProcessTemplateDetailResponse reorderSteps(
            @PathVariable UUID id,
            @Valid @RequestBody ProcessTemplateStepsReorderRequest request) {
        return service.reorderSteps(id, request);
    }

    @Operation(summary = "Replace the operation in a specific step")
    @PutMapping("/{id}/steps/{stepId}")
    @PreAuthorize("@permissions.has('TEMPLATE_MANAGE')")
    public ProcessTemplateDetailResponse replaceStepOperation(
            @PathVariable UUID id,
            @PathVariable UUID stepId,
            @Valid @RequestBody ProcessTemplateStepReplaceOperationRequest request) {
        return service.replaceStepOperation(id, stepId, request);
    }

    @Operation(summary = "Remove a step from a template and compact remaining positions")
    @DeleteMapping("/{id}/steps/{stepId}")
    @PreAuthorize("@permissions.has('TEMPLATE_MANAGE')")
    public ProcessTemplateDetailResponse removeStep(
            @PathVariable UUID id,
            @PathVariable UUID stepId,
            @RequestParam long version) {
        return service.removeStep(id, stepId, version);
    }
}
