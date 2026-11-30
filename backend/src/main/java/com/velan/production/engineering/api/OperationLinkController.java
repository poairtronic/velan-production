package com.velan.production.engineering.api;

import com.velan.production.engineering.internal.application.OperationLinkService;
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

@Tag(name = "Master Data - Operation Links", description = "Manage checklists, direct parameters, and machines linked to an operation")
@RestController
@RequestMapping("/api/v1/operations/{operationId}")
public class OperationLinkController {

    private final OperationLinkService linkService;

    public OperationLinkController(OperationLinkService linkService) {
        this.linkService = linkService;
    }

    // --- Checklists ---

    @Operation(summary = "List checklists linked to an operation")
    @GetMapping("/checklists")
    @PreAuthorize("@permissions.has('MASTER_DATA_VIEW')")
    public List<OperationChecklistResponse> listChecklists(@PathVariable UUID operationId) {
        return linkService.listChecklists(operationId);
    }

    @Operation(summary = "Link an active non-empty checklist to an operation")
    @PostMapping("/checklists")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@permissions.has('MASTER_DATA_MANAGE')")
    public OperationChecklistResponse addChecklist(
            @PathVariable UUID operationId,
            @Valid @RequestBody OperationChecklistLinkRequest request) {
        return linkService.addChecklist(operationId, request.checklistId());
    }

    @Operation(summary = "Unlink a checklist from an operation and compact positions")
    @DeleteMapping("/checklists/{checklistId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("@permissions.has('MASTER_DATA_MANAGE')")
    public void removeChecklist(@PathVariable UUID operationId, @PathVariable UUID checklistId) {
        linkService.removeChecklist(operationId, checklistId);
    }

    @Operation(summary = "Reorder all checklists linked to an operation")
    @PutMapping("/checklists/reorder")
    @PreAuthorize("@permissions.has('MASTER_DATA_MANAGE')")
    public List<OperationChecklistResponse> reorderChecklists(
            @PathVariable UUID operationId,
            @Valid @RequestBody OperationChecklistReorderRequest request) {
        return linkService.reorderChecklists(operationId, request.checklistIds());
    }

    // --- Direct Parameters ---

    @Operation(summary = "List direct parameters linked to an operation")
    @GetMapping("/parameters")
    @PreAuthorize("@permissions.has('MASTER_DATA_VIEW')")
    public List<OperationParameterResponse> listParameters(@PathVariable UUID operationId) {
        return linkService.listParameters(operationId);
    }

    @Operation(summary = "Link an active parameter directly to an operation")
    @PostMapping("/parameters")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@permissions.has('MASTER_DATA_MANAGE')")
    public OperationParameterResponse addParameter(
            @PathVariable UUID operationId,
            @Valid @RequestBody OperationParameterLinkRequest request) {
        return linkService.addParameter(operationId, request.parameterId());
    }

    @Operation(summary = "Unlink a direct parameter from an operation and compact positions")
    @DeleteMapping("/parameters/{parameterId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("@permissions.has('MASTER_DATA_MANAGE')")
    public void removeParameter(@PathVariable UUID operationId, @PathVariable UUID parameterId) {
        linkService.removeParameter(operationId, parameterId);
    }

    @Operation(summary = "Reorder all direct parameters linked to an operation")
    @PutMapping("/parameters/reorder")
    @PreAuthorize("@permissions.has('MASTER_DATA_MANAGE')")
    public List<OperationParameterResponse> reorderParameters(
            @PathVariable UUID operationId,
            @Valid @RequestBody OperationParameterReorderRequest request) {
        return linkService.reorderParameters(operationId, request.parameterIds());
    }

    // --- Machines ---

    @Operation(summary = "List machines linked to an operation")
    @GetMapping("/machines")
    @PreAuthorize("@permissions.has('MASTER_DATA_VIEW')")
    public List<OperationMachineResponse> listMachines(@PathVariable UUID operationId) {
        return linkService.listMachines(operationId);
    }

    @Operation(summary = "Link an active same-section machine to an IN_HOUSE or QC operation")
    @PostMapping("/machines")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@permissions.has('MASTER_DATA_MANAGE')")
    public OperationMachineResponse addMachine(
            @PathVariable UUID operationId,
            @Valid @RequestBody OperationMachineLinkRequest request) {
        return linkService.addMachine(operationId, request.machineId());
    }

    @Operation(summary = "Unlink a machine from an operation")
    @DeleteMapping("/machines/{machineId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("@permissions.has('MASTER_DATA_MANAGE')")
    public void removeMachine(@PathVariable UUID operationId, @PathVariable UUID machineId) {
        linkService.removeMachine(operationId, machineId);
    }
}
