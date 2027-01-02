package com.velan.production.execution.internal.application;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Read-only production tracking & scheduling analytics service powering the
 * redesigned Schedule & Forecast module: operator assigned/completed/left-over
 * (date-wise, operator-wise, weekly-wise), unassigned waiting hall, dispatched
 * vendor marks, and pending vendor QC.
 */
@Service
public class ProductionTrackingService {

    public static final ZoneId IST_ZONE = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter WEEK_FMT = DateTimeFormatter.ofPattern("dd MMM");

    private final NamedParameterJdbcTemplate jdbc;

    public ProductionTrackingService(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record TrackingFilter(
            LocalDate fromDate,
            LocalDate toDate,
            UUID scId,
            UUID productId,
            UUID operationId,
            UUID operatorId,
            UUID vendorId) {

        public TrackingFilter normalized() {
            LocalDate today = LocalDate.now(IST_ZONE);
            LocalDate effTo = toDate != null ? toDate : today;
            LocalDate effFrom = fromDate != null ? fromDate : effTo.minusDays(13);
            if (effFrom.isAfter(effTo)) {
                LocalDate tmp = effFrom;
                effFrom = effTo;
                effTo = tmp;
            }
            return new TrackingFilter(effFrom, effTo, scId, productId, operationId, operatorId, vendorId);
        }
    }

    private static final String ASSIGNED_BASE_CTE = """
            WITH assigned_ops AS (
                SELECT
                    po.id AS piece_op_id,
                    po.piece_id,
                    p.serial_number,
                    po.sc_id,
                    sh.sc_number,
                    sp.product_id,
                    COALESCE(prod.name, '—') AS product_name,
                    s.operation_id,
                    o.name AS operation_name,
                    COALESCE(d.operator_id, po.scheduled_operator_id) AS operator_id,
                    COALESCE(u.name, 'Unassigned') AS operator_name,
                    COALESCE(dept.name, '—') AS department_name,
                    COALESCE(d.priority_date, DATE(po.scheduled_at AT TIME ZONE 'Asia/Kolkata')) AS work_date,
                    po.status,
                    CASE
                        WHEN po.status IN ('QC_PENDING', 'QC_IN_PROGRESS', 'PASSED', 'CONCESSION_ACCEPTED', 'BYPASSED', 'RESOLVED_BY_EXTRA', 'RESOLVED_BY_RETURN')
                        THEN 'COMPLETED'
                        ELSE 'LEFT_OVER'
                    END AS bucket
                FROM piece_operations po
                JOIN pieces p ON p.id = po.piece_id
                JOIN sc_headers sh ON sh.id = po.sc_id
                JOIN sc_product_template_steps s ON s.id = po.snapshot_step_id
                JOIN operations o ON o.id = s.operation_id
                LEFT JOIN sc_products sp ON sp.id = p.sc_product_id
                LEFT JOIN products prod ON prod.id = sp.product_id
                LEFT JOIN daily_priority_entries d ON d.id = po.daily_priority_entry_id AND d.status IN ('ACTIVE', 'DONE') AND d.is_released = TRUE
                LEFT JOIN users u ON u.id = COALESCE(d.operator_id, po.scheduled_operator_id)
                LEFT JOIN departments dept ON dept.id = u.department_id
                WHERE po.status NOT IN ('SUPERSEDED', 'CANCELLED')
                  AND (d.id IS NOT NULL OR (po.scheduled_operator_id IS NOT NULL AND po.scheduled_at IS NOT NULL AND NOT EXISTS (
                      SELECT 1 FROM daily_priority_entries d_unrel
                       WHERE d_unrel.id = po.daily_priority_entry_id AND d_unrel.is_released = FALSE
                  )))
                  AND COALESCE(d.priority_date, DATE(po.scheduled_at AT TIME ZONE 'Asia/Kolkata')) BETWEEN :fromDate AND :toDate
                  AND (CAST(:scId AS UUID) IS NULL OR po.sc_id = CAST(:scId AS UUID))
                  AND (CAST(:productId AS UUID) IS NULL OR sp.product_id = CAST(:productId AS UUID))
                  AND (CAST(:operationId AS UUID) IS NULL OR s.operation_id = CAST(:operationId AS UUID))
                  AND (CAST(:operatorId AS UUID) IS NULL OR COALESCE(d.operator_id, po.scheduled_operator_id) = CAST(:operatorId AS UUID))
            )
            """;

    @Transactional(readOnly = true)
    public OverviewResponse getOverview(TrackingFilter rawFilter) {
        TrackingFilter f = rawFilter.normalized();
        MapSqlParameterSource params = baseParams(f);

        StageTotals operatorTotals = jdbc.queryForObject(
                ASSIGNED_BASE_CTE + """
                SELECT
                    COUNT(DISTINCT piece_id) AS assigned_pieces,
                    COUNT(*) AS assigned_ops,
                    COUNT(DISTINCT CASE WHEN bucket = 'COMPLETED' THEN piece_id END) AS completed_pieces,
                    COUNT(*) FILTER (WHERE bucket = 'COMPLETED') AS completed_ops,
                    COUNT(DISTINCT CASE WHEN bucket = 'LEFT_OVER' THEN piece_id END) AS left_over_pieces,
                    COUNT(*) FILTER (WHERE bucket = 'LEFT_OVER') AS left_over_ops
                FROM assigned_ops
                """,
                params,
                (rs, i) -> new StageTotals(
                        rs.getLong("assigned_pieces"),
                        rs.getLong("assigned_ops"),
                        rs.getLong("completed_pieces"),
                        rs.getLong("completed_ops"),
                        rs.getLong("left_over_pieces"),
                        rs.getLong("left_over_ops")));

        CountPair waitingHall = jdbc.queryForObject("""
                SELECT
                    COUNT(DISTINCT po.piece_id) AS pieces,
                    COUNT(*) AS ops
                FROM piece_operations po
                JOIN pieces p ON p.id = po.piece_id
                JOIN sc_product_template_steps s ON s.id = po.snapshot_step_id
                LEFT JOIN sc_products sp ON sp.id = p.sc_product_id
                WHERE po.status = 'WAITING'
                  AND po.scheduled_operator_id IS NULL
                  AND po.vendor_mark_id IS NULL
                  AND po.daily_priority_entry_id IS NULL
                  AND (CAST(:scId AS UUID) IS NULL OR po.sc_id = CAST(:scId AS UUID))
                  AND (CAST(:productId AS UUID) IS NULL OR sp.product_id = CAST(:productId AS UUID))
                  AND (CAST(:operationId AS UUID) IS NULL OR s.operation_id = CAST(:operationId AS UUID))
                """,
                params,
                (rs, i) -> new CountPair(rs.getLong("pieces"), rs.getLong("ops")));

        VendorTotals vendorTotals = jdbc.queryForObject("""
                SELECT
                    COALESCE(SUM(CASE WHEN vm.status IN ('AT_VENDOR', 'PARTIALLY_RETURNED')
                                      THEN GREATEST(vm.dc_linked_quantity - vm.returned_quantity, 0)
                                      ELSE 0 END), 0) AS dispatched_unreturned_qty,
                    COALESCE(SUM(CASE WHEN vm.status IN ('WAITING_FOR_DC', 'AT_VENDOR', 'PARTIALLY_RETURNED')
                                      THEN GREATEST(vm.quantity - vm.dc_linked_quantity - vm.cancelled_quantity, 0)
                                      ELSE 0 END), 0) AS waiting_for_dc_qty,
                    COUNT(*) FILTER (WHERE vm.status IN ('AT_VENDOR', 'PARTIALLY_RETURNED')) AS active_marks,
                    COALESCE(SUM(COALESCE(vm.rm_qc_pending_qty, 0)), 0) AS rm_qc_pending_qty
                FROM vendor_marks vm
                LEFT JOIN sc_products sp ON sp.id = vm.sc_product_id
                WHERE vm.status <> 'CANCELLED'
                  AND (CAST(:scId AS UUID) IS NULL OR vm.sc_id = CAST(:scId AS UUID))
                  AND (CAST(:productId AS UUID) IS NULL OR sp.product_id = CAST(:productId AS UUID))
                  AND (CAST(:operationId AS UUID) IS NULL OR vm.operation_id = CAST(:operationId AS UUID))
                  AND (CAST(:vendorId AS UUID) IS NULL OR vm.vendor_id = CAST(:vendorId AS UUID))
                """,
                params,
                (rs, i) -> new VendorTotals(
                        rs.getLong("dispatched_unreturned_qty"),
                        rs.getLong("waiting_for_dc_qty"),
                        rs.getLong("active_marks"),
                        rs.getLong("rm_qc_pending_qty")));

        CountPair vendorQcPieceOps = jdbc.queryForObject("""
                SELECT
                    COUNT(DISTINCT po.piece_id) AS pieces,
                    COUNT(*) AS ops
                FROM piece_operations po
                JOIN pieces p ON p.id = po.piece_id
                JOIN sc_product_template_steps s ON s.id = po.snapshot_step_id
                LEFT JOIN sc_products sp ON sp.id = p.sc_product_id
                LEFT JOIN vendor_marks vm ON vm.id = po.vendor_mark_id
                WHERE po.vendor_mark_id IS NOT NULL
                  AND po.status IN ('QC_PENDING', 'QC_IN_PROGRESS')
                  AND (CAST(:scId AS UUID) IS NULL OR po.sc_id = CAST(:scId AS UUID))
                  AND (CAST(:productId AS UUID) IS NULL OR sp.product_id = CAST(:productId AS UUID))
                  AND (CAST(:operationId AS UUID) IS NULL OR s.operation_id = CAST(:operationId AS UUID))
                  AND (CAST(:vendorId AS UUID) IS NULL OR vm.vendor_id = CAST(:vendorId AS UUID))
                """,
                params,
                (rs, i) -> new CountPair(rs.getLong("pieces"), rs.getLong("ops")));

        List<OperationBreakdownRow> breakdown = jdbc.query(
                ASSIGNED_BASE_CTE + """
                , wh AS (
                    SELECT s.operation_id, o.name AS operation_name,
                           COUNT(DISTINCT po.piece_id) AS wh_pieces,
                           COUNT(*) AS wh_ops
                    FROM piece_operations po
                    JOIN pieces p ON p.id = po.piece_id
                    JOIN sc_product_template_steps s ON s.id = po.snapshot_step_id
                    JOIN operations o ON o.id = s.operation_id
                    LEFT JOIN sc_products sp ON sp.id = p.sc_product_id
                    WHERE po.status = 'WAITING'
                      AND po.scheduled_operator_id IS NULL
                      AND po.vendor_mark_id IS NULL
                      AND po.daily_priority_entry_id IS NULL
                      AND (CAST(:scId AS UUID) IS NULL OR po.sc_id = CAST(:scId AS UUID))
                      AND (CAST(:productId AS UUID) IS NULL OR sp.product_id = CAST(:productId AS UUID))
                      AND (CAST(:operationId AS UUID) IS NULL OR s.operation_id = CAST(:operationId AS UUID))
                    GROUP BY s.operation_id, o.name
                ),
                vm_agg AS (
                    SELECT vm.operation_id, o.name AS operation_name,
                           COALESCE(SUM(CASE WHEN vm.status IN ('AT_VENDOR', 'PARTIALLY_RETURNED')
                                             THEN GREATEST(vm.dc_linked_quantity - vm.returned_quantity, 0)
                                             ELSE 0 END), 0) AS sent_qty,
                           COALESCE(SUM(COALESCE(vm.rm_qc_pending_qty, 0)), 0) AS rm_qc_qty
                    FROM vendor_marks vm
                    JOIN operations o ON o.id = vm.operation_id
                    LEFT JOIN sc_products sp ON sp.id = vm.sc_product_id
                    WHERE vm.status <> 'CANCELLED'
                      AND (CAST(:scId AS UUID) IS NULL OR vm.sc_id = CAST(:scId AS UUID))
                      AND (CAST(:productId AS UUID) IS NULL OR sp.product_id = CAST(:productId AS UUID))
                      AND (CAST(:operationId AS UUID) IS NULL OR vm.operation_id = CAST(:operationId AS UUID))
                      AND (CAST(:vendorId AS UUID) IS NULL OR vm.vendor_id = CAST(:vendorId AS UUID))
                    GROUP BY vm.operation_id, o.name
                ),
                vqc AS (
                    SELECT s.operation_id, o.name AS operation_name,
                           COUNT(*) AS vqc_ops
                    FROM piece_operations po
                    JOIN pieces p ON p.id = po.piece_id
                    JOIN sc_product_template_steps s ON s.id = po.snapshot_step_id
                    JOIN operations o ON o.id = s.operation_id
                    LEFT JOIN sc_products sp ON sp.id = p.sc_product_id
                    LEFT JOIN vendor_marks vm ON vm.id = po.vendor_mark_id
                    WHERE po.vendor_mark_id IS NOT NULL
                      AND po.status IN ('QC_PENDING', 'QC_IN_PROGRESS')
                      AND (CAST(:scId AS UUID) IS NULL OR po.sc_id = CAST(:scId AS UUID))
                      AND (CAST(:productId AS UUID) IS NULL OR sp.product_id = CAST(:productId AS UUID))
                      AND (CAST(:operationId AS UUID) IS NULL OR s.operation_id = CAST(:operationId AS UUID))
                      AND (CAST(:vendorId AS UUID) IS NULL OR vm.vendor_id = CAST(:vendorId AS UUID))
                    GROUP BY s.operation_id, o.name
                ),
                ao AS (
                    SELECT operation_id, operation_name,
                           COUNT(DISTINCT piece_id) AS assigned_pieces,
                           COUNT(*) AS assigned_ops,
                           COUNT(*) FILTER (WHERE bucket = 'COMPLETED') AS completed_ops,
                           COUNT(*) FILTER (WHERE bucket = 'LEFT_OVER') AS left_over_ops
                    FROM assigned_ops
                    GROUP BY operation_id, operation_name
                ),
                all_ops AS (
                    SELECT operation_id, operation_name FROM ao
                    UNION SELECT operation_id, operation_name FROM wh
                    UNION SELECT operation_id, operation_name FROM vm_agg
                    UNION SELECT operation_id, operation_name FROM vqc
                )
                SELECT
                    ao_all.operation_id,
                    ao_all.operation_name,
                    COALESCE(ao.assigned_pieces, 0) AS assigned_pieces,
                    COALESCE(ao.assigned_ops, 0) AS assigned_ops,
                    COALESCE(ao.completed_ops, 0) AS completed_ops,
                    COALESCE(ao.left_over_ops, 0) AS left_over_ops,
                    COALESCE(wh.wh_pieces, 0) AS waiting_hall_pieces,
                    COALESCE(wh.wh_ops, 0) AS waiting_hall_ops,
                    COALESCE(vm_agg.sent_qty, 0) AS sent_to_vendor_qty,
                    COALESCE(vqc.vqc_ops, 0) + COALESCE(vm_agg.rm_qc_qty, 0) AS vendor_qc_pending
                FROM all_ops ao_all
                LEFT JOIN ao ON ao.operation_id = ao_all.operation_id
                LEFT JOIN wh ON wh.operation_id = ao_all.operation_id
                LEFT JOIN vm_agg ON vm_agg.operation_id = ao_all.operation_id
                LEFT JOIN vqc ON vqc.operation_id = ao_all.operation_id
                ORDER BY (COALESCE(ao.left_over_ops, 0) + COALESCE(wh.wh_ops, 0) + COALESCE(vm_agg.sent_qty, 0)) DESC, ao_all.operation_name ASC
                """,
                params,
                (rs, i) -> new OperationBreakdownRow(
                        rs.getObject("operation_id", UUID.class),
                        rs.getString("operation_name"),
                        rs.getLong("assigned_pieces"),
                        rs.getLong("assigned_ops"),
                        rs.getLong("completed_ops"),
                        rs.getLong("left_over_ops"),
                        rs.getLong("waiting_hall_pieces"),
                        rs.getLong("waiting_hall_ops"),
                        rs.getLong("sent_to_vendor_qty"),
                        rs.getLong("vendor_qc_pending")));

        return new OverviewResponse(
                f.fromDate(),
                f.toDate(),
                operatorTotals != null ? operatorTotals : StageTotals.EMPTY,
                waitingHall != null ? waitingHall : CountPair.EMPTY,
                vendorTotals != null ? vendorTotals : VendorTotals.EMPTY,
                vendorQcPieceOps != null ? vendorQcPieceOps : CountPair.EMPTY,
                breakdown);
    }

    @Transactional(readOnly = true)
    public List<DateWiseRow> getDateWise(TrackingFilter rawFilter) {
        TrackingFilter f = rawFilter.normalized();
        return jdbc.query(
                ASSIGNED_BASE_CTE + """
                SELECT
                    work_date,
                    COUNT(DISTINCT operator_id) AS operator_count,
                    COUNT(DISTINCT piece_id) AS assigned_pieces,
                    COUNT(*) AS assigned_ops,
                    COUNT(DISTINCT CASE WHEN bucket = 'COMPLETED' THEN piece_id END) AS completed_pieces,
                    COUNT(*) FILTER (WHERE bucket = 'COMPLETED') AS completed_ops,
                    COUNT(DISTINCT CASE WHEN bucket = 'LEFT_OVER' THEN piece_id END) AS left_over_pieces,
                    COUNT(*) FILTER (WHERE bucket = 'LEFT_OVER') AS left_over_ops
                FROM assigned_ops
                GROUP BY work_date
                ORDER BY work_date DESC
                """,
                baseParams(f),
                (rs, i) -> {
                    long assigned = rs.getLong("assigned_ops");
                    long completed = rs.getLong("completed_ops");
                    return new DateWiseRow(
                            rs.getDate("work_date").toLocalDate(),
                            rs.getLong("operator_count"),
                            rs.getLong("assigned_pieces"),
                            assigned,
                            rs.getLong("completed_pieces"),
                            completed,
                            rs.getLong("left_over_pieces"),
                            rs.getLong("left_over_ops"),
                            pct(completed, assigned));
                });
    }

    @Transactional(readOnly = true)
    public List<OperatorWiseRow> getOperatorWise(TrackingFilter rawFilter) {
        TrackingFilter f = rawFilter.normalized();
        return jdbc.query(
                ASSIGNED_BASE_CTE + """
                SELECT
                    operator_id,
                    operator_name,
                    department_name,
                    COUNT(DISTINCT piece_id) AS assigned_pieces,
                    COUNT(*) AS assigned_ops,
                    COUNT(DISTINCT CASE WHEN bucket = 'COMPLETED' THEN piece_id END) AS completed_pieces,
                    COUNT(*) FILTER (WHERE bucket = 'COMPLETED') AS completed_ops,
                    COUNT(DISTINCT CASE WHEN bucket = 'LEFT_OVER' THEN piece_id END) AS left_over_pieces,
                    COUNT(*) FILTER (WHERE bucket = 'LEFT_OVER') AS left_over_ops
                FROM assigned_ops
                GROUP BY operator_id, operator_name, department_name
                ORDER BY left_over_ops DESC, assigned_ops DESC, operator_name ASC
                """,
                baseParams(f),
                (rs, i) -> {
                    long assigned = rs.getLong("assigned_ops");
                    long completed = rs.getLong("completed_ops");
                    return new OperatorWiseRow(
                            rs.getObject("operator_id", UUID.class),
                            rs.getString("operator_name"),
                            rs.getString("department_name"),
                            rs.getLong("assigned_pieces"),
                            assigned,
                            rs.getLong("completed_pieces"),
                            completed,
                            rs.getLong("left_over_pieces"),
                            rs.getLong("left_over_ops"),
                            pct(completed, assigned));
                });
    }

    @Transactional(readOnly = true)
    public List<WeeklyWiseRow> getWeeklyWise(TrackingFilter rawFilter) {
        TrackingFilter f = rawFilter.normalized();
        return jdbc.query(
                ASSIGNED_BASE_CTE + """
                SELECT
                    DATE_TRUNC('week', work_date)::date AS week_start,
                    COUNT(DISTINCT operator_id) AS operator_count,
                    COUNT(DISTINCT piece_id) AS assigned_pieces,
                    COUNT(*) AS assigned_ops,
                    COUNT(DISTINCT CASE WHEN bucket = 'COMPLETED' THEN piece_id END) AS completed_pieces,
                    COUNT(*) FILTER (WHERE bucket = 'COMPLETED') AS completed_ops,
                    COUNT(DISTINCT CASE WHEN bucket = 'LEFT_OVER' THEN piece_id END) AS left_over_pieces,
                    COUNT(*) FILTER (WHERE bucket = 'LEFT_OVER') AS left_over_ops
                FROM assigned_ops
                GROUP BY DATE_TRUNC('week', work_date)::date
                ORDER BY week_start DESC
                """,
                baseParams(f),
                (rs, i) -> {
                    LocalDate start = rs.getDate("week_start").toLocalDate();
                    LocalDate end = start.plusDays(6);
                    long assigned = rs.getLong("assigned_ops");
                    long completed = rs.getLong("completed_ops");
                    return new WeeklyWiseRow(
                            start,
                            end,
                            start.format(WEEK_FMT) + " – " + end.format(WEEK_FMT),
                            rs.getLong("operator_count"),
                            rs.getLong("assigned_pieces"),
                            assigned,
                            rs.getLong("completed_pieces"),
                            completed,
                            rs.getLong("left_over_pieces"),
                            rs.getLong("left_over_ops"),
                            pct(completed, assigned));
                });
    }

    @Transactional(readOnly = true)
    public List<AssignedDetailRow> getAssignedDetails(
            TrackingFilter rawFilter,
            LocalDate workDate,
            LocalDate weekStart,
            UUID drillOperatorId) {
        TrackingFilter f = rawFilter.normalized();
        MapSqlParameterSource params = baseParams(f)
                .addValue("drillDate", workDate != null ? Date.valueOf(workDate) : null)
                .addValue("drillWeekStart", weekStart != null ? Date.valueOf(weekStart) : null)
                .addValue("drillWeekEnd", weekStart != null ? Date.valueOf(weekStart.plusDays(6)) : null)
                .addValue("drillOperatorId", drillOperatorId);
        return jdbc.query(
                ASSIGNED_BASE_CTE + """
                SELECT
                    piece_op_id, sc_id, sc_number, product_name, serial_number,
                    operation_name, operator_name, work_date, status, bucket
                FROM assigned_ops
                WHERE (CAST(:drillDate AS DATE) IS NULL OR work_date = CAST(:drillDate AS DATE))
                  AND (CAST(:drillWeekStart AS DATE) IS NULL OR work_date BETWEEN CAST(:drillWeekStart AS DATE) AND CAST(:drillWeekEnd AS DATE))
                  AND (CAST(:drillOperatorId AS UUID) IS NULL OR operator_id = CAST(:drillOperatorId AS UUID))
                ORDER BY bucket DESC, work_date DESC, sc_number ASC, serial_number ASC
                LIMIT 300
                """,
                params,
                (rs, i) -> new AssignedDetailRow(
                        rs.getObject("piece_op_id", UUID.class),
                        rs.getObject("sc_id", UUID.class),
                        rs.getString("sc_number"),
                        rs.getString("product_name"),
                        rs.getString("serial_number"),
                        rs.getString("operation_name"),
                        rs.getString("operator_name"),
                        rs.getDate("work_date").toLocalDate(),
                        rs.getString("status"),
                        rs.getString("bucket")));
    }

    @Transactional(readOnly = true)
    public List<WaitingHallRow> getWaitingHall(TrackingFilter rawFilter) {
        TrackingFilter f = rawFilter.normalized();
        LocalDate today = LocalDate.now(IST_ZONE);
        return jdbc.query("""
                SELECT
                    po.id AS piece_op_id,
                    po.sc_id,
                    sh.sc_number,
                    COALESCE(prod.name, '—') AS product_name,
                    p.serial_number,
                    o.name AS operation_name,
                    po.waiting_room_entered_at
                FROM piece_operations po
                JOIN pieces p ON p.id = po.piece_id
                JOIN sc_headers sh ON sh.id = po.sc_id
                JOIN sc_product_template_steps s ON s.id = po.snapshot_step_id
                JOIN operations o ON o.id = s.operation_id
                LEFT JOIN sc_products sp ON sp.id = p.sc_product_id
                LEFT JOIN products prod ON prod.id = sp.product_id
                WHERE po.status = 'WAITING'
                  AND po.scheduled_operator_id IS NULL
                  AND po.vendor_mark_id IS NULL
                  AND po.daily_priority_entry_id IS NULL
                  AND (CAST(:scId AS UUID) IS NULL OR po.sc_id = CAST(:scId AS UUID))
                  AND (CAST(:productId AS UUID) IS NULL OR sp.product_id = CAST(:productId AS UUID))
                  AND (CAST(:operationId AS UUID) IS NULL OR s.operation_id = CAST(:operationId AS UUID))
                ORDER BY po.waiting_room_entered_at ASC NULLS LAST, sh.sc_number ASC, p.serial_number ASC
                LIMIT 500
                """,
                baseParams(f),
                (rs, i) -> {
                    Timestamp ts = rs.getTimestamp("waiting_room_entered_at");
                    long days = ts == null ? 0L : Math.max(0L, java.time.temporal.ChronoUnit.DAYS.between(
                            ts.toInstant().atZone(IST_ZONE).toLocalDate(), today));
                    return new WaitingHallRow(
                            rs.getObject("piece_op_id", UUID.class),
                            rs.getObject("sc_id", UUID.class),
                            rs.getString("sc_number"),
                            rs.getString("product_name"),
                            rs.getString("serial_number"),
                            rs.getString("operation_name"),
                            ts == null ? null : ts.toInstant(),
                            days);
                });
    }

    @Transactional(readOnly = true)
    public List<VendorTrackingRow> getVendorTracking(TrackingFilter rawFilter) {
        TrackingFilter f = rawFilter.normalized();
        return jdbc.query("""
                SELECT
                    vm.id AS vendor_mark_id,
                    vm.sc_id,
                    sh.sc_number,
                    COALESCE(prod.name, '—') AS product_name,
                    v.name AS vendor_name,
                    o.name AS operation_name,
                    vm.status,
                    vm.quantity AS total_qty,
                    vm.dc_linked_quantity,
                    vm.returned_quantity,
                    CASE WHEN vm.status IN ('AT_VENDOR', 'PARTIALLY_RETURNED')
                         THEN GREATEST(vm.dc_linked_quantity - vm.returned_quantity, 0)
                         ELSE 0 END AS dispatched_unreturned_qty,
                    CASE WHEN vm.status IN ('WAITING_FOR_DC', 'AT_VENDOR', 'PARTIALLY_RETURNED')
                         THEN GREATEST(vm.quantity - vm.dc_linked_quantity - vm.cancelled_quantity, 0)
                         ELSE 0 END AS waiting_for_dc_qty,
                    vm.created_at
                FROM vendor_marks vm
                JOIN sc_headers sh ON sh.id = vm.sc_id
                JOIN vendors v ON v.id = vm.vendor_id
                JOIN operations o ON o.id = vm.operation_id
                LEFT JOIN sc_products sp ON sp.id = vm.sc_product_id
                LEFT JOIN products prod ON prod.id = sp.product_id
                WHERE vm.status IN ('WAITING_FOR_DC', 'AT_VENDOR', 'PARTIALLY_RETURNED')
                  AND (CAST(:scId AS UUID) IS NULL OR vm.sc_id = CAST(:scId AS UUID))
                  AND (CAST(:productId AS UUID) IS NULL OR sp.product_id = CAST(:productId AS UUID))
                  AND (CAST(:operationId AS UUID) IS NULL OR vm.operation_id = CAST(:operationId AS UUID))
                  AND (CAST(:vendorId AS UUID) IS NULL OR vm.vendor_id = CAST(:vendorId AS UUID))
                ORDER BY vm.created_at DESC
                LIMIT 500
                """,
                baseParams(f),
                (rs, i) -> new VendorTrackingRow(
                        rs.getObject("vendor_mark_id", UUID.class),
                        rs.getObject("sc_id", UUID.class),
                        rs.getString("sc_number"),
                        rs.getString("product_name"),
                        rs.getString("vendor_name"),
                        rs.getString("operation_name"),
                        rs.getString("status"),
                        rs.getInt("total_qty"),
                        rs.getInt("dispatched_unreturned_qty"),
                        rs.getInt("waiting_for_dc_qty"),
                        rs.getInt("returned_quantity"),
                        rs.getTimestamp("created_at").toInstant()));
    }

    @Transactional(readOnly = true)
    public VendorQcResponse getVendorQcPending(TrackingFilter rawFilter) {
        TrackingFilter f = rawFilter.normalized();
        MapSqlParameterSource params = baseParams(f);

        List<VendorQcPieceRow> pieces = jdbc.query("""
                SELECT
                    po.id AS piece_op_id,
                    po.sc_id,
                    sh.sc_number,
                    COALESCE(prod.name, '—') AS product_name,
                    p.serial_number,
                    o.name AS operation_name,
                    COALESCE(v.name, '—') AS vendor_name,
                    po.status,
                    po.waiting_room_entered_at
                FROM piece_operations po
                JOIN pieces p ON p.id = po.piece_id
                JOIN sc_headers sh ON sh.id = po.sc_id
                JOIN sc_product_template_steps s ON s.id = po.snapshot_step_id
                JOIN operations o ON o.id = s.operation_id
                LEFT JOIN sc_products sp ON sp.id = p.sc_product_id
                LEFT JOIN products prod ON prod.id = sp.product_id
                LEFT JOIN vendor_marks vm ON vm.id = po.vendor_mark_id
                LEFT JOIN vendors v ON v.id = vm.vendor_id
                WHERE po.vendor_mark_id IS NOT NULL
                  AND po.status IN ('QC_PENDING', 'QC_IN_PROGRESS')
                  AND (CAST(:scId AS UUID) IS NULL OR po.sc_id = CAST(:scId AS UUID))
                  AND (CAST(:productId AS UUID) IS NULL OR sp.product_id = CAST(:productId AS UUID))
                  AND (CAST(:operationId AS UUID) IS NULL OR s.operation_id = CAST(:operationId AS UUID))
                  AND (CAST(:vendorId AS UUID) IS NULL OR vm.vendor_id = CAST(:vendorId AS UUID))
                ORDER BY po.waiting_room_entered_at ASC NULLS LAST, sh.sc_number ASC
                LIMIT 500
                """,
                params,
                (rs, i) -> {
                    Timestamp ts = rs.getTimestamp("waiting_room_entered_at");
                    return new VendorQcPieceRow(
                            rs.getObject("piece_op_id", UUID.class),
                            rs.getObject("sc_id", UUID.class),
                            rs.getString("sc_number"),
                            rs.getString("product_name"),
                            rs.getString("serial_number"),
                            rs.getString("operation_name"),
                            rs.getString("vendor_name"),
                            rs.getString("status"),
                            ts == null ? null : ts.toInstant());
                });

        List<VendorQcMarkRow> rmPendingMarks = jdbc.query("""
                SELECT
                    vm.id AS vendor_mark_id,
                    vm.sc_id,
                    sh.sc_number,
                    COALESCE(prod.name, '—') AS product_name,
                    v.name AS vendor_name,
                    o.name AS operation_name,
                    vm.rm_qc_pending_qty,
                    vm.returned_quantity,
                    vm.status
                FROM vendor_marks vm
                JOIN sc_headers sh ON sh.id = vm.sc_id
                JOIN vendors v ON v.id = vm.vendor_id
                JOIN operations o ON o.id = vm.operation_id
                LEFT JOIN sc_products sp ON sp.id = vm.sc_product_id
                LEFT JOIN products prod ON prod.id = sp.product_id
                WHERE vm.status <> 'CANCELLED'
                  AND COALESCE(vm.rm_qc_pending_qty, 0) > 0
                  AND (CAST(:scId AS UUID) IS NULL OR vm.sc_id = CAST(:scId AS UUID))
                  AND (CAST(:productId AS UUID) IS NULL OR sp.product_id = CAST(:productId AS UUID))
                  AND (CAST(:operationId AS UUID) IS NULL OR vm.operation_id = CAST(:operationId AS UUID))
                  AND (CAST(:vendorId AS UUID) IS NULL OR vm.vendor_id = CAST(:vendorId AS UUID))
                ORDER BY vm.rm_qc_pending_qty DESC, vm.created_at DESC
                """,
                params,
                (rs, i) -> new VendorQcMarkRow(
                        rs.getObject("vendor_mark_id", UUID.class),
                        rs.getObject("sc_id", UUID.class),
                        rs.getString("sc_number"),
                        rs.getString("product_name"),
                        rs.getString("vendor_name"),
                        rs.getString("operation_name"),
                        rs.getInt("rm_qc_pending_qty"),
                        rs.getInt("returned_quantity"),
                        rs.getString("status")));

        return new VendorQcResponse(pieces, rmPendingMarks);
    }

    @Transactional(readOnly = true)
    public TrackingFacets getFacets() {
        List<FacetOption> scs = jdbc.query(
                "SELECT id, sc_number AS label FROM sc_headers WHERE status = 'ACTIVE' ORDER BY sc_number ASC",
                (rs, i) -> new FacetOption(rs.getObject("id", UUID.class), rs.getString("label")));
        List<FacetOption> products = jdbc.query(
                "SELECT id, name AS label FROM products ORDER BY name ASC",
                (rs, i) -> new FacetOption(rs.getObject("id", UUID.class), rs.getString("label")));
        List<FacetOption> operations = jdbc.query(
                "SELECT id, name AS label FROM operations ORDER BY name ASC",
                (rs, i) -> new FacetOption(rs.getObject("id", UUID.class), rs.getString("label")));
        List<FacetOption> operators = jdbc.query("""
                SELECT DISTINCT u.id, u.name AS label
                FROM users u
                JOIN user_roles ur ON ur.user_id = u.id
                JOIN roles r ON r.id = ur.role_id
                WHERE u.deleted_at IS NULL AND r.name IN ('OPERATOR', 'QC', 'PM')
                ORDER BY u.name ASC
                """,
                (rs, i) -> new FacetOption(rs.getObject("id", UUID.class), rs.getString("label")));
        List<FacetOption> vendors = jdbc.query(
                "SELECT id, name AS label FROM vendors WHERE active = TRUE ORDER BY name ASC",
                (rs, i) -> new FacetOption(rs.getObject("id", UUID.class), rs.getString("label")));
        return new TrackingFacets(scs, products, operations, operators, vendors);
    }

    private static MapSqlParameterSource baseParams(TrackingFilter f) {
        return new MapSqlParameterSource()
                .addValue("fromDate", Date.valueOf(f.fromDate()))
                .addValue("toDate", Date.valueOf(f.toDate()))
                .addValue("scId", f.scId())
                .addValue("productId", f.productId())
                .addValue("operationId", f.operationId())
                .addValue("operatorId", f.operatorId())
                .addValue("vendorId", f.vendorId());
    }

    private static double pct(long completed, long assigned) {
        if (assigned <= 0) return 0.0;
        return Math.round((completed * 1000.0) / assigned) / 10.0;
    }

    public record CountPair(long pieces, long ops) {
        static final CountPair EMPTY = new CountPair(0, 0);
    }

    public record StageTotals(
            long assignedPieces,
            long assignedOps,
            long completedPieces,
            long completedOps,
            long leftOverPieces,
            long leftOverOps) {
        static final StageTotals EMPTY = new StageTotals(0, 0, 0, 0, 0, 0);
    }

    public record VendorTotals(
            long dispatchedUnreturnedQty,
            long waitingForDcQty,
            long activeMarks,
            long rmQcPendingQty) {
        static final VendorTotals EMPTY = new VendorTotals(0, 0, 0, 0);
    }

    public record OperationBreakdownRow(
            UUID operationId,
            String operationName,
            long assignedPieces,
            long assignedOps,
            long completedOps,
            long leftOverOps,
            long waitingHallPieces,
            long waitingHallOps,
            long sentToVendorQty,
            long vendorQcPending) {
    }

    public record OverviewResponse(
            LocalDate fromDate,
            LocalDate toDate,
            StageTotals operatorTotals,
            CountPair waitingHall,
            VendorTotals vendorTotals,
            CountPair vendorQcPieceOps,
            List<OperationBreakdownRow> operationBreakdown) {
    }

    public record DateWiseRow(
            LocalDate workDate,
            long operatorCount,
            long assignedPieces,
            long assignedOps,
            long completedPieces,
            long completedOps,
            long leftOverPieces,
            long leftOverOps,
            double completionPct) {
    }

    public record OperatorWiseRow(
            UUID operatorId,
            String operatorName,
            String departmentName,
            long assignedPieces,
            long assignedOps,
            long completedPieces,
            long completedOps,
            long leftOverPieces,
            long leftOverOps,
            double completionPct) {
    }

    public record WeeklyWiseRow(
            LocalDate weekStart,
            LocalDate weekEnd,
            String label,
            long operatorCount,
            long assignedPieces,
            long assignedOps,
            long completedPieces,
            long completedOps,
            long leftOverPieces,
            long leftOverOps,
            double completionPct) {
    }

    public record AssignedDetailRow(
            UUID pieceOpId,
            UUID scId,
            String scNumber,
            String productName,
            String serialNumber,
            String operationName,
            String operatorName,
            LocalDate workDate,
            String status,
            String bucket) {
    }

    public record WaitingHallRow(
            UUID pieceOpId,
            UUID scId,
            String scNumber,
            String productName,
            String serialNumber,
            String operationName,
            java.time.Instant waitingSince,
            long daysWaiting) {
    }

    public record VendorTrackingRow(
            UUID vendorMarkId,
            UUID scId,
            String scNumber,
            String productName,
            String vendorName,
            String operationName,
            String status,
            int totalQty,
            int dispatchedUnreturnedQty,
            int waitingForDcQty,
            int returnedQty,
            java.time.Instant createdAt) {
    }

    public record VendorQcPieceRow(
            UUID pieceOpId,
            UUID scId,
            String scNumber,
            String productName,
            String serialNumber,
            String operationName,
            String vendorName,
            String status,
            java.time.Instant waitingSince) {
    }

    public record VendorQcMarkRow(
            UUID vendorMarkId,
            UUID scId,
            String scNumber,
            String productName,
            String vendorName,
            String operationName,
            int rmQcPendingQty,
            int returnedQty,
            String status) {
    }

    public record VendorQcResponse(
            List<VendorQcPieceRow> pieceOperations,
            List<VendorQcMarkRow> rmPendingMarks) {
    }

    public record FacetOption(UUID id, String label) {
    }

    public record TrackingFacets(
            List<FacetOption> scs,
            List<FacetOption> products,
            List<FacetOption> operations,
            List<FacetOption> operators,
            List<FacetOption> vendors) {
    }
}
