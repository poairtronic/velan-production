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

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class WaitingQueueService {

    private static final ZoneId IST_ZONE = ZoneId.of("Asia/Kolkata");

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
                       COALESCE(po.route_type, o.kind) AS effective_route,
                       po.waiting_room_entered_at,
                       po.scheduled_at,
                       po.scheduled_operator_id,
                       po.scheduled_machine_id
                FROM piece_operations po
                JOIN pieces p ON p.id = po.piece_id
                JOIN sc_products sp ON sp.id = p.sc_product_id
                JOIN products pr ON pr.id = sp.product_id
                JOIN sc_product_template_steps s ON s.id = po.snapshot_step_id
                JOIN operations o ON o.id = s.operation_id
                WHERE po.status IN ('WAITING', 'READY')
                  AND po.scheduled_at IS NULL
                  AND COALESCE(po.route_type, o.kind) <> 'VENDOR'
                  AND (CAST(:sectionId AS uuid) IS NULL OR o.section_id = CAST(:sectionId AS uuid))
                  AND (CAST(:operationId AS uuid) IS NULL OR o.id = CAST(:operationId AS uuid))
                  AND (CAST(:productId AS uuid) IS NULL OR pr.id = CAST(:productId AS uuid))
                ORDER BY po.id ASC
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
                        rs.getString("effective_route"),
                        toInstant(rs.getTimestamp("waiting_room_entered_at")),
                        toInstant(rs.getTimestamp("scheduled_at")),
                        rs.getObject("scheduled_operator_id", UUID.class),
                        rs.getObject("scheduled_machine_id", UUID.class)
                ));
    }

    private static Instant toInstant(Timestamp ts) {
        return ts != null ? ts.toInstant() : null;
    }

    @Transactional
    public int scheduleToPending(List<UUID> pieceOperationIds, UUID machineId, UUID operatorId, UUID actorId) {
        if (pieceOperationIds == null || pieceOperationIds.isEmpty() || actorId == null) {
            throw new ValidationException("pieceOperationIds and actorId are required");
        }
        Integer vendorCount = jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM piece_operations po
                JOIN sc_product_template_steps s ON s.id = po.snapshot_step_id
                JOIN operations o ON o.id = s.operation_id
                WHERE po.id = ANY(:ids)
                  AND COALESCE(po.route_type, o.kind) = 'VENDOR'
                """, new MapSqlParameterSource("ids", pieceOperationIds.toArray(new UUID[0])), Integer.class);
        if (vendorCount != null && vendorCount > 0) {
            throw new ValidationException("Vendor-routed operations cannot be scheduled to operators");
        }
        Instant now = Instant.now();
        LocalDate businessDate = LocalDate.now(IST_ZONE);
        int updated = jdbc.update("""
                UPDATE piece_operations
                SET status = 'READY',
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

        if (updated > 0 && operatorId != null) {
            jdbc.update("""
                    INSERT INTO daily_priority_entries (
                        id, priority_date, operator_id, sc_id, sc_product_id, snapshot_step_id, operation_id,
                        priority_rank, target_quantity, status, created_by, created_at, updated_by, updated_at
                    )
                    SELECT DISTINCT
                           gen_random_uuid(),
                           :priorityDate,
                           :operatorId,
                           po.sc_id,
                           p.sc_product_id,
                           po.snapshot_step_id,
                           s.operation_id,
                           COALESCE((
                               SELECT MAX(d2.priority_rank)
                               FROM daily_priority_entries d2
                               WHERE d2.priority_date = :priorityDate
                                 AND d2.operator_id = :operatorId
                                 AND d2.status = 'ACTIVE'
                           ), 0) + ROW_NUMBER() OVER (ORDER BY po.snapshot_step_id),
                           1,
                           'ACTIVE',
                           :actorId,
                           :now,
                           :actorId,
                           :now
                    FROM piece_operations po
                    JOIN pieces p ON p.id = po.piece_id
                    JOIN sc_product_template_steps s ON s.id = po.snapshot_step_id
                    WHERE po.id = ANY(:ids)
                      AND po.scheduled_operator_id = :operatorId
                      AND NOT EXISTS (
                          SELECT 1
                          FROM daily_priority_entries d
                          WHERE d.priority_date = :priorityDate
                            AND d.operator_id = :operatorId
                            AND d.snapshot_step_id = po.snapshot_step_id
                            AND d.status = 'ACTIVE'
                      )
                    """, new MapSqlParameterSource()
                    .addValue("ids", pieceOperationIds.toArray(new UUID[0]))
                    .addValue("priorityDate", Date.valueOf(businessDate))
                    .addValue("operatorId", operatorId)
                    .addValue("actorId", actorId)
                    .addValue("now", Timestamp.from(now)));
        }

        auditService.record(AuditEvent.of(
                AuditAction.UPDATE,
                "piece_operations",
                "waiting_queue_schedule",
                null,
                null,
                Map.of("requestedCount", pieceOperationIds.size(), "scheduledCount", updated),
                "Scheduled waiting piece operations to READY"));
        return updated;
    }

    @Transactional
    public int unschedule(List<UUID> pieceOperationIds, String reason, UUID actorId) {
        if (pieceOperationIds == null || pieceOperationIds.isEmpty() || actorId == null) {
            throw new ValidationException("pieceOperationIds and actorId are required");
        }
        if (reason == null || reason.trim().length() < 10) {
            throw new ValidationException("reason must be at least 10 characters");
        }
        Integer valueCount = jdbc.queryForObject("""
                SELECT COUNT(*) FROM piece_operation_values
                WHERE piece_operation_id = ANY(:ids)
                """, new MapSqlParameterSource("ids", pieceOperationIds.toArray(new UUID[0])), Integer.class);
        if (valueCount != null && valueCount > 0) {
            throw new com.velan.production.shared.error.ConflictException(
                    com.velan.production.shared.error.ErrorCode.ERR_CONFLICT,
                    "Cannot unschedule: operator values already exist; use Reopen");
        }
        int updated = jdbc.update("""
                UPDATE piece_operations
                SET scheduled_at = NULL,
                    scheduled_by = NULL,
                    scheduled_machine_id = NULL,
                    scheduled_operator_id = NULL
                WHERE id = ANY(:ids)
                  AND scheduled_at IS NOT NULL
                  AND status IN ('READY', 'PENDING')
                """, new MapSqlParameterSource("ids", pieceOperationIds.toArray(new UUID[0])));

        if (updated > 0) {
            jdbc.update("""
                    DELETE FROM daily_priority_entries d
                    USING piece_operations po
                    WHERE po.id = ANY(:ids)
                      AND d.snapshot_step_id = po.snapshot_step_id
                      AND d.status = 'ACTIVE'
                    """, new MapSqlParameterSource("ids", pieceOperationIds.toArray(new UUID[0])));
        }

        auditService.record(AuditEvent.of(
                AuditAction.UPDATE,
                "piece_operations",
                "waiting_queue_unschedule",
                null,
                null,
                Map.of("requestedCount", pieceOperationIds.size(), "unscheduledCount", updated, "reason", reason.trim()),
                "Unscheduled piece operations back to waiting hall"));
        return updated;
    }

    @Transactional
    public int reassign(List<UUID> pieceOperationIds, UUID newOperatorId, UUID newMachineId, String reason, UUID actorId) {
        if (pieceOperationIds == null || pieceOperationIds.isEmpty() || newOperatorId == null || actorId == null) {
            throw new ValidationException("pieceOperationIds, newOperatorId, and actorId are required");
        }
        if (reason == null || reason.trim().length() < 10) {
            throw new ValidationException("reason must be at least 10 characters");
        }
        Integer valueCount = jdbc.queryForObject("""
                SELECT COUNT(*) FROM piece_operation_values
                WHERE piece_operation_id = ANY(:ids)
                """, new MapSqlParameterSource("ids", pieceOperationIds.toArray(new UUID[0])), Integer.class);
        if (valueCount != null && valueCount > 0) {
            throw new com.velan.production.shared.error.ConflictException(
                    com.velan.production.shared.error.ErrorCode.ERR_CONFLICT,
                    "Cannot reassign: operator values already exist; use Reopen");
        }
        Instant now = Instant.now();
        LocalDate businessDate = LocalDate.now(IST_ZONE);
        int updated = jdbc.update("""
                UPDATE piece_operations
                SET scheduled_operator_id = :operatorId,
                    scheduled_machine_id = :machineId,
                    scheduled_at = :now,
                    scheduled_by = :actorId
                WHERE id = ANY(:ids)
                  AND scheduled_at IS NOT NULL
                  AND status IN ('READY', 'PENDING')
                """, new MapSqlParameterSource()
                .addValue("ids", pieceOperationIds.toArray(new UUID[0]))
                .addValue("operatorId", newOperatorId)
                .addValue("machineId", newMachineId)
                .addValue("now", Timestamp.from(now))
                .addValue("actorId", actorId));

        if (updated > 0) {
            jdbc.update("""
                    INSERT INTO daily_priority_entries (
                        id, priority_date, operator_id, sc_id, sc_product_id, snapshot_step_id, operation_id,
                        priority_rank, target_quantity, status, created_by, created_at, updated_by, updated_at
                    )
                    SELECT DISTINCT
                           gen_random_uuid(),
                           :priorityDate,
                           :operatorId,
                           po.sc_id,
                           p.sc_product_id,
                           po.snapshot_step_id,
                           s.operation_id,
                           COALESCE((
                               SELECT MAX(d2.priority_rank)
                               FROM daily_priority_entries d2
                               WHERE d2.priority_date = :priorityDate
                                 AND d2.operator_id = :operatorId
                                 AND d2.status = 'ACTIVE'
                           ), 0) + ROW_NUMBER() OVER (ORDER BY po.snapshot_step_id),
                           1,
                           'ACTIVE',
                           :actorId,
                           :now,
                           :actorId,
                           :now
                    FROM piece_operations po
                    JOIN pieces p ON p.id = po.piece_id
                    JOIN sc_product_template_steps s ON s.id = po.snapshot_step_id
                    WHERE po.id = ANY(:ids)
                      AND po.scheduled_operator_id = :operatorId
                      AND NOT EXISTS (
                          SELECT 1
                          FROM daily_priority_entries d
                          WHERE d.priority_date = :priorityDate
                            AND d.operator_id = :operatorId
                            AND d.snapshot_step_id = po.snapshot_step_id
                            AND d.status = 'ACTIVE'
                      )
                    """, new MapSqlParameterSource()
                    .addValue("ids", pieceOperationIds.toArray(new UUID[0]))
                    .addValue("priorityDate", Date.valueOf(businessDate))
                    .addValue("operatorId", newOperatorId)
                    .addValue("actorId", actorId)
                    .addValue("now", Timestamp.from(now)));
        }

        auditService.record(AuditEvent.of(
                AuditAction.UPDATE,
                "piece_operations",
                "waiting_queue_reassign",
                null,
                null,
                Map.of("requestedCount", pieceOperationIds.size(), "reassignedCount", updated, "newOperatorId", newOperatorId, "reason", reason.trim()),
                "Reassigned scheduled piece operations"));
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
            String effectiveRoute,
            Instant waitingRoomEnteredAt,
            Instant scheduledAt,
            UUID scheduledOperatorId,
            UUID scheduledMachineId
    ) {
    }
}
