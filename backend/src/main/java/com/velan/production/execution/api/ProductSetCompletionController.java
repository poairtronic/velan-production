package com.velan.production.execution.api;

import com.velan.production.execution.internal.application.ProductSetCompletionService;
import com.velan.production.execution.internal.application.ProductSetCompletionService.ComponentSpec;
import com.velan.production.execution.internal.application.ProductSetCompletionService.SetCompletionSummary;
import com.velan.production.shared.security.PermissionService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/completion/sets")
public class ProductSetCompletionController {

    private final ProductSetCompletionService service;
    private final PermissionService permissionService;

    public ProductSetCompletionController(
            ProductSetCompletionService service,
            PermissionService permissionService) {
        this.service = service;
        this.permissionService = permissionService;
    }

    @PostMapping("/sc/{scId}")
    public ResponseEntity<UUID> defineSet(
            @PathVariable UUID scId,
            @RequestBody DefineSetRequest request) {
        if (!permissionService.has("PLANNING_MANAGE")) {
            throw new AccessDeniedException("Missing permission: PLANNING_MANAGE");
        }
        UUID setId = service.defineSet(
                scId,
                request.setCode(),
                request.setName(),
                request.orderedSetQty(),
                request.independentProduct(),
                request.components());
        return ResponseEntity.ok(setId);
    }

    @GetMapping("/sc/{scId}")
    public ResponseEntity<List<SetCompletionSummary>> getSetCompletion(@PathVariable UUID scId) {
        if (!permissionService.has("SC_STATUS_VIEW")) {
            throw new AccessDeniedException("Missing permission: SC_STATUS_VIEW");
        }
        return ResponseEntity.ok(service.recalculateForSc(scId));
    }

    public record DefineSetRequest(
            String setCode,
            String setName,
            int orderedSetQty,
            boolean independentProduct,
            List<ComponentSpec> components
    ) {}
}
