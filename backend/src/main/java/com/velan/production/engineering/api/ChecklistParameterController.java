package com.velan.production.engineering.api;

import com.velan.production.engineering.internal.application.ChecklistParameterService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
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
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Master Data - Checklist Parameters", description = "Manage ordered parameters inside a checklist")
@RestController
@RequestMapping("/api/v1/checklists/{checklistId}/parameters")
public class ChecklistParameterController {

    private final ChecklistParameterService service;

    public ChecklistParameterController(ChecklistParameterService service) {
        this.service = service;
    }

    @Operation(summary = "List ordered parameters in a checklist")
    @GetMapping
    @PreAuthorize("@permissions.has('MASTER_DATA_VIEW')")
    public List<ChecklistParameterResponse> list(@PathVariable UUID checklistId) {
        return service.list(checklistId);
    }

    @Operation(summary = "Add an active parameter to a checklist")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@permissions.has('MASTER_DATA_MANAGE')")
    public ChecklistParameterResponse add(
            @PathVariable UUID checklistId,
            @Valid @RequestBody ChecklistParameterAddRequest request) {
        return service.addParameter(checklistId, request.parameterId());
    }

    @Operation(summary = "Remove a parameter link from a checklist and compact positions")
    @DeleteMapping("/{parameterId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("@permissions.has('MASTER_DATA_MANAGE')")
    public void remove(
            @PathVariable UUID checklistId,
            @PathVariable UUID parameterId) {
        service.removeParameter(checklistId, parameterId);
    }

    @Operation(summary = "Reorder all parameters in a checklist")
    @PutMapping("/reorder")
    @PreAuthorize("@permissions.has('MASTER_DATA_MANAGE')")
    public List<ChecklistParameterResponse> reorder(
            @PathVariable UUID checklistId,
            @Valid @RequestBody ChecklistParameterReorderRequest request) {
        return service.reorder(checklistId, request.parameterIds());
    }
}
