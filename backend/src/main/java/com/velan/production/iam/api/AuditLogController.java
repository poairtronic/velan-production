package com.velan.production.iam.api;

import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditQueryService;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.persistence.PageQuery;
import com.velan.production.shared.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Administrative query, stats, facets, CSV export, and 30-day retention purge
 * endpoint over {@link AuditQueryService}.
 */
@RestController
@RequestMapping("/api/v1/admin/audit-logs")
@Tag(name = "Audit Logs", description = "Administrative and security audit log queries and retention")
public class AuditLogController {

    private final AuditQueryService auditQueryService;

    public AuditLogController(AuditQueryService auditQueryService) {
        this.auditQueryService = auditQueryService;
    }

    @GetMapping
    @PreAuthorize("@permissions.has('AUDIT_LOGS_VIEW')")
    @Operation(summary = "Search audit logs with optional filters, department, keyword search, and pagination")
    public PageQuery.PageResult<AuditQueryService.AuditRecord> list(
            @RequestParam(required = false) String entityType,
            @RequestParam(required = false) String entityId,
            @RequestParam(required = false) UUID scId,
            @RequestParam(required = false) UUID actorId,
            @RequestParam(required = false) UUID departmentId,
            @RequestParam(required = false) AuditAction action,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            @RequestParam(required = false) String sort) {
        if (from != null && to != null && from.isAfter(to)) {
            throw new ValidationException("'from' must not be after 'to'");
        }
        try {
            PageQuery pageQuery = PageQuery.of(page, size, sort);
            if (departmentId == null && (q == null || q.isBlank())) {
                return auditQueryService.search(entityType, entityId, scId, actorId, action, from, to, pageQuery);
            }
            return auditQueryService.search(
                    entityType, entityId, scId, actorId, departmentId, action, q, from, to, pageQuery);
        } catch (IllegalArgumentException ex) {
            throw new ValidationException(ex.getMessage());
        }
    }

    @GetMapping("/stats")
    @PreAuthorize("@permissions.has('AUDIT_LOGS_VIEW')")
    @Operation(summary = "Get summary counts and 30-day retention stats for audit logs")
    public AuditQueryService.AuditStats stats() {
        return auditQueryService.getStats();
    }

    @GetMapping("/facets")
    @PreAuthorize("@permissions.has('AUDIT_LOGS_VIEW')")
    @Operation(summary = "Get distinct entity types, actions, and departments for audit log filters")
    public AuditQueryService.AuditFacets facets() {
        return auditQueryService.getFacets();
    }

    @GetMapping("/export")
    @PreAuthorize("@permissions.has('AUDIT_LOGS_VIEW')")
    @Operation(summary = "Export matching audit logs as CSV")
    public ResponseEntity<byte[]> exportCsv(
            @RequestParam(required = false) String entityType,
            @RequestParam(required = false) String entityId,
            @RequestParam(required = false) UUID scId,
            @RequestParam(required = false) UUID actorId,
            @RequestParam(required = false) UUID departmentId,
            @RequestParam(required = false) AuditAction action,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to) {
        if (from != null && to != null && from.isAfter(to)) {
            throw new ValidationException("'from' must not be after 'to'");
        }
        String csv = auditQueryService.exportCsv(
                entityType, entityId, scId, actorId, departmentId, action, q, from, to);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"audit-logs.csv\"")
                .contentType(MediaType.parseMediaType("text/csv; charset=UTF-8"))
                .body(csv.getBytes(StandardCharsets.UTF_8));
    }

    @DeleteMapping("/expired")
    @PreAuthorize("@permissions.has('AUDIT_LOGS_VIEW') and hasRole('ADMIN')")
    @Operation(summary = "Delete audit logs older than at least 30 days (Admin only)")
    public AuditQueryService.PurgeResult purgeExpired(
            @AuthenticationPrincipal AuthenticatedUser actor,
            @RequestParam(defaultValue = "30") int olderThanDays,
            @RequestParam(required = false) String reason) {
        UUID actorId = actor == null ? null : actor.userId();
        String actorRole = actor == null || actor.roles().isEmpty() ? null : actor.roles().getFirst();
        return auditQueryService.purgeOlderThan(olderThanDays, actorId, actorRole, reason);
    }
}
