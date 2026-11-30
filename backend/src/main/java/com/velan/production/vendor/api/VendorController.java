package com.velan.production.vendor.api;

import com.velan.production.shared.persistence.PageQuery;
import com.velan.production.vendor.internal.application.VendorService;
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

@Tag(name = "Master Data - Vendors", description = "Admin-managed external processing vendors")
@RestController
@RequestMapping("/api/v1/vendors")
public class VendorController {

    private final VendorService vendorService;

    public VendorController(VendorService vendorService) {
        this.vendorService = vendorService;
    }

    @Operation(summary = "List vendors with paging, search, and active filter")
    @GetMapping
    @PreAuthorize("@permissions.has('MASTER_DATA_VIEW')")
    public PageQuery.PageResult<VendorResponse> list(
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) Boolean active,
            @RequestParam(required = false) String q) {
        return vendorService.list(page, size, sort, active, q);
    }

    @Operation(summary = "Get a vendor by id")
    @GetMapping("/{id}")
    @PreAuthorize("@permissions.has('MASTER_DATA_VIEW')")
    public VendorResponse getById(@PathVariable UUID id) {
        return vendorService.getById(id);
    }

    @Operation(summary = "Create a vendor")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@permissions.has('MASTER_DATA_MANAGE')")
    public VendorResponse create(@Valid @RequestBody VendorCreateRequest request) {
        return vendorService.create(request);
    }

    @Operation(summary = "Update a vendor name (code is immutable)")
    @PutMapping("/{id}")
    @PreAuthorize("@permissions.has('MASTER_DATA_MANAGE')")
    public VendorResponse updateName(
            @PathVariable UUID id,
            @Valid @RequestBody VendorUpdateRequest request) {
        return vendorService.updateName(id, request);
    }

    @Operation(summary = "Deactivate or reactivate a vendor")
    @PatchMapping("/{id}/status")
    @PreAuthorize("@permissions.has('MASTER_DATA_MANAGE')")
    public VendorResponse updateStatus(
            @PathVariable UUID id,
            @Valid @RequestBody VendorStatusRequest request) {
        return vendorService.updateStatus(id, Boolean.TRUE.equals(request.active()), request.reason());
    }
}
