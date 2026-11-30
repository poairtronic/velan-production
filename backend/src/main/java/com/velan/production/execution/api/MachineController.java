package com.velan.production.execution.api;

import com.velan.production.execution.internal.application.MachineService;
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

@Tag(name = "Master Data - Machines", description = "Admin-managed shop-floor machines")
@RestController
@RequestMapping("/api/v1/machines")
public class MachineController {

    private final MachineService machineService;

    public MachineController(MachineService machineService) {
        this.machineService = machineService;
    }

    @Operation(summary = "List machines with paging, search, and filters")
    @GetMapping
    @PreAuthorize("@permissions.has('MASTER_DATA_VIEW')")
    public PageQuery.PageResult<MachineResponse> list(
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) Boolean active,
            @RequestParam(required = false) UUID sectionId,
            @RequestParam(required = false) String q) {
        return machineService.list(page, size, sort, active, sectionId, q);
    }

    @Operation(summary = "Get a machine by id")
    @GetMapping("/{id}")
    @PreAuthorize("@permissions.has('MASTER_DATA_VIEW')")
    public MachineResponse getById(@PathVariable UUID id) {
        return machineService.getById(id);
    }

    @Operation(summary = "Create a machine")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@permissions.has('MASTER_DATA_MANAGE')")
    public MachineResponse create(@Valid @RequestBody MachineCreateRequest request) {
        return machineService.create(request);
    }

    @Operation(summary = "Update a machine name and section (code is immutable)")
    @PutMapping("/{id}")
    @PreAuthorize("@permissions.has('MASTER_DATA_MANAGE')")
    public MachineResponse update(
            @PathVariable UUID id,
            @Valid @RequestBody MachineUpdateRequest request) {
        return machineService.update(id, request);
    }

    @Operation(summary = "Deactivate or reactivate a machine")
    @PatchMapping("/{id}/status")
    @PreAuthorize("@permissions.has('MASTER_DATA_MANAGE')")
    public MachineResponse updateStatus(
            @PathVariable UUID id,
            @Valid @RequestBody MachineStatusRequest request) {
        return machineService.updateStatus(id, Boolean.TRUE.equals(request.active()), request.reason());
    }
}
