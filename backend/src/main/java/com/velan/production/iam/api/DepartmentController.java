package com.velan.production.iam.api;

import com.velan.production.iam.internal.application.DepartmentService;
import com.velan.production.shared.persistence.PageQuery;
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

@RestController
@RequestMapping("/api/v1/departments")
public class DepartmentController {

    private final DepartmentService departmentService;

    public DepartmentController(DepartmentService departmentService) {
        this.departmentService = departmentService;
    }

    @GetMapping
    @PreAuthorize("@permissions.has('USER_LIFECYCLE_MANAGE')")
    public PageQuery.PageResult<DepartmentResponse> list(
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) Boolean active,
            @RequestParam(required = false) String q) {
        return departmentService.list(page, size, sort, active, q);
    }

    @GetMapping("/{id}")
    @PreAuthorize("@permissions.has('USER_LIFECYCLE_MANAGE')")
    public DepartmentResponse getById(@PathVariable UUID id) {
        return departmentService.getById(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@permissions.has('USER_LIFECYCLE_MANAGE')")
    public DepartmentResponse create(@Valid @RequestBody DepartmentUpsertRequest request) {
        return departmentService.create(request.code(), request.name());
    }

    @PutMapping("/{id}")
    @PreAuthorize("@permissions.has('USER_LIFECYCLE_MANAGE')")
    public DepartmentResponse update(
            @PathVariable UUID id,
            @Valid @RequestBody DepartmentUpsertRequest request) {
        return departmentService.update(id, request.code(), request.name());
    }

    @PatchMapping("/{id}/status")
    @PreAuthorize("@permissions.has('USER_LIFECYCLE_MANAGE')")
    public DepartmentResponse updateStatus(
            @PathVariable UUID id,
            @Valid @RequestBody StatusUpdateRequest request) {
        return departmentService.updateStatus(id, Boolean.TRUE.equals(request.active()), request.reason());
    }
}
