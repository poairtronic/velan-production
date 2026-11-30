package com.velan.production.engineering.api;

import com.velan.production.engineering.internal.application.ChecklistService;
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

@Tag(name = "Master Data - Checklists", description = "Admin-managed reusable ordered parameter checklists")
@RestController
@RequestMapping("/api/v1/checklists")
public class ChecklistController {

    private final ChecklistService checklistService;

    public ChecklistController(ChecklistService checklistService) {
        this.checklistService = checklistService;
    }

    @Operation(summary = "List checklists with paging, search, and active filter")
    @GetMapping
    @PreAuthorize("@permissions.has('MASTER_DATA_VIEW')")
    public PageQuery.PageResult<ChecklistResponse> list(
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) Boolean active,
            @RequestParam(required = false) String q) {
        return checklistService.list(page, size, sort, active, q);
    }

    @Operation(summary = "Get checklist detail with ordered parameters")
    @GetMapping("/{id}")
    @PreAuthorize("@permissions.has('MASTER_DATA_VIEW')")
    public ChecklistDetailResponse getById(@PathVariable UUID id) {
        return checklistService.getById(id);
    }

    @Operation(summary = "Create a checklist")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@permissions.has('MASTER_DATA_MANAGE')")
    public ChecklistResponse create(@Valid @RequestBody ChecklistCreateRequest request) {
        return checklistService.create(request);
    }

    @Operation(summary = "Update checklist name and description (code is immutable)")
    @PutMapping("/{id}")
    @PreAuthorize("@permissions.has('MASTER_DATA_MANAGE')")
    public ChecklistResponse update(
            @PathVariable UUID id,
            @Valid @RequestBody ChecklistUpdateRequest request) {
        return checklistService.update(id, request);
    }

    @Operation(summary = "Deactivate or reactivate a checklist")
    @PatchMapping("/{id}/status")
    @PreAuthorize("@permissions.has('MASTER_DATA_MANAGE')")
    public ChecklistResponse updateStatus(
            @PathVariable UUID id,
            @Valid @RequestBody MasterDataStatusRequest request) {
        return checklistService.updateStatus(id, Boolean.TRUE.equals(request.active()), request.reason());
    }
}
