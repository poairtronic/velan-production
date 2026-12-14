package com.velan.production.execution.internal.application;

import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.ValidationException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class WaitingQueueService {

    private final NamedParameterJdbcTemplate jdbc;
    private final AuditService auditService;

    public WaitingQueueService(NamedParameterJdbcTemplate jdbc, AuditService auditService) {
        this.jdbc = jdbc;
        this.auditService = auditService;
    }

    @Autowired
    public WaitingQueueService(
            ObjectProvider<NamedParameterJdbcTemplate> jdbcProvider,
            AuditService auditService) {
        this(jdbcProvider != null ? jdbcProvider.getIfAvailable() : null, auditService);
    }

    @Transactional(readOnly = true)
    public List<WaitingQueueItem> listWaitingQueue(UUID sectionId, UUID operationId, UUID productId) {
        return jdbc.query("""
                SELECT po.id AS piece_operation_id,
                       po.piece_id,
                       p.serial_number,
                       sp.sc_id,
                       pr.name AS product_name,
                       o.id AS operation_id,
                       o.name AS operation_name,
                       po.status,
                       COALESCE(po.route_type, o.operation_kind) AS effective_route
                FROM piece_operations po
                JOIN pieces p ON p.id = po.piece_id
                JOIN sc_products sp ON sp.id = p.sc_product_id
                JOIN products pr ON pr.id = sp.product_id
                JOIN sc_product_template_steps s ON s.id = po.snapshot_step_id
                JOIN operations o ON o.id = s.operation_id
                WHERE po.status IN ('WAITING', 'READY')
                  AND po.scheduled_at IS NULL
                  AND (CAST(:sectionId AS uuid) IS NULL OR o.section_id = CAST(:sectionId AS uuid))
                  AND (CAST(:operationId AS uuid) IS NULL OR o.id = CAST(:operationId AS uuid))
                  AND (CAST(:productId AS uuid) IS NULL OR pr.id = CAST(:productId AS uuid))
                ORDER BY po.created_at ASC
                """, new MapSqlParameterSource()
                .addValue("sectionId", sectionId)
                .addValue("operationId", operationId)
                .addValue("productId", productId),
                (rs, i) -> new WaitingQueueItem(
                        rs.getObject("piece_operation_id", UUID.class),
                        rs.getObject("piece_id", UUID.class),
                        rs.getString("serial_number"),
                        rs.getObject("sc_id", UUID.class),
                        rs.getString("product_name"),
                        rs.getObject("operation_id", UUID.class),
                        rs.getString("operation_name"),
                        rs.getString("status"),
                        rs.getString("effective_route")
                ));
    }

    @Transactional
    public int scheduleToPending(List<UUID> pieceOperationIds, UUID machineId, UUID operatorId, UUID actorId) {
        if (pieceOperationIds == null || pieceOperationIds.isEmpty() || actorId == null) {
            throw new ValidationException("pieceOperationIds and actorId are required");
        }
        Instant now = Instant.now();
        int updated = jdbc.update("""
                UPDATE piece_operations
                SET status = 'PENDING',
                    scheduled_at = :now,
                    scheduled_by = :actorId,
                    scheduled_machine_id = :machineId,
                    scheduled_operator_id = :operatorId
                WHERE id = ANY(:ids)
                  AND scheduled_at IS NULL
                  AND status IN ('WAITING', 'READY')
                """, new MapSqlParameterSource()
                .addValue("ids", pieceOperationIds.toArray(new UUID[0]))
                .addValue("now", Timestamp.from(now))
                .addValue("actorId", actorId)
                .addValue("machineId", machineId)
                .addValue("operatorId", operatorId));

        auditService.record(AuditEvent.of(
                AuditAction.UPDATE,
                "piece_operations",
                "waiting_queue_schedule",
                null,
                null,
                Map.of("requestedCount", pieceOperationIds.size(), "scheduledCount", updated),
                "Scheduled waiting piece operations to PENDING"));
        return updated;
    }

    public record WaitingQueueItem(
            UUID pieceOperationId,
            UUID pieceId,
            String serialNumber,
            UUID scId,
            String productName,
            UUID operationId,
            String operationName,
            String status,
            String effectiveRoute
    ) {
    }
}
