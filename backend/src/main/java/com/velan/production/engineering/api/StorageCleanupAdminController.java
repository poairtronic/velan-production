package com.velan.production.engineering.api;

import com.velan.production.engineering.internal.application.StorageCleanupAdminService;
import com.velan.production.shared.persistence.PageQuery;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/storage/cleanup")
@Tag(name = "Storage Cleanup", description = "Admin and PM visibility and dead-letter retry for STORAGE_DELETE outbox")
public class StorageCleanupAdminController {

    private final StorageCleanupAdminService service;

    public StorageCleanupAdminController(StorageCleanupAdminService service) {
        this.service = service;
    }

    @GetMapping("/status")
    @PreAuthorize("@permissions.has('INTEGRATION_STATUS_VIEW')")
    @Operation(summary = "Get STORAGE_DELETE outbox counts by status and oldest pending age")
    public StorageCleanupStatusResponse getStatus() {
        return service.getStatus();
    }

    @GetMapping("/dead-letters")
    @PreAuthorize("@permissions.has('INTEGRATION_STATUS_VIEW')")
    @Operation(summary = "List paged DEAD_LETTER storage cleanup events without payload secrets")
    public PageQuery.PageResult<StorageCleanupDeadLetterResponse> listDeadLetters(
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return service.listDeadLetters(page, size);
    }

    @PostMapping("/dead-letters/{id}/retry")
    @PreAuthorize("@permissions.has('INTEGRATION_SYNC_MANAGE')")
    @Operation(summary = "Reset a DEAD_LETTER storage cleanup event to PENDING (Admin only)")
    public StorageCleanupDeadLetterResponse retryDeadLetter(
            @PathVariable UUID id,
            @Valid @RequestBody StorageCleanupRetryRequest request) {
        return service.retryDeadLetter(id, request.reason());
    }
}
