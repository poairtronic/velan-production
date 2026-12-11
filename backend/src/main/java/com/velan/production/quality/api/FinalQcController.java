package com.velan.production.quality.api;

import com.velan.production.quality.internal.application.FinalQcRepository.FinalQcInspectionRow;
import com.velan.production.quality.internal.application.FinalQcService;
import com.velan.production.quality.internal.application.FinalQcService.FinalQcResult;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
        name = "app.completion.manual-fulfilment-enabled",
        havingValue = "true")
@RestController
@RequestMapping("/api/v1/final-qc/sc")
public class FinalQcController {

    private final FinalQcService service;
    private final PermissionService permissionService;

    public FinalQcController(
            FinalQcService service,
            PermissionService permissionService) {
        this.service = service;
        this.permissionService = permissionService;
    }

    @PostMapping("/{scId}")
    public ResponseEntity<FinalQcResult> submitFinalQc(
            @PathVariable UUID scId,
            @RequestBody SubmitFinalQcRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        if (!permissionService.has("QC_EXECUTE")) {
            throw new AccessDeniedException("Missing permission: QC_EXECUTE");
        }
        return ResponseEntity.ok(service.submitFinalQc(scId, actor.userId(), request.decision(), request.notes()));
    }

    @GetMapping("/{scId}/history")
    public ResponseEntity<List<FinalQcInspectionRow>> getHistory(@PathVariable UUID scId) {
        if (!permissionService.has("SC_STATUS_VIEW")) {
            throw new AccessDeniedException("Missing permission: SC_STATUS_VIEW");
        }
        return ResponseEntity.ok(service.getHistory(scId));
    }

    public record SubmitFinalQcRequest(String decision, String notes) {}
}
