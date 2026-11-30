package com.velan.production.engineering.api;

import com.velan.production.engineering.internal.application.ParameterService;
import com.velan.production.engineering.internal.domain.ParameterDataType;
import com.velan.production.engineering.internal.domain.ParameterKind;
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

@Tag(name = "Master Data - Parameters", description = "Admin-managed inspection and execution parameters")
@RestController
@RequestMapping("/api/v1/parameters")
public class ParameterController {

    private final ParameterService parameterService;

    public ParameterController(ParameterService parameterService) {
        this.parameterService = parameterService;
    }

    @Operation(summary = "List parameters with paging, search, and filters")
    @GetMapping
    @PreAuthorize("@permissions.has('MASTER_DATA_VIEW')")
    public PageQuery.PageResult<ParameterResponse> list(
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) Boolean active,
            @RequestParam(required = false) ParameterKind kind,
            @RequestParam(required = false) ParameterDataType dataType,
            @RequestParam(required = false) String q) {
        return parameterService.list(page, size, sort, active, kind, dataType, q);
    }

    @Operation(summary = "Get a parameter by id")
    @GetMapping("/{id}")
    @PreAuthorize("@permissions.has('MASTER_DATA_VIEW')")
    public ParameterResponse getById(@PathVariable UUID id) {
        return parameterService.getById(id);
    }

    @Operation(summary = "Create a parameter")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@permissions.has('MASTER_DATA_MANAGE')")
    public ParameterResponse create(@Valid @RequestBody ParameterCreateRequest request) {
        return parameterService.create(request);
    }

    @Operation(summary = "Update a parameter in place (code is immutable)")
    @PutMapping("/{id}")
    @PreAuthorize("@permissions.has('MASTER_DATA_MANAGE')")
    public ParameterResponse update(
            @PathVariable UUID id,
            @Valid @RequestBody ParameterUpdateRequest request) {
        return parameterService.update(id, request);
    }

    @Operation(summary = "Deactivate or reactivate a parameter")
    @PatchMapping("/{id}/status")
    @PreAuthorize("@permissions.has('MASTER_DATA_MANAGE')")
    public ParameterResponse updateStatus(
            @PathVariable UUID id,
            @Valid @RequestBody MasterDataStatusRequest request) {
        return parameterService.updateStatus(id, Boolean.TRUE.equals(request.active()), request.reason());
    }
}
