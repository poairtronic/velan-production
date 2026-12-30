package com.velan.production.execution.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Read-only lookup endpoints powering the redesigned PM Control Center:
 * searchable SC -> Product -> Step / Piece pickers, active scheduled queue
 * for reassign/unschedule, and recent PM intervention history.
 */
@RestController
@RequestMapping("/api/v1/pm/controls")
@Tag(name = "PM Control Center Lookups", description = "Guided selectors and history for PM Operation Controls")
public class PmControlLookupController {

    private final NamedParameterJdbcTemplate jdbc;

    public PmControlLookupController(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/scs")
    @PreAuthorize("@permissions.has('OPERATION_CONTROL') or @permissions.has('PLANNING_MANAGE') or hasRole('ADMIN')")
    @Operation(summary = "List active Size Cards for PM Control Center")
    @Transactional(readOnly = true)
    public List<ScOption> listActiveScs() {
        return jdbc.query("""
                SELECT sh.id,
                       sh.sc_number,
                       COALESCE(po.po_number, '') AS po_number,
                       COUNT(DISTINCT sp.id) AS product_count,
                       COUNT(DISTINCT p.id) AS piece_count
                FROM sc_headers sh
                LEFT JOIN purchase_orders po ON po.id = sh.po_id
                LEFT JOIN sc_products sp ON sp.sc_id = sh.id
                LEFT JOIN pieces p ON p.sc_id = sh.id
                WHERE sh.status = 'ACTIVE'
                GROUP BY sh.id, sh.sc_number, po.po_number
                ORDER BY sh.sc_number ASC
                """,
                (rs, i) -> new ScOption(
                        rs.getObject("id", UUID.class),
                        rs.getString("sc_number"),
                        rs.getString("po_number"),
                        rs.getInt("product_count"),
                        rs.getInt("piece_count")));
    }

    @GetMapping("/scs/{scId}/products")
    @PreAuthorize("@permissions.has('OPERATION_CONTROL') or @permissions.has('PLANNING_MANAGE') or hasRole('ADMIN')")
    @Operation(summary = "List product lines for an active Size Card")
    @Transactional(readOnly = true)
    public List<ScProductOption> listProducts(@PathVariable UUID scId) {
        return jdbc.query("""
                SELECT sp.id AS sc_product_id,
                       sp.product_id,
                       COALESCE(prod.name, 'Product') AS product_name,
                       COUNT(DISTINCT p.id) AS piece_count,
                       COUNT(DISTINCT s.id) FILTER (
                           WHERE s.scoped_piece_id IS NULL AND s.node_type IN ('OPERATION', 'QC')
                       ) AS step_count
                FROM sc_products sp
                LEFT JOIN products prod ON prod.id = sp.product_id
                LEFT JOIN pieces p ON p.sc_product_id = sp.id
                LEFT JOIN sc_product_template_steps s ON s.sc_product_id = sp.id
                WHERE sp.sc_id = :scId
                GROUP BY sp.id, sp.product_id, prod.name
                ORDER BY product_name ASC
                """,
                new MapSqlParameterSource("scId", scId),
                (rs, i) -> new ScProductOption(
                        rs.getObject("sc_product_id", UUID.class),
                        rs.getObject("product_id", UUID.class),
                        rs.getString("product_name"),
                        rs.getInt("piece_count"),
                        rs.getInt("step_count")));
    }

    @GetMapping("/sc-products/{scProductId}/steps")
    @PreAuthorize("@permissions.has('OPERATION_CONTROL') or @permissions.has('PLANNING_MANAGE') or hasRole('ADMIN')")
    @Operation(summary = "List ordered template steps and live status eligibility for a product line")
    @Transactional(readOnly = true)
    public List<StepOption> listSteps(@PathVariable UUID scProductId) {
        return jdbc.query("""
                SELECT s.id AS snapshot_step_id,
                       s.step_order,
                       s.node_type,
                       s.operation_id,
                       COALESCE(o.name, s.node_type) AS operation_name,
                       COALESCE(o.kind, '') AS operation_kind,
                       s.is_extra_process,
                       s.scoped_piece_id,
                       COUNT(po.id) FILTER (WHERE po.status IN ('PENDING', 'WAITING', 'READY')) AS bypassable_count,
                       COUNT(po.id) FILTER (WHERE po.status IN ('PASSED', 'CONCESSION_ACCEPTED', 'BYPASSED')) AS reopenable_count,
                       COUNT(po.id) FILTER (WHERE po.status = 'PENDING') AS pending_count,
                       COUNT(po.id) FILTER (WHERE po.status NOT IN ('SUPERSEDED', 'CANCELLED')) AS total_piece_ops,
                       COUNT(po.id) FILTER (WHERE po.status NOT IN ('PENDING', 'SUPERSEDED', 'CANCELLED')) AS started_count
                FROM sc_product_template_steps s
                LEFT JOIN operations o ON o.id = s.operation_id
                LEFT JOIN piece_operations po ON po.snapshot_step_id = s.id
                WHERE s.sc_product_id = :scProductId
                  AND s.scoped_piece_id IS NULL
                  AND s.node_type IN ('OPERATION', 'QC')
                GROUP BY s.id, s.step_order, s.node_type, s.operation_id, o.name, o.kind, s.is_extra_process, s.scoped_piece_id
                ORDER BY s.step_order ASC, s.id ASC
                """,
                new MapSqlParameterSource("scProductId", scProductId),
                (rs, i) -> {
                    int total = rs.getInt("total_piece_ops");
                    int started = rs.getInt("started_count");
                    boolean canResequence = started == 0 && total >= 0;
                    return new StepOption(
                            rs.getObject("snapshot_step_id", UUID.class),
                            rs.getInt("step_order"),
                            rs.getString("node_type"),
                            rs.getObject("operation_id", UUID.class),
                            rs.getString("operation_name"),
                            rs.getString("operation_kind"),
                            rs.getBoolean("is_extra_process"),
                            rs.getInt("bypassable_count"),
                            rs.getInt("reopenable_count"),
                            rs.getInt("pending_count"),
                            total,
                            canResequence);
                });
    }

    @GetMapping("/sc-products/{scProductId}/pieces")
    @PreAuthorize("@permissions.has('OPERATION_CONTROL') or @permissions.has('PLANNING_MANAGE') or hasRole('ADMIN')")
    @Operation(summary = "List pieces for a product line, optionally with their latest status on a given step")
    @Transactional(readOnly = true)
    public List<PieceOption> listPieces(
            @PathVariable UUID scProductId,
            @RequestParam(required = false) UUID snapshotStepId) {
        return jdbc.query("""
                SELECT p.id AS piece_id,
                       p.serial_number,
                       p.status AS piece_status,
                       latest_po.id AS piece_op_id,
                       latest_po.status AS op_status,
                       COALESCE(u.name, '') AS operator_name
                FROM pieces p
                LEFT JOIN LATERAL (
                    SELECT po.id, po.status, po.scheduled_operator_id
                    FROM piece_operations po
                    WHERE po.piece_id = p.id
                      AND (CAST(:snapshotStepId AS UUID) IS NULL OR po.snapshot_step_id = CAST(:snapshotStepId AS UUID))
                      AND po.status NOT IN ('SUPERSEDED', 'CANCELLED')
                    ORDER BY po.attempt_no DESC
                    LIMIT 1
                ) latest_po ON TRUE
                LEFT JOIN users u ON u.id = latest_po.scheduled_operator_id
                WHERE p.sc_product_id = :scProductId
                ORDER BY p.serial_number ASC
                """,
                new MapSqlParameterSource()
                        .addValue("scProductId", scProductId)
                        .addValue("snapshotStepId", snapshotStepId),
                (rs, i) -> new PieceOption(
                        rs.getObject("piece_id", UUID.class),
                        rs.getString("serial_number"),
                        rs.getString("piece_status"),
                        rs.getObject("piece_op_id", UUID.class),
                        rs.getString("op_status"),
                        rs.getString("operator_name")));
    }

    @GetMapping("/operations")
    @PreAuthorize("@permissions.has('OPERATION_CONTROL') or @permissions.has('PLANNING_MANAGE') or hasRole('ADMIN')")
    @Operation(summary = "List active IN_HOUSE and QC operations eligible for Add Ad-Hoc")
    @Transactional(readOnly = true)
    public List<MasterOpOption> listEligibleOperations() {
        return jdbc.query("""
                SELECT id, code, name, kind
                FROM operations
                WHERE active = TRUE AND kind IN ('IN_HOUSE', 'QC')
                ORDER BY name ASC
                """,
                (rs, i) -> new MasterOpOption(
                        rs.getObject("id", UUID.class),
                        rs.getString("code"),
                        rs.getString("name"),
                        rs.getString("kind")));
    }

    @GetMapping("/scheduled")
    @PreAuthorize("@permissions.has('OPERATION_CONTROL') or @permissions.has('PLANNING_MANAGE') or hasRole('ADMIN')")
    @Operation(summary = "List currently scheduled READY/OPENED piece operations for reassign or unschedule")
    @Transactional(readOnly = true)
    public List<ScheduledItem> listScheduled(
            @RequestParam(required = false) UUID scId,
            @RequestParam(required = false) UUID operatorId) {
        return jdbc.query("""
                SELECT po.id AS piece_op_id,
                       po.sc_id,
                       sh.sc_number,
                       COALESCE(prod.name, '—') AS product_name,
                       p.serial_number,
                       o.name AS operation_name,
                       po.scheduled_operator_id AS operator_id,
                       COALESCE(u.name, '—') AS operator_name,
                       po.scheduled_machine_id AS machine_id,
                       COALESCE(m.name, '—') AS machine_name,
                       po.status,
                       po.scheduled_at
                FROM piece_operations po
                JOIN pieces p ON p.id = po.piece_id
                JOIN sc_headers sh ON sh.id = po.sc_id
                JOIN sc_product_template_steps s ON s.id = po.snapshot_step_id
                JOIN operations o ON o.id = s.operation_id
                LEFT JOIN sc_products sp ON sp.id = p.sc_product_id
                LEFT JOIN products prod ON prod.id = sp.product_id
                LEFT JOIN users u ON u.id = po.scheduled_operator_id
                LEFT JOIN machines m ON m.id = po.scheduled_machine_id
                WHERE po.status IN ('READY', 'OPENED')
                  AND po.scheduled_operator_id IS NOT NULL
                  AND (CAST(:scId AS UUID) IS NULL OR po.sc_id = CAST(:scId AS UUID))
                  AND (CAST(:operatorId AS UUID) IS NULL OR po.scheduled_operator_id = CAST(:operatorId AS UUID))
                ORDER BY po.scheduled_at DESC NULLS LAST, sh.sc_number ASC, p.serial_number ASC
                LIMIT 250
                """,
                new MapSqlParameterSource()
                        .addValue("scId", scId)
                        .addValue("operatorId", operatorId),
                (rs, i) -> {
                    Timestamp ts = rs.getTimestamp("scheduled_at");
                    return new ScheduledItem(
                            rs.getObject("piece_op_id", UUID.class),
                            rs.getObject("sc_id", UUID.class),
                            rs.getString("sc_number"),
                            rs.getString("product_name"),
                            rs.getString("serial_number"),
                            rs.getString("operation_name"),
                            rs.getObject("operator_id", UUID.class),
                            rs.getString("operator_name"),
                            rs.getObject("machine_id", UUID.class),
                            rs.getString("machine_name"),
                            rs.getString("status"),
                            ts == null ? null : ts.toInstant());
                });
    }

    @GetMapping("/options")
    @PreAuthorize("@permissions.has('OPERATION_CONTROL') or @permissions.has('PLANNING_MANAGE') or hasRole('ADMIN')")
    @Operation(summary = "List active operators and machines for reassignment")
    @Transactional(readOnly = true)
    public ReassignOptions listReassignOptions() {
        List<NamedOption> operators = jdbc.query("""
                SELECT DISTINCT u.id, u.name AS label
                FROM users u
                JOIN user_roles ur ON ur.user_id = u.id
                JOIN roles r ON r.id = ur.role_id
                WHERE u.active = TRUE AND u.deleted_at IS NULL AND r.name IN ('OPERATOR', 'QC', 'PM')
                ORDER BY u.name ASC
                """,
                (rs, i) -> new NamedOption(rs.getObject("id", UUID.class), rs.getString("label")));
        List<NamedOption> machines = jdbc.query("""
                SELECT id, name AS label
                FROM machines
                WHERE active = TRUE
                ORDER BY name ASC
                """,
                (rs, i) -> new NamedOption(rs.getObject("id", UUID.class), rs.getString("label")));
        return new ReassignOptions(operators, machines);
    }

    @GetMapping("/history")
    @PreAuthorize("@permissions.has('OPERATION_CONTROL') or @permissions.has('PLANNING_MANAGE') or hasRole('ADMIN')")
    @Operation(summary = "Recent PM operation control interventions from audit_logs")
    @Transactional(readOnly = true)
    public List<InterventionRow> listHistory() {
        return jdbc.query("""
                SELECT a.id,
                       a.action,
                       a.entity_type,
                       a.entity_id,
                       COALESCE(u.name, a.actor_role, 'System') AS actor_name,
                       a.actor_role,
                       a.details::text AS details_json,
                       a.created_at
                FROM audit_logs a
                LEFT JOIN users u ON u.id = a.actor_id
                WHERE a.action IN ('BYPASS', 'REOPEN', 'ADD_OPERATION', 'RESEQUENCE', 'REASSIGNMENT')
                ORDER BY a.created_at DESC
                LIMIT 100
                """,
                (rs, i) -> new InterventionRow(
                        rs.getObject("id", UUID.class),
                        rs.getString("action"),
                        rs.getString("entity_type"),
                        rs.getString("entity_id"),
                        rs.getString("actor_name"),
                        rs.getString("actor_role"),
                        rs.getString("details_json"),
                        rs.getTimestamp("created_at").toInstant()));
    }

    public record ScOption(UUID id, String scNumber, String poNumber, int productCount, int pieceCount) {}
    public record ScProductOption(UUID scProductId, UUID productId, String productName, int pieceCount, int stepCount) {}
    public record StepOption(
            UUID snapshotStepId,
            int stepOrder,
            String nodeType,
            UUID operationId,
            String operationName,
            String operationKind,
            boolean extraProcess,
            int bypassableCount,
            int reopenableCount,
            int pendingCount,
            int totalPieceOps,
            boolean canResequence) {}
    public record PieceOption(
            UUID pieceId,
            String serialNumber,
            String pieceStatus,
            UUID pieceOpId,
            String opStatus,
            String operatorName) {}
    public record MasterOpOption(UUID id, String code, String name, String kind) {}
    public record ScheduledItem(
            UUID pieceOpId,
            UUID scId,
            String scNumber,
            String productName,
            String serialNumber,
            String operationName,
            UUID operatorId,
            String operatorName,
            UUID machineId,
            String machineName,
            String status,
            Instant scheduledAt) {}
    public record NamedOption(UUID id, String label) {}
    public record ReassignOptions(List<NamedOption> operators, List<NamedOption> machines) {}
    public record InterventionRow(
            UUID id,
            String action,
            String entityType,
            String entityId,
            String actorName,
            String actorRole,
            String detailsJson,
            Instant createdAt) {}
}
