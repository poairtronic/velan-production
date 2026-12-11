package com.velan.production.execution.api;

import com.velan.production.execution.internal.application.CompletionReadRepository.SetWorklistRow;
import com.velan.production.execution.internal.application.CompletionReadService;
import com.velan.production.execution.internal.application.CompletionReadService.PieceWorklistItem;
import com.velan.production.execution.internal.application.CompletionReadService.ScOverviewResponse;
import com.velan.production.shared.security.PermissionService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/completion/read")
public class CompletionReadController {

    private final CompletionReadService service;
    private final PermissionService permissionService;

    public CompletionReadController(
            CompletionReadService service,
            PermissionService permissionService) {
        this.service = service;
        this.permissionService = permissionService;
    }

    @GetMapping("/sc/{scId}/overview")
    public ResponseEntity<ScOverviewResponse> getScOverview(@PathVariable UUID scId) {
        requireReadPermission();
        return service.getScOverview(scId)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @GetMapping("/sc/{scId}/sets")
    public ResponseEntity<List<SetWorklistRow>> getSetWorklist(
            @PathVariable UUID scId,
            @RequestParam(required = false) Boolean completeOnly,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        requireReadPermission();
        return ResponseEntity.ok(service.getSetWorklist(scId, completeOnly, page, size));
    }

    @GetMapping("/sc/{scId}/pieces")
    public ResponseEntity<List<PieceWorklistItem>> getPieceWorklist(
            @PathVariable UUID scId,
            @RequestParam(required = false) UUID scProductId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String blockedReason,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        requireReadPermission();
        return ResponseEntity.ok(service.getPieceWorklist(scId, scProductId, status, blockedReason, page, size));
    }

    private void requireReadPermission() {
        if (!permissionService.has("SC_STATUS_VIEW")) {
            throw new AccessDeniedException("Missing permission: SC_STATUS_VIEW");
        }
    }
}
