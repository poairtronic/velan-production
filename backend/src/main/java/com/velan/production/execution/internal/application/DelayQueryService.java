package com.velan.production.execution.internal.application;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DelayQueryService {

    private final NamedParameterJdbcTemplate jdbc;

    public DelayQueryService(ObjectProvider<NamedParameterJdbcTemplate> jdbcProvider) {
        this.jdbc = jdbcProvider != null ? jdbcProvider.getIfAvailable() : null;
    }

    @Transactional(readOnly = true)
    public DelaySummaryResponse getSummary() {
        List<PieceOpDelayRow> open = listPieceOperations(null, null, null, null, "OPEN", null, null, 0, 5000).items();
        long scCount = open.stream().map(r -> r.scId()).distinct().count();
        Integer withoutTarget = jdbc.queryForObject("""
                SELECT COUNT(DISTINCT o.id)
                FROM operations o
                WHERE o.active = TRUE AND o.target_days IS NULL
                """, new MapSqlParameterSource(), Integer.class);
        return new DelaySummaryResponse((int) scCount, open.size(), withoutTarget != null ? withoutTarget : 0);
    }

    @Transactional(readOnly = true)
    public List<ScDelayRow> listDelayedScs(
            UUID scId, UUID scProductId, UUID operationId, UUID operatorId, String status, LocalDate fromDate, LocalDate toDate) {
        List<PieceOpDelayRow> ops = listPieceOperations(scId, scProductId, operationId, operatorId, status, fromDate, toDate, 0, 5000).items();
        Map<UUID, List<PieceOpDelayRow>> bySc = new LinkedHashMap<>();
        for (PieceOpDelayRow op : ops) {
            bySc.computeIfAbsent(op.scId(), k -> new ArrayList<>()).add(op);
        }
        List<ScDelayRow> result = new ArrayList<>();
        for (Map.Entry<UUID, List<PieceOpDelayRow>> entry : bySc.entrySet()) {
            List<PieceOpDelayRow> list = entry.getValue();
            PieceOpDelayRow first = list.get(0);
            DelayCalculator.ScDelayAggregate agg = DelayCalculator.aggregateSc(
                    list.stream()
                            .map(r -> new DelayCalculator.OpDelaySample(r.operationName(), r.daysOver(), r.waitingRoomEnteredAt()))
                            .toList());
            result.add(new ScDelayRow(
                    first.scId(),
                    first.scNumber(),
                    first.customerName(),
                    first.poNumber(),
                    list.size(),
                    agg.worstOperationName(),
                    agg.maxDaysOver(),
                    agg.oldestWaitingSince()));
        }
        return result;
    }

    @Transactional(readOnly = true)
    public PagedDelayResponse listPieceOperations(
            UUID scId,
            UUID scProductId,
            UUID operationId,
            UUID operatorId,
            String status,
            LocalDate fromDate,
            LocalDate toDate,
            int page,
            int size) {
        boolean completedLateMode = "COMPLETED_LATE".equalsIgnoreCase(status);
        String statusFilter = completedLateMode
                ? " po.status IN ('PASSED', 'CONCESSION_ACCEPTED', 'BYPASSED', 'RESOLVED_BY_EXTRA', 'RESOLVED_BY_RETURN') "
                : " po.status IN ('WAITING', 'READY', 'OPENED', 'QC_PENDING', 'FAILED') ";

        List<PieceOpDelayRow> raw = jdbc.query("""
                SELECT sh.id AS sc_id,
                       sh.sc_number,
                       COALESCE(po_hdr.po_number, '') AS customer_name,
                       COALESCE(po_hdr.po_number, '') AS po_number,
                       sp.id AS sc_product_id,
                       pr.name AS product_name,
                       p.id AS piece_id,
                       p.serial_number,
                       o.id AS operation_id,
                       o.name AS operation_name,
                       CASE
    WHEN po.route_type IS NOT NULL THEN po.route_type
    WHEN po.vendor_mark_id IS NOT NULL OR po.vendor_dc_tracker_id IS NOT NULL THEN 'VENDOR'
    WHEN po.daily_priority_entry_id IS NOT NULL OR po.scheduled_operator_id IS NOT NULL THEN 'IN_HOUSE'
    ELSE o.kind
END AS route_type,
                       po.waiting_room_entered_at,
                       po.scheduled_operator_id,
                       COALESCE(u.name, u.employee_id, '') AS operator_name,
                       po.scheduled_at,
                       po.completed_at,
                       (SELECT MAX(qi.inspected_at) FROM qc_inspections qi WHERE qi.piece_operation_id = po.id) AS qc_passed_at,
                       o.target_days,
                       po.status
                FROM piece_operations po
                JOIN pieces p ON p.id = po.piece_id
                JOIN sc_products sp ON sp.id = p.sc_product_id
                JOIN products pr ON pr.id = sp.product_id
                JOIN sc_headers sh ON sh.id = sp.sc_id
                LEFT JOIN purchase_orders po_hdr ON po_hdr.id = sh.po_id
                JOIN sc_product_template_steps s ON s.id = po.snapshot_step_id
                JOIN operations o ON o.id = s.operation_id
                LEFT JOIN users u ON u.id = po.scheduled_operator_id
                WHERE po.waiting_room_entered_at IS NOT NULL
                  AND o.target_days IS NOT NULL
                  AND """ + statusFilter + """
                  AND (CAST(:scId AS uuid) IS NULL OR sh.id = CAST(:scId AS uuid))
                  AND (CAST(:scProductId AS uuid) IS NULL OR sp.id = CAST(:scProductId AS uuid))
                  AND (CAST(:operationId AS uuid) IS NULL OR o.id = CAST(:operationId AS uuid))
                  AND (CAST(:operatorId AS uuid) IS NULL OR po.scheduled_operator_id = CAST(:operatorId AS uuid))
                  AND (CAST(:fromDate AS date) IS NULL OR DATE(po.waiting_room_entered_at AT TIME ZONE 'Asia/Kolkata') >= CAST(:fromDate AS date))
                  AND (CAST(:toDate AS date) IS NULL OR DATE(po.waiting_room_entered_at AT TIME ZONE 'Asia/Kolkata') <= CAST(:toDate AS date))
                ORDER BY po.waiting_room_entered_at ASC
                """, new MapSqlParameterSource()
                .addValue("scId", scId)
                .addValue("scProductId", scProductId)
                .addValue("operationId", operationId)
                .addValue("operatorId", operatorId)
                .addValue("fromDate", fromDate != null ? Date.valueOf(fromDate) : null)
                .addValue("toDate", toDate != null ? Date.valueOf(toDate) : null),
                (rs, i) -> {
                    Instant enteredAt = toInstant(rs.getTimestamp("waiting_room_entered_at"));
                    Instant qcPassedAt = toInstant(rs.getTimestamp("qc_passed_at"));
                    Instant completedAt = toInstant(rs.getTimestamp("completed_at"));
                    Instant resolvedAt = completedLateMode ? qcPassedAt : null;
                    Integer targetDays = (Integer) rs.getObject("target_days");
                    DelayCalculator.DelayResult calc = DelayCalculator.calculate(
                            enteredAt, resolvedAt, completedLateMode, targetDays, Instant.now());
                    return new PieceOpDelayRow(
                            rs.getObject("sc_id", UUID.class),
                            rs.getString("sc_number"),
                            rs.getString("customer_name"),
                            rs.getString("po_number"),
                            rs.getObject("sc_product_id", UUID.class),
                            rs.getString("product_name"),
                            rs.getObject("piece_id", UUID.class),
                            rs.getString("serial_number"),
                            rs.getObject("operation_id", UUID.class),
                            rs.getString("operation_name"),
                            rs.getString("route_type"),
                            enteredAt,
                            rs.getObject("scheduled_operator_id", UUID.class),
                            rs.getString("operator_name"),
                            toInstant(rs.getTimestamp("scheduled_at")),
                            completedAt,
                            targetDays,
                            calc.daysOver(),
                            calc.state().name());
                });

        List<PieceOpDelayRow> filtered = raw.stream()
                .filter(r -> completedLateMode
                        ? DelayCalculator.DelayState.COMPLETED_LATE.name().equals(r.delayState())
                        : DelayCalculator.DelayState.DELAYED_OPEN.name().equals(r.delayState()))
                .toList();

        int safePage = Math.max(0, page);
        int safeSize = Math.min(Math.max(1, size), 200);
        int fromIdx = Math.min(safePage * safeSize, filtered.size());
        int toIdx = Math.min(fromIdx + safeSize, filtered.size());
        return new PagedDelayResponse(filtered.subList(fromIdx, toIdx), safePage, safeSize, filtered.size());
    }

    private static Instant toInstant(Timestamp ts) {
        return ts != null ? ts.toInstant() : null;
    }

    public record DelaySummaryResponse(int delayedScCount, int delayedPieceOperationCount, int operationsWithoutTargetDays) {
    }

    public record ScDelayRow(
            UUID scId,
            String scNumber,
            String customerName,
            String poNumber,
            int delayedOperationsCount,
            String worstOperationName,
            int maxDaysOver,
            Instant oldestWaitingSince) {
    }

    public record PieceOpDelayRow(
            UUID scId,
            String scNumber,
            String customerName,
            String poNumber,
            UUID scProductId,
            String productName,
            UUID pieceId,
            String serialNumber,
            UUID operationId,
            String operationName,
            String routeType,
            Instant waitingRoomEnteredAt,
            UUID scheduledOperatorId,
            String operatorName,
            Instant scheduledAt,
            Instant completedAt,
            Integer targetDays,
            int daysOver,
            String delayState) {
    }

    public record PagedDelayResponse(List<PieceOpDelayRow> items, int page, int size, int totalElements) {
    }
}
