package com.velan.production.engineering.api;

import com.velan.production.engineering.internal.application.ParameterOptionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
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
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Master Data - Parameter Options", description = "Options for SINGLE_SELECT parameters")
@RestController
@RequestMapping("/api/v1/parameters/{parameterId}/options")
public class ParameterOptionController {

    private final ParameterOptionService optionService;

    public ParameterOptionController(ParameterOptionService optionService) {
        this.optionService = optionService;
    }

    @Operation(summary = "List options for a parameter")
    @GetMapping
    @PreAuthorize("@permissions.has('MASTER_DATA_VIEW')")
    public List<ParameterOptionResponse> list(@PathVariable UUID parameterId) {
        return optionService.list(parameterId);
    }

    @Operation(summary = "Add an option to a SINGLE_SELECT parameter")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@permissions.has('MASTER_DATA_MANAGE')")
    public ParameterOptionResponse create(
            @PathVariable UUID parameterId,
            @Valid @RequestBody ParameterOptionCreateRequest request) {
        return optionService.create(parameterId, request.code(), request.label());
    }

    @Operation(summary = "Update an option label (code is immutable)")
    @PutMapping("/{optionId}")
    @PreAuthorize("@permissions.has('MASTER_DATA_MANAGE')")
    public ParameterOptionResponse updateLabel(
            @PathVariable UUID parameterId,
            @PathVariable UUID optionId,
            @Valid @RequestBody ParameterOptionUpdateRequest request) {
        return optionService.updateLabel(parameterId, optionId, request.label());
    }

    @Operation(summary = "Deactivate or reactivate an option")
    @PatchMapping("/{optionId}/status")
    @PreAuthorize("@permissions.has('MASTER_DATA_MANAGE')")
    public ParameterOptionResponse updateStatus(
            @PathVariable UUID parameterId,
            @PathVariable UUID optionId,
            @Valid @RequestBody MasterDataStatusRequest request) {
        return optionService.updateStatus(parameterId, optionId, Boolean.TRUE.equals(request.active()), request.reason());
    }

    @Operation(summary = "Reorder all options of a parameter")
    @PutMapping("/reorder")
    @PreAuthorize("@permissions.has('MASTER_DATA_MANAGE')")
    public List<ParameterOptionResponse> reorder(
            @PathVariable UUID parameterId,
            @Valid @RequestBody ParameterOptionReorderRequest request) {
        return optionService.reorder(parameterId, request.optionIds());
    }
}
