package com.velan.production.execution.internal.application;

import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.error.ValidationException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class PieceOperationRouteService {

    private static final Set<String> VALID_ROUTES = Set.of("IN_HOUSE", "VENDOR");
    private static final Set<String> NON_ROUTABLE_STATUSES = Set.of("COMPLETED", "PASSED", "BYPASSED", "VENDOR_SENT");

    private final NamedParameterJdbcTemplate jdbc;
    private final AuditService auditService;

    public PieceOperationRouteService(NamedParameterJdbcTemplate jdbc, AuditService auditService) {
        this.jdbc = jdbc;
        this.auditService = auditService;
    }

    @Autowired
    public PieceOperationRouteService(
            ObjectProvider<NamedParameterJdbcTemplate> jdbcProvider,
            AuditService auditService) {
        this(jdbcProvider != null ? jdbcProvider.getIfAvailable() : null, auditService);
    }

    @Transactional
    public void setRoute(UUID pieceOperationId, String routeType, UUID actorId) {
        if (pieceOperationId == null || routeType == null || routeType.isBlank() || actorId == null) {
            throw new ValidationException("pieceOperationId, routeType, and actorId are required");
        }
        String normalized = routeType.trim().toUpperCase();
        if (!VALID_ROUTES.contains(normalized)) {
            throw new ValidationException("routeType must be IN_HOUSE or VENDOR");
        }

        String status = jdbc.query("""
                SELECT status FROM piece_operations WHERE id = :id
                """, new MapSqlParameterSource("id", pieceOperationId),
                rs -> rs.next() ? rs.getString("status") : null);
        if (status == null) {
            throw new NotFoundException("Piece operation not found: " + pieceOperationId);
        }
        if (NON_ROUTABLE_STATUSES.contains(status)) {
            throw new BusinessRuleException("Cannot change route for piece operation in status " + status);
        }

        jdbc.update("""
                UPDATE piece_operations
                SET route_type = :routeType,
                    routed_by = :actorId,
                    routed_at = :now
                WHERE id = :id
                """, new MapSqlParameterSource()
                .addValue("id", pieceOperationId)
                .addValue("routeType", normalized)
                .addValue("actorId", actorId)
                .addValue("now", Timestamp.from(Instant.now())));

        auditService.record(AuditEvent.of(
                AuditAction.UPDATE,
                "piece_operations",
                pieceOperationId.toString(),
                null,
                null,
                Map.of("routeType", normalized),
                "Updated piece operation route"));
    }
}
