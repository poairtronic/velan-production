package com.velan.production.engineering.api;

import com.velan.production.engineering.internal.application.ArchivePurgeService;
import com.velan.production.shared.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@Tag(name = "Admin - Archive & Purge", description = "Stage 9 archive, restore, and purge of old Size Cards (ADMIN only)")
@RestController
@RequestMapping("/api/v1/admin/archive")
@PreAuthorize("@permissions.has('INTEGRATION_SYNC_MANAGE')")
public class ArchivePurgeController {

    private final ArchivePurgeService service;

    public ArchivePurgeController(ArchivePurgeService service) {
        this.service = service;
    }

    @Operation(summary = "Dry-run preview of archivable and purgeable Size Cards")
    @GetMapping("/preview")
    public ArchivePurgeService.DryRunPreview preview(
            @RequestParam(defaultValue = "90") int archiveOlderThanDays,
            @RequestParam(defaultValue = "365") int purgeOlderThanDays) {
        return service.preview(archiveOlderThanDays, purgeOlderThanDays);
    }

    @Operation(summary = "List archived Size Cards (read-only)")
    @GetMapping("/archived")
    public List<ArchivePurgeService.ArchivedScItem> listArchived() {
        return service.listArchived();
    }

    @Operation(summary = "Archive eligible Delivered/Cancelled Size Cards")
    @PostMapping("/run")
    public Map<String, Integer> archive(
            @RequestBody ArchiveRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        int count = service.archive(
                request.olderThanDays() != null ? request.olderThanDays() : 90,
                request.reason(),
                actor != null ? actor.userId() : null);
        return Map.of("archivedCount", count);
    }

    @Operation(summary = "Restore an archived Size Card")
    @PostMapping("/{scId}/restore")
    public Map<String, Integer> restore(
            @PathVariable UUID scId,
            @RequestBody ReasonRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        int count = service.restore(scId, request.reason(), actor != null ? actor.userId() : null);
        return Map.of("restoredCount", count);
    }

    @Operation(summary = "Purge already-archived Size Cards older than threshold")
    @PostMapping("/purge")
    public Map<String, Integer> purge(
            @RequestBody ArchiveRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        int count = service.purge(
                request.olderThanDays() != null ? request.olderThanDays() : 365,
                request.reason(),
                actor != null ? actor.userId() : null);
        return Map.of("purgedCount", count);
    }

    public record ArchiveRequest(Integer olderThanDays, String reason) {}
    public record ReasonRequest(String reason) {}
}
