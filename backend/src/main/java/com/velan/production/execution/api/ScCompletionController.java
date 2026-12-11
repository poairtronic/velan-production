package com.velan.production.execution.api;

import com.velan.production.execution.internal.application.ScCompletionService;
import com.velan.production.execution.internal.application.ScCompletionService.ScCompletionResult;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/completion/sc")
public class ScCompletionController {

    private final ScCompletionService service;
    private final PermissionService permissionService;

    public ScCompletionController(
            ScCompletionService service,
            PermissionService permissionService) {
        this.service = service;
        this.permissionService = permissionService;
    }

    @GetMapping("/{scId}")
    public ResponseEntity<ScCompletionResult> getScCompletion(
            @PathVariable UUID scId,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        if (!permissionService.has("SC_STATUS_VIEW")) {
            throw new AccessDeniedException("Missing permission: SC_STATUS_VIEW");
        }
        UUID actorId = actor != null ? actor.userId() : null;
        return ResponseEntity.ok(service.recalculateForSc(scId, actorId));
    }
}
