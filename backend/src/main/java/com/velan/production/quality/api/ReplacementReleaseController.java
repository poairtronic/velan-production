package com.velan.production.quality.api;

import com.velan.production.quality.internal.application.ReplacementReleaseService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/qc/replacements")
@Tag(name = "QC Replacement Release", description = "Release replacement pieces from AWAITING_REPLACEMENT_RELEASE to IN_PRODUCTION")
public class ReplacementReleaseController {

    private final ReplacementReleaseService releaseService;

    public ReplacementReleaseController(ReplacementReleaseService releaseService) {
        this.releaseService = releaseService;
    }

    @PostMapping("/{pieceId}/release")
    @PreAuthorize("@permissions.has('REPLACEMENT_PIECE_RELEASE')")
    @Operation(summary = "Release a single replacement piece from AWAITING_REPLACEMENT_RELEASE to IN_PRODUCTION")
    public ReleaseReplacementResult releaseSingle(
            @PathVariable UUID pieceId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody(required = false) ReleaseReplacementRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        String note = request != null ? request.note() : null;
        ReleaseReplacementCommand command = toCommand(List.of(pieceId), note);
        return releaseService.releaseBulk(command, idempotencyKey, actor).get(0);
    }

    @PostMapping("/release")
    @PreAuthorize("@permissions.has('REPLACEMENT_PIECE_RELEASE')")
    @Operation(summary = "Bulk release 1 to 150 replacement pieces (all-or-nothing)")
    public BulkReleaseReplacementsResponse releaseBulk(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody BulkReleaseReplacementsRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        if (request == null) {
            throw new BusinessRuleException("Request body is required");
        }
        ReleaseReplacementCommand command = toCommand(request.pieceIds(), request.note());
        List<ReleaseReplacementResult> results = releaseService.releaseBulk(command, idempotencyKey, actor);
        return new BulkReleaseReplacementsResponse(results.size(), results);
    }

    private static ReleaseReplacementCommand toCommand(List<UUID> pieceIds, String note) {
        try {
            return new ReleaseReplacementCommand(pieceIds, note);
        } catch (ValidationException ex) {
            throw new BusinessRuleException(ex.getMessage());
        }
    }
}
