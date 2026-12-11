package com.velan.production.execution.api;

import com.velan.production.execution.internal.application.CompletionReadService;
import com.velan.production.execution.internal.application.CompletionReadService.ScOverviewResponse;
import com.velan.production.shared.security.PermissionService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/completion/sc")
public class ScCompletionController {

    private final CompletionReadService readService;
    private final PermissionService permissionService;

    public ScCompletionController(
            CompletionReadService readService,
            PermissionService permissionService) {
        this.readService = readService;
        this.permissionService = permissionService;
    }

    @GetMapping("/{scId}")
    @Transactional(readOnly = true)
    public ResponseEntity<ScOverviewResponse> getScCompletion(@PathVariable UUID scId) {
        if (!permissionService.has("SC_STATUS_VIEW")) {
            throw new AccessDeniedException("Missing permission: SC_STATUS_VIEW");
        }
        return readService.getScOverview(scId)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
