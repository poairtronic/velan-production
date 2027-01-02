package com.velan.production.execution.internal.infrastructure;

import com.velan.production.execution.api.OperatorWorklistResponse;
import com.velan.production.execution.api.PmBoardPiecesResponse;
import com.velan.production.execution.api.PmSectionBoardResponse;
import com.velan.production.execution.api.QcWorklistResponse;
import com.velan.production.execution.api.QcWorklistSummaryResponse;
import com.velan.production.execution.internal.application.WorklistRepository;
import com.velan.production.shared.persistence.MasterDataQuerySupport;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcWorklistRepository implements WorklistRepository {

    private final JdbcTemplate jdbcTemplate;
    private boolean vendorRequestEnabled;

    public JdbcWorklistRepository(ObjectProvider<JdbcTemplate> jdbcTemplateProvider) {
        this.jdbcTemplate = jdbcTemplateProvider.getIfAvailable();
    }

    @Value("${app.integration.rm.vendor-request-enabled:false}")
    void setVendorRequestEnabled(boolean vendorRequestEnabled) {
        this.vendorRequestEnabled = vendorRequestEnabled;
    }

    @Override
    public List<OperatorWorklistResponse.EntrySummary> findOperatorEntrySummaries(LocalDate date, UUID operatorId) {
        Objects.requireNonNull(date, "date must not be null");
        Objects.requireNonNull(operatorId, "operatorId must not be null");
        return requireJdbc().query(
                """
                SELECT d.id AS entry_id,
                       d.priority_rank,
                       d.sc_id,
                       sh.sc_number,
                       d.sc_product_id,
                       p.name AS product_name,
                       d.snapshot_step_id,
                       spts.step_order,
                       d.operation_id,
                       op.code AS operation_code,
                       op.name AS operation_name,
                       d.target_quantity,
                       d.pm_note,
                       COALESCE(SUM(CASE
                           WHEN po.status = 'READY'
                            AND pc.status IN ('IN_PRODUCTION', 'IN_PRODUCTION_REWORK', 'IN_PRODUCTION_EXTRA_PROCESS')
                           THEN 1 ELSE 0 END), 0) AS ready_count,
                       COALESCE(SUM(CASE
                           WHEN po.status IN ('OPENED', 'IN_PROGRESS')
                            AND pc.status IN ('IN_PRODUCTION', 'IN_PRODUCTION_REWORK', 'IN_PRODUCTION_EXTRA_PROCESS')
                           THEN 1 ELSE 0 END), 0) AS opened_count
                  FROM daily_priority_entries d
                  JOIN sc_headers sh ON sh.id = d.sc_id
                  JOIN sc_products sp ON sp.id = d.sc_product_id AND sp.sc_id = d.sc_id
                  JOIN products p ON p.id = sp.product_id
                  JOIN sc_product_template_steps spts ON spts.id = d.snapshot_step_id AND spts.sc_id = d.sc_id
                  JOIN operations op ON op.id = d.operation_id
                  JOIN piece_operations po ON po.daily_priority_entry_id = d.id
                  JOIN pieces pc ON pc.id = po.piece_id AND pc.sc_id = po.sc_id
                 WHERE (d.priority_date = ? OR (d.priority_date < ? AND ? <= ?))
                   AND d.operator_id = ?
                   AND d.status = 'ACTIVE'
                   AND d.is_released = TRUE
                   AND sh.status = 'ACTIVE'
                   AND po.status IN ('PENDING', 'READY', 'OPENED', 'IN_PROGRESS')
                   AND pc.status IN ('IN_PRODUCTION', 'IN_PRODUCTION_REWORK', 'IN_PRODUCTION_EXTRA_PROCESS')
                 GROUP BY d.id, d.priority_rank, d.sc_id, sh.sc_number, d.sc_product_id, p.name,
                          d.snapshot_step_id, spts.step_order, d.operation_id, op.code, op.name,
                          d.target_quantity, d.pm_note
                 ORDER BY d.priority_rank ASC, spts.step_order ASC
                """,
                (rs, rn) -> new OperatorWorklistResponse.EntrySummary(
                        MasterDataQuerySupport.readUuid(rs, "entry_id"),
                        rs.getInt("priority_rank"),
                        MasterDataQuerySupport.readUuid(rs, "sc_id"),
                        rs.getString("sc_number"),
                        MasterDataQuerySupport.readUuid(rs, "sc_product_id"),
                        rs.getString("product_name"),
                        MasterDataQuerySupport.readUuid(rs, "snapshot_step_id"),
                        rs.getInt("step_order"),
                        MasterDataQuerySupport.readUuid(rs, "operation_id"),
                        rs.getString("operation_code"),
                        rs.getString("operation_name"),
                        rs.getObject("target_quantity", Integer.class),
                        rs.getString("pm_note"),
                        rs.getLong("ready_count"),
                        rs.getLong("opened_count")),
                Date.valueOf(date),
                Date.valueOf(date),
                Date.valueOf(date),
                Date.valueOf(LocalDate.now(java.time.ZoneId.of("Asia/Kolkata"))),
                operatorId);
    }

    @Override
    public long countOperatorWorklistItems(LocalDate date, UUID operatorId) {
        Long cnt = requireJdbc().queryForObject(
                """
                SELECT COUNT(*)
                  FROM daily_priority_entries d
                  JOIN sc_headers sh ON sh.id = d.sc_id
                  JOIN piece_operations po ON po.daily_priority_entry_id = d.id
                  JOIN pieces pc ON pc.id = po.piece_id AND pc.sc_id = po.sc_id
                 WHERE (d.priority_date = ? OR (d.priority_date < ? AND ? <= ?))
                   AND d.operator_id = ?
                   AND d.status = 'ACTIVE'
                   AND d.is_released = TRUE
                   AND d.priority_date <= ?
                   AND sh.status = 'ACTIVE'
                   AND po.status IN ('READY', 'OPENED')
                   AND po.scheduled_at IS NOT NULL
                   AND pc.status IN ('IN_PRODUCTION', 'IN_PRODUCTION_REWORK', 'IN_PRODUCTION_EXTRA_PROCESS')
                """,
                Long.class,
                Date.valueOf(date),
                Date.valueOf(date),
                Date.valueOf(date),
                Date.valueOf(LocalDate.now(java.time.ZoneId.of("Asia/Kolkata"))),
                operatorId,
                Date.valueOf(LocalDate.now(java.time.ZoneId.of("Asia/Kolkata"))));
        return cnt == null ? 0L : cnt;
    }

    @Override
    public List<OperatorWorklistResponse.PieceOperationItem> findOperatorWorklistItems(
            LocalDate date, UUID operatorId, int limit, int offset) {
        return requireJdbc().query(
                """
                SELECT po.id AS piece_operation_id,
                       pc.id AS piece_id,
                       pc.serial_number,
                       pc.serial_no,
                       pc.status AS piece_status,
                       po.status AS operation_status,
                       d.sc_id,
                       sh.sc_number,
                       d.sc_product_id,
                       p.name AS product_name,
                       d.snapshot_step_id,
                       spts.step_order,
                       d.operation_id,
                       op.code AS operation_code,
                       op.name AS operation_name,
                       d.id AS entry_id,
                       d.priority_rank,
                       po.version
                  FROM daily_priority_entries d
                  JOIN sc_headers sh ON sh.id = d.sc_id
                  JOIN sc_products sp ON sp.id = d.sc_product_id AND sp.sc_id = d.sc_id
                  JOIN products p ON p.id = sp.product_id
                  JOIN sc_product_template_steps spts ON spts.id = d.snapshot_step_id AND spts.sc_id = d.sc_id
                  JOIN operations op ON op.id = d.operation_id
                  JOIN piece_operations po ON po.daily_priority_entry_id = d.id
                  JOIN pieces pc ON pc.id = po.piece_id AND pc.sc_id = po.sc_id
                 WHERE (d.priority_date = ? OR (d.priority_date < ? AND ? <= ?))
                   AND d.operator_id = ?
                   AND d.status = 'ACTIVE'
                   AND d.is_released = TRUE
                   AND d.priority_date <= ?
                   AND sh.status = 'ACTIVE'
                   AND po.status IN ('READY', 'OPENED')
                   AND po.scheduled_at IS NOT NULL
                   AND pc.status IN ('IN_PRODUCTION', 'IN_PRODUCTION_REWORK', 'IN_PRODUCTION_EXTRA_PROCESS')
                 ORDER BY d.priority_rank ASC, spts.step_order ASC, pc.serial_no ASC
                 LIMIT ? OFFSET ?
                """,
                (rs, rn) -> new OperatorWorklistResponse.PieceOperationItem(
                        MasterDataQuerySupport.readUuid(rs, "piece_operation_id"),
                        MasterDataQuerySupport.readUuid(rs, "piece_id"),
                        rs.getString("serial_number"),
                        rs.getInt("serial_no"),
                        rs.getString("piece_status"),
                        rs.getString("operation_status"),
                        MasterDataQuerySupport.readUuid(rs, "sc_id"),
                        rs.getString("sc_number"),
                        MasterDataQuerySupport.readUuid(rs, "sc_product_id"),
                        rs.getString("product_name"),
                        MasterDataQuerySupport.readUuid(rs, "snapshot_step_id"),
                        rs.getInt("step_order"),
                        MasterDataQuerySupport.readUuid(rs, "operation_id"),
                        rs.getString("operation_code"),
                        rs.getString("operation_name"),
                        MasterDataQuerySupport.readUuid(rs, "entry_id"),
                        rs.getInt("priority_rank"),
                        rs.getLong("version")),
                Date.valueOf(date),
                Date.valueOf(date),
                Date.valueOf(date),
                Date.valueOf(LocalDate.now(java.time.ZoneId.of("Asia/Kolkata"))),
                operatorId,
                Date.valueOf(LocalDate.now(java.time.ZoneId.of("Asia/Kolkata"))),
                limit,
                offset);
    }

    @Override
    public List<java.util.Map<String, Object>> findOperatorActiveEntries(UUID operatorId) {
        Objects.requireNonNull(operatorId, "operatorId must not be null");
        return requireJdbc().query(
                """
                SELECT d.id AS entry_id,
                       d.priority_date,
                       d.priority_rank,
                       d.sc_id,
                       sh.sc_number,
                       d.sc_product_id,
                       p.name AS product_name,
                       d.snapshot_step_id,
                       spts.step_order,
                       d.operation_id,
                       op.code AS operation_code,
                       op.name AS operation_name,
                       COUNT(po.id) AS active_piece_count
                  FROM daily_priority_entries d
                  JOIN sc_headers sh ON sh.id = d.sc_id
                  JOIN sc_products sp ON sp.id = d.sc_product_id AND sp.sc_id = d.sc_id
                  JOIN products p ON p.id = sp.product_id
                  JOIN sc_product_template_steps spts ON spts.id = d.snapshot_step_id AND spts.sc_id = d.sc_id
                  JOIN operations op ON op.id = d.operation_id
                  JOIN piece_operations po ON po.daily_priority_entry_id = d.id
                 WHERE d.operator_id = ?
                   AND d.status = 'ACTIVE'
                   AND d.is_released = TRUE
                   AND d.priority_date <= ?
                   AND sh.status = 'ACTIVE'
                   AND po.status IN ('PENDING', 'READY', 'OPENED', 'IN_PROGRESS')
                 GROUP BY d.id, d.priority_date, d.priority_rank, d.sc_id, sh.sc_number,
                          d.sc_product_id, p.name, d.snapshot_step_id, spts.step_order,
                          d.operation_id, op.code, op.name
                 ORDER BY d.priority_date ASC, d.priority_rank ASC, spts.step_order ASC
                """,
                (rs, rn) -> {
                    java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
                    m.put("entryId", MasterDataQuerySupport.readUuid(rs, "entry_id"));
                    m.put("priorityDate", rs.getDate("priority_date").toLocalDate().toString());
                    m.put("priorityRank", rs.getInt("priority_rank"));
                    m.put("scId", MasterDataQuerySupport.readUuid(rs, "sc_id"));
                    m.put("scNumber", rs.getString("sc_number"));
                    m.put("scProductId", MasterDataQuerySupport.readUuid(rs, "sc_product_id"));
                    m.put("productName", rs.getString("product_name"));
                    m.put("snapshotStepId", MasterDataQuerySupport.readUuid(rs, "snapshot_step_id"));
                    m.put("stepOrder", rs.getInt("step_order"));
                    m.put("operationId", MasterDataQuerySupport.readUuid(rs, "operation_id"));
                    m.put("operationCode", rs.getString("operation_code"));
                    m.put("operationName", rs.getString("operation_name"));
                    m.put("activePieceCount", rs.getLong("active_piece_count"));
                    return m;
                },
                operatorId,
                Date.valueOf(LocalDate.now(java.time.ZoneId.of("Asia/Kolkata"))));
    }

    @Override
    public List<java.util.Map<String, Object>> findScSteps(UUID scId) {
        Objects.requireNonNull(scId, "scId must not be null");
        return requireJdbc().query(
                """
                SELECT spts.id AS snapshot_step_id,
                       spts.step_order,
                       spts.is_extra_process,
                       sp.id AS sc_product_id,
                       p.name AS product_name,
                       op.id AS operation_id,
                       op.name AS operation_name,
                       op.kind AS operation_kind,
                       COUNT(po.id) AS total_pieces,
                       COUNT(po.id) FILTER (WHERE po.status IN ('PENDING', 'WAITING', 'READY', 'OPENED', 'IN_PROGRESS')) AS unfinished_pieces,
                       COUNT(po.id) FILTER (WHERE po.status IN ('QC_PENDING', 'QC_IN_PROGRESS', 'PASSED', 'CONCESSION_ACCEPTED', 'BYPASSED', 'RESOLVED_BY_EXTRA', 'RESOLVED_BY_RETURN')) AS completed_pieces
                  FROM sc_product_template_steps spts
                  JOIN sc_products sp ON sp.id = spts.sc_product_id AND sp.sc_id = spts.sc_id
                  JOIN products p ON p.id = sp.product_id
                  JOIN operations op ON op.id = spts.operation_id
                  LEFT JOIN piece_operations po ON po.snapshot_step_id = spts.id AND po.sc_id = spts.sc_id AND po.status <> 'SUPERSEDED'
                 WHERE spts.sc_id = ?
                   AND spts.node_type = 'OPERATION'
                   AND (spts.scoped_piece_id IS NULL OR spts.is_extra_process = TRUE)
                 GROUP BY spts.id, spts.step_order, spts.is_extra_process, sp.id, p.name, op.id, op.name, op.kind
                 ORDER BY p.name ASC, spts.step_order ASC, spts.is_extra_process ASC
                """,
                (rs, rn) -> {
                    java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
                    long total = rs.getLong("total_pieces");
                    long unfinished = rs.getLong("unfinished_pieces");
                    m.put("snapshotStepId", MasterDataQuerySupport.readUuid(rs, "snapshot_step_id"));
                    m.put("stepOrder", rs.getInt("step_order"));
                    m.put("isExtraProcess", rs.getBoolean("is_extra_process"));
                    m.put("scProductId", MasterDataQuerySupport.readUuid(rs, "sc_product_id"));
                    m.put("productName", rs.getString("product_name"));
                    m.put("operationId", MasterDataQuerySupport.readUuid(rs, "operation_id"));
                    m.put("operationName", rs.getString("operation_name"));
                    m.put("operationKind", rs.getString("operation_kind"));
                    m.put("totalPieces", total);
                    m.put("unfinishedPieces", unfinished);
                    m.put("completedPieces", rs.getLong("completed_pieces"));
                    m.put("allFinished", total > 0 && unfinished == 0);
                    return m;
                },
                scId);
    }

    @Override
    public long countQcWorklistItems(LocalDate date, Set<UUID> restrictedSectionIds) {
        return countQcWorklistItems(date, null, null, null, null, restrictedSectionIds);
    }

    private static final String QC_WORKLIST_WHERE_CLAUSE = """
             WHERE sh.status = 'ACTIVE'
               AND pc.status NOT IN ('REJECTED', 'CANCELLED', 'AWAITING_REPLACEMENT_RELEASE')
               AND (
                   ((CASE
                        WHEN po.route_type IS NOT NULL THEN po.route_type
                        WHEN po.vendor_mark_id IS NOT NULL OR po.vendor_dc_tracker_id IS NOT NULL THEN 'VENDOR'
                        WHEN po.daily_priority_entry_id IS NOT NULL OR po.scheduled_operator_id IS NOT NULL THEN 'IN_HOUSE'
                        ELSE op.kind
                    END) = 'IN_HOUSE' AND po.status IN ('QC_PENDING', 'QC_IN_PROGRESS'))
                   OR (op.kind = 'QC' AND (
                       po.status = 'QC_IN_PROGRESS'
                       OR (po.status = 'READY' AND (
                           po.daily_priority_entry_id IS NULL
                           OR EXISTS (
                               SELECT 1 FROM daily_priority_entries d_qc
                                WHERE d_qc.id = po.daily_priority_entry_id
                                  AND d_qc.is_released = TRUE
                                  AND d_qc.priority_date <= (NOW() AT TIME ZONE 'Asia/Kolkata')::date
                           )
                       ))
                   ))
                   OR ((CASE
                        WHEN po.route_type IS NOT NULL THEN po.route_type
                        WHEN po.vendor_mark_id IS NOT NULL OR po.vendor_dc_tracker_id IS NOT NULL THEN 'VENDOR'
                        WHEN po.daily_priority_entry_id IS NOT NULL OR po.scheduled_operator_id IS NOT NULL THEN 'IN_HOUSE'
                        ELSE op.kind
                    END) = 'VENDOR' AND (
                       (po.status IN ('QC_PENDING', 'QC_IN_PROGRESS')
                        AND (po.vendor_dc_tracker_id IS NOT NULL OR po.vendor_mark_id IS NOT NULL OR po.status = 'QC_IN_PROGRESS'))
                       OR (
                           ? = FALSE
                           AND po.status = 'PENDING'
                           AND po.vendor_dc_tracker_id IS NULL
                           AND po.vendor_mark_id IS NULL
                           AND pc.status IN ('IN_PRODUCTION', 'IN_PRODUCTION_REWORK', 'IN_PRODUCTION_EXTRA_PROCESS')
                           AND COALESCE((
                               SELECT prev_po.status
                               FROM piece_operations prev_po
                               JOIN sc_product_template_steps prev_spts
                                 ON prev_spts.id = prev_po.snapshot_step_id AND prev_spts.sc_id = prev_po.sc_id
                               WHERE prev_po.piece_id = po.piece_id
                                 AND prev_po.status <> 'SUPERSEDED'
                                 AND prev_spts.is_extra_process = FALSE
                                 AND (prev_spts.step_order < spts.step_order
                                      OR (prev_spts.step_order = spts.step_order AND prev_po.id < po.id))
                               ORDER BY prev_spts.step_order DESC, prev_po.id DESC
                               LIMIT 1
                           ), 'PASSED') IN ('PASSED', 'CONCESSION_ACCEPTED', 'BYPASSED', 'RESOLVED_BY_EXTRA', 'RESOLVED_BY_RETURN')
                       )
                   ))
                   OR (
                       po.vendor_mark_id IS NOT NULL
                       AND po.status IN ('QC_PENDING', 'QC_IN_PROGRESS')
                   )
               )
               AND NOT EXISTS (
                   SELECT 1 FROM vendor_marks vm_single
                   WHERE vm_single.id = po.vendor_mark_id
                     AND vm_single.request_id IS NOT NULL
                     AND vm_single.verification_mode IN ('SINGLE', 'RM')
               )
            """;

    @Override
    public long countQcWorklistItems(
            LocalDate date,
            UUID scId,
            UUID scProductId,
            UUID snapshotStepId,
            String status,
            Set<UUID> restrictedSectionIds) {
        StringBuilder sql = new StringBuilder("""
                SELECT COUNT(*)
                  FROM piece_operations po
                  JOIN pieces pc ON pc.id = po.piece_id AND pc.sc_id = po.sc_id
                  JOIN sc_headers sh ON sh.id = po.sc_id
                  JOIN sc_product_template_steps spts ON spts.id = po.snapshot_step_id AND spts.sc_id = po.sc_id
                  JOIN operations op ON op.id = spts.operation_id
                """).append(QC_WORKLIST_WHERE_CLAUSE);
        List<Object> params = new ArrayList<>();
        params.add(vendorRequestEnabled);
        appendQcFilters(sql, params, date, scId, scProductId, snapshotStepId, status, restrictedSectionIds);
        Long cnt = requireJdbc().queryForObject(sql.toString(), Long.class, params.toArray());
        return cnt == null ? 0L : cnt;
    }

    @Override
    public List<QcWorklistResponse.QcWorklistItem> findQcWorklistItems(
            LocalDate date, Set<UUID> restrictedSectionIds, int limit, int offset) {
        return findQcWorklistItems(date, null, null, null, null, restrictedSectionIds, limit, offset);
    }

    @Override
    public List<QcWorklistResponse.QcWorklistItem> findQcWorklistItems(
            LocalDate date,
            UUID scId,
            UUID scProductId,
            UUID snapshotStepId,
            String status,
            Set<UUID> restrictedSectionIds,
            int limit,
            int offset) {
        StringBuilder sql = new StringBuilder("""
                SELECT po.id AS piece_operation_id,
                       pc.id AS piece_id,
                       pc.serial_number,
                       pc.serial_no,
                       pc.status AS piece_status,
                       po.status AS operation_status,
                       sh.id AS sc_id,
                       sh.sc_number,
                       sh.created_at AS sc_created_at,
                       sp.id AS sc_product_id,
                       p.name AS product_name,
                       spts.id AS snapshot_step_id,
                       spts.step_order,
                       op.id AS operation_id,
                       op.code AS operation_code,
                       op.name AS operation_name,
                       sec.id AS section_id,
                       sec.code AS section_code,
                       po.version,
                       po.submitted_at,
                       po.qc_started_by,
                       po.qc_started_at,
                       CASE
                           WHEN po.route_type IS NOT NULL THEN po.route_type
                           WHEN po.vendor_mark_id IS NOT NULL OR po.vendor_dc_tracker_id IS NOT NULL THEN 'VENDOR'
                           WHEN po.daily_priority_entry_id IS NOT NULL OR po.scheduled_operator_id IS NOT NULL THEN 'IN_HOUSE'
                           ELSE op.kind
                       END AS operation_kind,
                       po.vendor_dc_tracker_id,
                       COALESCE(NULLIF(vm.dc_number, ''), vdt.dc_number) AS dc_number,
                       COALESCE(vmv.name, v.name) AS vendor_name,
                       CASE
                           WHEN vm.request_id IS NOT NULL THEN 'RM'
                           WHEN (CASE
                               WHEN po.route_type IS NOT NULL THEN po.route_type
                               WHEN po.vendor_mark_id IS NOT NULL OR po.vendor_dc_tracker_id IS NOT NULL THEN 'VENDOR'
                               WHEN po.daily_priority_entry_id IS NOT NULL OR po.scheduled_operator_id IS NOT NULL THEN 'IN_HOUSE'
                               ELSE op.kind
                           END) = 'VENDOR' AND po.vendor_dc_tracker_id IS NOT NULL THEN 'RM'
                           WHEN (CASE
                               WHEN po.route_type IS NOT NULL THEN po.route_type
                               WHEN po.vendor_mark_id IS NOT NULL OR po.vendor_dc_tracker_id IS NOT NULL THEN 'VENDOR'
                               WHEN po.daily_priority_entry_id IS NOT NULL OR po.scheduled_operator_id IS NOT NULL THEN 'IN_HOUSE'
                               ELSE op.kind
                           END) = 'VENDOR' THEN 'MANUAL'
                           ELSE NULL
                       END AS qc_route,
                       qcu.name AS qc_started_by_name,
                       COALESCE(po.status = 'QC_IN_PROGRESS' AND qcu.active = FALSE, FALSE) AS qc_started_by_inactive,
                       po.qc_assigned_to,
                       qca.name AS qc_assigned_to_name,
                       po.qc_assigned_at
                  FROM piece_operations po
                  JOIN pieces pc ON pc.id = po.piece_id AND pc.sc_id = po.sc_id
                  JOIN sc_headers sh ON sh.id = po.sc_id
                  JOIN sc_products sp ON sp.id = pc.sc_product_id AND sp.sc_id = pc.sc_id
                  JOIN products p ON p.id = sp.product_id
                  JOIN sc_product_template_steps spts ON spts.id = po.snapshot_step_id AND spts.sc_id = po.sc_id
                  JOIN operations op ON op.id = spts.operation_id
                  JOIN sections sec ON sec.id = op.section_id
                  LEFT JOIN vendor_dc_trackers vdt ON vdt.id = po.vendor_dc_tracker_id AND vdt.sc_id = po.sc_id
                  LEFT JOIN vendors v ON v.id = vdt.vendor_id
                  LEFT JOIN vendor_marks vm ON vm.id = po.vendor_mark_id
                  LEFT JOIN vendors vmv ON vmv.id = vm.vendor_id
                  LEFT JOIN users qcu ON qcu.id = po.qc_started_by
                  LEFT JOIN users qca ON qca.id = po.qc_assigned_to
                """).append(QC_WORKLIST_WHERE_CLAUSE);
        List<Object> params = new ArrayList<>();
        params.add(vendorRequestEnabled);
        appendQcFilters(sql, params, date, scId, scProductId, snapshotStepId, status, restrictedSectionIds);
        sql.append(" ORDER BY sh.created_at ASC, spts.step_order ASC, pc.serial_no ASC LIMIT ? OFFSET ?");
        params.add(limit);
        params.add(offset);

        return requireJdbc().query(
                sql.toString(),
                (rs, rn) -> {
                    Timestamp ts = rs.getTimestamp("sc_created_at");
                    Timestamp submittedTs = rs.getTimestamp("submitted_at");
                    Timestamp qcStartedTs = rs.getTimestamp("qc_started_at");
                    Timestamp qcAssignedTs = rs.getTimestamp("qc_assigned_at");
                    return new QcWorklistResponse.QcWorklistItem(
                            MasterDataQuerySupport.readUuid(rs, "piece_operation_id"),
                            MasterDataQuerySupport.readUuid(rs, "piece_id"),
                            rs.getString("serial_number"),
                            rs.getInt("serial_no"),
                            rs.getString("piece_status"),
                            rs.getString("operation_status"),
                            MasterDataQuerySupport.readUuid(rs, "sc_id"),
                            rs.getString("sc_number"),
                            ts != null ? ts.toInstant() : null,
                            MasterDataQuerySupport.readUuid(rs, "sc_product_id"),
                            rs.getString("product_name"),
                            MasterDataQuerySupport.readUuid(rs, "snapshot_step_id"),
                            rs.getInt("step_order"),
                            MasterDataQuerySupport.readUuid(rs, "operation_id"),
                            rs.getString("operation_code"),
                            rs.getString("operation_name"),
                            MasterDataQuerySupport.readUuid(rs, "section_id"),
                            rs.getString("section_code"),
                            rs.getLong("version"),
                            submittedTs != null ? submittedTs.toInstant() : null,
                            MasterDataQuerySupport.readUuid(rs, "qc_started_by"),
                            qcStartedTs != null ? qcStartedTs.toInstant() : null,
                            rs.getString("operation_kind"),
                            MasterDataQuerySupport.readUuid(rs, "vendor_dc_tracker_id"),
                            rs.getString("dc_number"),
                            rs.getString("vendor_name"),
                            rs.getString("qc_route"),
                            rs.getString("qc_started_by_name"),
                            rs.getBoolean("qc_started_by_inactive"),
                            MasterDataQuerySupport.readUuid(rs, "qc_assigned_to"),
                            rs.getString("qc_assigned_to_name"),
                            qcAssignedTs != null ? qcAssignedTs.toInstant() : null);
                },
                params.toArray());
    }

    @Override
    public List<QcWorklistSummaryResponse.QcSummaryItem> findQcWorklistSummary(
            LocalDate date, UUID actorUserId, Set<UUID> restrictedSectionIds) {
        StringBuilder sql = new StringBuilder("""
                SELECT sh.id AS sc_id,
                       sh.sc_number,
                       sp.id AS sc_product_id,
                       p.name AS product_name,
                       spts.id AS snapshot_step_id,
                       spts.step_order,
                       op.id AS operation_id,
                       op.code AS operation_code,
                       op.name AS operation_name,
                       sec.id AS section_id,
                       sec.code AS section_code,
                       SUM(CASE
                               WHEN po.status IN ('QC_PENDING', 'READY')
                                 OR ((CASE
                                     WHEN po.route_type IS NOT NULL THEN po.route_type
                                     WHEN po.vendor_mark_id IS NOT NULL OR po.vendor_dc_tracker_id IS NOT NULL THEN 'VENDOR'
                                     WHEN po.daily_priority_entry_id IS NOT NULL OR po.scheduled_operator_id IS NOT NULL THEN 'IN_HOUSE'
                                     ELSE op.kind
                                 END) = 'VENDOR' AND po.status = 'PENDING')
                               THEN 1 ELSE 0
                           END) AS qc_pending_count,
                       SUM(CASE WHEN po.status = 'QC_IN_PROGRESS' THEN 1 ELSE 0 END) AS qc_in_progress_count,
                       SUM(CASE WHEN po.status = 'QC_IN_PROGRESS' AND po.qc_started_by = ? THEN 1 ELSE 0 END) AS claimed_by_me_count,
                       CASE
                           WHEN COUNT(DISTINCT (CASE
                               WHEN po.route_type IS NOT NULL THEN po.route_type
                               WHEN po.vendor_mark_id IS NOT NULL OR po.vendor_dc_tracker_id IS NOT NULL THEN 'VENDOR'
                               WHEN po.daily_priority_entry_id IS NOT NULL OR po.scheduled_operator_id IS NOT NULL THEN 'IN_HOUSE'
                               ELSE op.kind
                           END)) > 1 THEN 'MIXED'
                           ELSE MIN(CASE
                               WHEN po.route_type IS NOT NULL THEN po.route_type
                               WHEN po.vendor_mark_id IS NOT NULL OR po.vendor_dc_tracker_id IS NOT NULL THEN 'VENDOR'
                               WHEN po.daily_priority_entry_id IS NOT NULL OR po.scheduled_operator_id IS NOT NULL THEN 'IN_HOUSE'
                               ELSE op.kind
                           END)
                       END AS operation_kind,
                       SUM(CASE WHEN po.status = 'QC_IN_PROGRESS' AND qcu.active = FALSE THEN 1 ELSE 0 END) AS inactive_claim_count,
                       SUM(CASE WHEN po.qc_assigned_to = ? THEN 1 ELSE 0 END) AS assigned_to_me_count,
                       SUM(CASE WHEN po.qc_assigned_to IS NOT NULL THEN 1 ELSE 0 END) AS assigned_piece_count,
                       CASE WHEN COUNT(DISTINCT po.qc_assigned_to) = 1 THEN MIN(po.qc_assigned_to::text) ELSE NULL END AS assigned_user_id,
                       CASE
                           WHEN COUNT(DISTINCT po.qc_assigned_to) = 1 THEN MIN(qca.name)
                           WHEN COUNT(DISTINCT po.qc_assigned_to) > 1 THEN 'Multiple'
                           ELSE NULL
                       END AS assigned_user_name
                  FROM piece_operations po
                  JOIN pieces pc ON pc.id = po.piece_id AND pc.sc_id = po.sc_id
                  JOIN sc_headers sh ON sh.id = po.sc_id
                  JOIN sc_products sp ON sp.id = pc.sc_product_id AND sp.sc_id = pc.sc_id
                  JOIN products p ON p.id = sp.product_id
                  JOIN sc_product_template_steps spts ON spts.id = po.snapshot_step_id AND spts.sc_id = po.sc_id
                  JOIN operations op ON op.id = spts.operation_id
                  JOIN sections sec ON sec.id = op.section_id
                  LEFT JOIN users qcu ON qcu.id = po.qc_started_by
                  LEFT JOIN users qca ON qca.id = po.qc_assigned_to
                """).append(QC_WORKLIST_WHERE_CLAUSE);
        List<Object> params = new ArrayList<>();
        params.add(actorUserId);
        params.add(actorUserId);
        params.add(vendorRequestEnabled);
        appendQcFilters(sql, params, date, null, null, null, null, restrictedSectionIds);
        sql.append("""
                 GROUP BY sh.id, sh.sc_number, sh.created_at, sp.id, p.name,
                          spts.id, spts.step_order, op.id, op.code, op.name, sec.id, sec.code
                 ORDER BY (SUM(CASE WHEN po.qc_assigned_to = ? THEN 1 ELSE 0 END) > 0) DESC,
                          sh.created_at ASC, sp.id ASC, spts.step_order ASC
                """);
        params.add(actorUserId);
        return requireJdbc().query(
                sql.toString(),
                (rs, rn) -> new QcWorklistSummaryResponse.QcSummaryItem(
                        MasterDataQuerySupport.readUuid(rs, "sc_id"),
                        rs.getString("sc_number"),
                        MasterDataQuerySupport.readUuid(rs, "sc_product_id"),
                        rs.getString("product_name"),
                        MasterDataQuerySupport.readUuid(rs, "snapshot_step_id"),
                        rs.getInt("step_order"),
                        MasterDataQuerySupport.readUuid(rs, "operation_id"),
                        rs.getString("operation_code"),
                        rs.getString("operation_name"),
                        MasterDataQuerySupport.readUuid(rs, "section_id"),
                        rs.getString("section_code"),
                        rs.getLong("qc_pending_count"),
                        rs.getLong("qc_in_progress_count"),
                        rs.getLong("claimed_by_me_count"),
                        rs.getString("operation_kind"),
                        rs.getLong("inactive_claim_count"),
                        rs.getLong("assigned_to_me_count"),
                        rs.getLong("assigned_piece_count"),
                        MasterDataQuerySupport.readUuid(rs, "assigned_user_id"),
                        rs.getString("assigned_user_name")),
                params.toArray());
    }

    @Override
    public java.util.Map<String, Object> findBoardSummaryS8(
            LocalDate fromDate,
            LocalDate toDate,
            UUID sectionId,
            UUID userId,
            UUID vendorId,
            String scNumber,
            String poNumber,
            UUID productId,
            UUID operationId) {
        org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate namedJdbc =
                new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(requireJdbc());
        org.springframework.jdbc.core.namedparam.MapSqlParameterSource params =
                new org.springframework.jdbc.core.namedparam.MapSqlParameterSource()
                        .addValue("fromDate", Date.valueOf(fromDate))
                        .addValue("toDate", Date.valueOf(toDate))
                        .addValue("sectionId", sectionId)
                        .addValue("userId", userId)
                        .addValue("vendorId", vendorId)
                        .addValue("scNumber", (scNumber != null && !scNumber.isBlank()) ? scNumber.trim() : null)
                        .addValue("poNumber", (poNumber != null && !poNumber.isBlank()) ? poNumber.trim() : null)
                        .addValue("productId", productId)
                        .addValue("operationId", operationId);

        String inHouseWhere = """
                WHERE d.priority_date BETWEEN :fromDate AND :toDate
                  AND d.status IN ('ACTIVE', 'DONE')
                  AND d.is_released = TRUE
                  AND (CASE
    WHEN po.route_type IS NOT NULL THEN po.route_type
    WHEN po.vendor_mark_id IS NOT NULL OR po.vendor_dc_tracker_id IS NOT NULL THEN 'VENDOR'
    WHEN po.daily_priority_entry_id IS NOT NULL OR po.scheduled_operator_id IS NOT NULL THEN 'IN_HOUSE'
    ELSE op.kind
END) = 'IN_HOUSE'
                  AND po.status NOT IN ('SUPERSEDED', 'CANCELLED')
                  AND (CAST(:sectionId AS uuid) IS NULL OR op.section_id = CAST(:sectionId AS uuid))
                  AND (CAST(:userId AS uuid) IS NULL OR d.operator_id = CAST(:userId AS uuid))
                  AND (CAST(:productId AS uuid) IS NULL OR sp.product_id = CAST(:productId AS uuid))
                  AND (CAST(:operationId AS uuid) IS NULL OR op.id = CAST(:operationId AS uuid))
                  AND (CAST(:scNumber AS text) IS NULL OR LOWER(sh.sc_number) LIKE LOWER(CONCAT('%', CAST(:scNumber AS text), '%')))
                  AND (CAST(:poNumber AS text) IS NULL OR LOWER(COALESCE(pur.po_number, '')) LIKE LOWER(CONCAT('%', CAST(:poNumber AS text), '%')))
                """;

        java.util.List<java.util.Map<String, Object>> byUser = namedJdbc.queryForList("""
                SELECT u.id AS user_id,
                       u.name AS user_name,
                       COUNT(DISTINCT po.id) AS assigned,
                       COUNT(DISTINCT CASE WHEN po.status IN ('PENDING','WAITING','READY','OPENED') THEN po.id END) AS pending,
                       COUNT(DISTINCT CASE WHEN po.status IN ('QC_PENDING','QC_IN_PROGRESS') THEN po.id END) AS at_qc,
                       COUNT(DISTINCT CASE WHEN po.status IN ('PASSED','CONCESSION_ACCEPTED','BYPASSED','RESOLVED_BY_EXTRA','RESOLVED_BY_RETURN') THEN po.id END) AS completed,
                       COUNT(DISTINCT CASE WHEN po.status = 'FAILED' THEN po.id END) AS failed
                FROM piece_operations po
                JOIN daily_priority_entries d ON d.id = po.daily_priority_entry_id
                JOIN users u ON u.id = d.operator_id
                JOIN sc_headers sh ON sh.id = po.sc_id
                LEFT JOIN purchase_orders pur ON pur.id = sh.po_id
                JOIN pieces pc ON pc.id = po.piece_id
                JOIN sc_products sp ON sp.id = pc.sc_product_id
                JOIN sc_product_template_steps spts ON spts.id = po.snapshot_step_id
                JOIN operations op ON op.id = spts.operation_id
                """ + inHouseWhere + """
                GROUP BY u.id, u.name
                ORDER BY u.name ASC
                """, params);

        Long withVendor = namedJdbc.queryForObject("""
                SELECT COUNT(DISTINCT po.id)
                FROM piece_operations po
                JOIN vendor_marks vm ON vm.id = po.vendor_mark_id
                JOIN sc_headers sh ON sh.id = po.sc_id
                LEFT JOIN purchase_orders pur ON pur.id = sh.po_id
                JOIN pieces pc ON pc.id = po.piece_id
                JOIN sc_products sp ON sp.id = pc.sc_product_id
                JOIN sc_product_template_steps spts ON spts.id = po.snapshot_step_id
                JOIN operations op ON op.id = spts.operation_id
                WHERE DATE(vm.created_at AT TIME ZONE 'Asia/Kolkata') BETWEEN :fromDate AND :toDate
                  AND po.status IN ('PENDING','WAITING','READY','OPENED')
                  AND (CAST(:vendorId AS uuid) IS NULL OR vm.vendor_id = CAST(:vendorId AS uuid))
                  AND (CAST(:sectionId AS uuid) IS NULL OR op.section_id = CAST(:sectionId AS uuid))
                  AND (CAST(:productId AS uuid) IS NULL OR sp.product_id = CAST(:productId AS uuid))
                  AND (CAST(:operationId AS uuid) IS NULL OR op.id = CAST(:operationId AS uuid))
                  AND (CAST(:scNumber AS text) IS NULL OR LOWER(sh.sc_number) LIKE LOWER(CONCAT('%', CAST(:scNumber AS text), '%')))
                  AND (CAST(:poNumber AS text) IS NULL OR LOWER(COALESCE(pur.po_number, '')) LIKE LOWER(CONCAT('%', CAST(:poNumber AS text), '%')))
                """, params, Long.class);

        long totAssigned = 0, totPending = 0, totAtQc = 0, totCompleted = 0, totFailed = 0;
        for (java.util.Map<String, Object> r : byUser) {
            totAssigned += ((Number) r.get("assigned")).longValue();
            totPending += ((Number) r.get("pending")).longValue();
            totAtQc += ((Number) r.get("at_qc")).longValue();
            totCompleted += ((Number) r.get("completed")).longValue();
            totFailed += ((Number) r.get("failed")).longValue();
        }
        java.util.Map<String, Object> totals = new java.util.LinkedHashMap<>();
        totals.put("assigned", totAssigned);
        totals.put("pending", totPending);
        totals.put("atQc", totAtQc);
        totals.put("completed", totCompleted);
        totals.put("failed", totFailed);
        totals.put("withVendor", withVendor != null ? withVendor : 0L);

        java.util.Map<String, Object> res = new java.util.LinkedHashMap<>();
        res.put("totals", totals);
        res.put("byUser", byUser);
        return res;
    }

    public List<PmSectionBoardResponse.BoardStepSummary> findBoardStepSummaries(LocalDate date, UUID sectionIdFilter) {
        Objects.requireNonNull(date, "date must not be null");
        StringBuilder sql = new StringBuilder("""
                WITH step_ops AS (
                    SELECT spts.id AS snapshot_step_id,
                           COALESCE(SUM(CASE
                               WHEN po.status = 'READY'
                                AND pc.status IN ('IN_PRODUCTION', 'IN_PRODUCTION_REWORK', 'IN_PRODUCTION_EXTRA_PROCESS')
                               THEN 1 ELSE 0 END), 0) AS ready_cnt,
                           COALESCE(SUM(CASE WHEN po.status = 'OPENED' THEN 1 ELSE 0 END), 0) AS opened_cnt,
                           COALESCE(SUM(CASE WHEN po.status = 'QC_PENDING' THEN 1 ELSE 0 END), 0) AS qc_pending_cnt,
                           COALESCE(SUM(CASE WHEN po.status = 'QC_IN_PROGRESS' THEN 1 ELSE 0 END), 0) AS qc_in_progress_cnt
                      FROM sc_product_template_steps spts
                      JOIN sc_headers sh ON sh.id = spts.sc_id
                      LEFT JOIN piece_operations po ON po.snapshot_step_id = spts.id AND po.sc_id = spts.sc_id
                      LEFT JOIN pieces pc ON pc.id = po.piece_id AND pc.sc_id = po.sc_id
                     WHERE sh.status = 'ACTIVE'
                       AND spts.node_type = 'OPERATION'
                       AND spts.scoped_piece_id IS NULL
                       AND (pc.id IS NULL OR pc.status NOT IN ('REJECTED', 'CANCELLED', 'AWAITING_REPLACEMENT_RELEASE'))
                     GROUP BY spts.id
                ),
                step_entries AS (
                    SELECT d.snapshot_step_id,
                           COUNT(*) FILTER (WHERE d.is_released = TRUE AND d.priority_date = ?) AS active_entry_count,
                           COUNT(DISTINCT d.operator_id) FILTER (WHERE d.is_released = TRUE AND d.priority_date = ?) AS operator_count,
                           COALESCE(SUM(CASE WHEN d.is_released = TRUE AND d.priority_date = ? AND NOT u.active THEN 1 ELSE 0 END), 0) AS assignee_inactive_count,
                           COALESCE(SUM(CASE WHEN d.is_released = FALSE THEN COALESCE(d.target_quantity, 0) ELSE 0 END), 0) AS unreleased_count
                      FROM daily_priority_entries d
                      JOIN users u ON u.id = d.operator_id
                     WHERE d.status = 'ACTIVE'
                       AND ((d.is_released = TRUE AND d.priority_date = ?) OR d.is_released = FALSE)
                     GROUP BY d.snapshot_step_id
                )
                SELECT sec.id AS section_id,
                       sec.code AS section_code,
                       sec.name AS section_name,
                       sh.id AS sc_id,
                       sh.sc_number,
                       sp.id AS sc_product_id,
                       p.name AS product_name,
                       spts.id AS snapshot_step_id,
                       spts.step_order,
                       op.id AS operation_id,
                       op.code AS operation_code,
                       op.name AS operation_name,
                       COALESCE(se.active_entry_count, 0) AS active_entry_count,
                       COALESCE(se.operator_count, 0) AS operator_count,
                       COALESCE(so.ready_cnt, 0) AS ready_piece_count,
                       COALESCE(so.opened_cnt, 0) AS opened_piece_count,
                       COALESCE(so.qc_pending_cnt, 0) AS qc_pending_piece_count,
                       COALESCE(so.qc_in_progress_cnt, 0) AS qc_in_progress_piece_count,
                       CASE WHEN COALESCE(se.active_entry_count, 0) = 0
                            THEN COALESCE(so.ready_cnt, 0) ELSE 0 END AS unassigned_ready_piece_count,
                       COALESCE(se.assignee_inactive_count, 0) AS assignee_inactive_count,
                       COALESCE(se.unreleased_count, 0) AS unreleased_count
                  FROM sc_product_template_steps spts
                  JOIN sc_headers sh ON sh.id = spts.sc_id
                  JOIN sc_products sp ON sp.id = spts.sc_product_id AND sp.sc_id = spts.sc_id
                  JOIN products p ON p.id = sp.product_id
                  JOIN operations op ON op.id = spts.operation_id
                  JOIN sections sec ON sec.id = op.section_id
                  LEFT JOIN step_ops so ON so.snapshot_step_id = spts.id
                  LEFT JOIN step_entries se ON se.snapshot_step_id = spts.id
                 WHERE sh.status = 'ACTIVE'
                   AND spts.node_type = 'OPERATION'
                   AND spts.scoped_piece_id IS NULL
                   AND op.kind IN ('IN_HOUSE', 'VENDOR')
                """);
        List<Object> params = new ArrayList<>();
        Date sqlDate = Date.valueOf(date);
        params.add(sqlDate);
        params.add(sqlDate);
        params.add(sqlDate);
        params.add(sqlDate);
        if (sectionIdFilter != null) {
            sql.append(" AND sec.id = ?");
            params.add(sectionIdFilter);
        }
        sql.append(" ORDER BY sec.code ASC, sh.created_at ASC, sp.id ASC, spts.step_order ASC");

        return requireJdbc().query(
                sql.toString(),
                (rs, rn) -> new PmSectionBoardResponse.BoardStepSummary(
                        MasterDataQuerySupport.readUuid(rs, "section_id"),
                        rs.getString("section_code"),
                        rs.getString("section_name"),
                        MasterDataQuerySupport.readUuid(rs, "sc_id"),
                        rs.getString("sc_number"),
                        MasterDataQuerySupport.readUuid(rs, "sc_product_id"),
                        rs.getString("product_name"),
                        MasterDataQuerySupport.readUuid(rs, "snapshot_step_id"),
                        rs.getInt("step_order"),
                        MasterDataQuerySupport.readUuid(rs, "operation_id"),
                        rs.getString("operation_code"),
                        rs.getString("operation_name"),
                        rs.getLong("active_entry_count"),
                        rs.getLong("operator_count"),
                        rs.getLong("ready_piece_count"),
                        rs.getLong("opened_piece_count"),
                        rs.getLong("qc_pending_piece_count"),
                        rs.getLong("qc_in_progress_piece_count"),
                        rs.getLong("unassigned_ready_piece_count"),
                        rs.getLong("assignee_inactive_count"),
                        rs.getLong("unreleased_count")),
                params.toArray());
    }

    @Override
    public long countBoardPieces(LocalDate date, UUID sectionId, UUID operationId, String status) {
        StringBuilder sql = new StringBuilder("""
                SELECT COUNT(*)
                  FROM piece_operations po
                  JOIN pieces pc ON pc.id = po.piece_id AND pc.sc_id = po.sc_id
                  JOIN sc_headers sh ON sh.id = po.sc_id
                  JOIN sc_product_template_steps spts ON spts.id = po.snapshot_step_id AND spts.sc_id = po.sc_id
                  JOIN operations op ON op.id = spts.operation_id
                 WHERE sh.status = 'ACTIVE'
                   AND (CASE
    WHEN po.route_type IS NOT NULL THEN po.route_type
    WHEN po.vendor_mark_id IS NOT NULL OR po.vendor_dc_tracker_id IS NOT NULL THEN 'VENDOR'
    WHEN po.daily_priority_entry_id IS NOT NULL OR po.scheduled_operator_id IS NOT NULL THEN 'IN_HOUSE'
    ELSE op.kind
END) = 'IN_HOUSE'
                   AND pc.status NOT IN ('REJECTED', 'CANCELLED', 'AWAITING_REPLACEMENT_RELEASE')
                """);
        List<Object> params = new ArrayList<>();
        appendBoardPieceFilters(sql, params, sectionId, operationId, status);
        Long cnt = requireJdbc().queryForObject(sql.toString(), Long.class, params.toArray());
        return cnt == null ? 0L : cnt;
    }

    @Override
    public List<PmBoardPiecesResponse.BoardPieceItem> findBoardPieces(
            LocalDate date, UUID sectionId, UUID operationId, String status, int limit, int offset) {
        Objects.requireNonNull(date, "date must not be null");
        StringBuilder sql = new StringBuilder("""
                SELECT po.id AS piece_operation_id,
                       pc.id AS piece_id,
                       pc.serial_number,
                       pc.serial_no,
                       pc.status AS piece_status,
                       po.status AS operation_status,
                       sh.id AS sc_id,
                       sh.sc_number,
                       sp.id AS sc_product_id,
                       p.name AS product_name,
                       spts.id AS snapshot_step_id,
                       spts.step_order,
                       op.id AS operation_id,
                       op.code AS operation_code,
                       op.name AS operation_name,
                       op.section_id,
                       d.operator_id AS assigned_operator_id,
                       u.name AS assigned_operator_name,
                       COALESCE(NOT u.active, FALSE) AS assignee_inactive,
                       d.priority_rank,
                       po.version
                  FROM piece_operations po
                  JOIN pieces pc ON pc.id = po.piece_id AND pc.sc_id = po.sc_id
                  JOIN sc_headers sh ON sh.id = po.sc_id
                  JOIN sc_products sp ON sp.id = pc.sc_product_id AND sp.sc_id = pc.sc_id
                  JOIN products p ON p.id = sp.product_id
                  JOIN sc_product_template_steps spts ON spts.id = po.snapshot_step_id AND spts.sc_id = po.sc_id
                  JOIN operations op ON op.id = spts.operation_id
                  LEFT JOIN daily_priority_entries d
                    ON d.snapshot_step_id = spts.id
                   AND d.sc_product_id = sp.id
                   AND d.priority_date = ?
                   AND d.status = 'ACTIVE'
                   AND d.is_released = TRUE
                  LEFT JOIN users u ON u.id = d.operator_id
                 WHERE sh.status = 'ACTIVE'
                   AND (CASE
    WHEN po.route_type IS NOT NULL THEN po.route_type
    WHEN po.vendor_mark_id IS NOT NULL OR po.vendor_dc_tracker_id IS NOT NULL THEN 'VENDOR'
    WHEN po.daily_priority_entry_id IS NOT NULL OR po.scheduled_operator_id IS NOT NULL THEN 'IN_HOUSE'
    ELSE op.kind
END) = 'IN_HOUSE'
                   AND pc.status NOT IN ('REJECTED', 'CANCELLED', 'AWAITING_REPLACEMENT_RELEASE')
                """);
        List<Object> params = new ArrayList<>();
        params.add(Date.valueOf(date));
        appendBoardPieceFilters(sql, params, sectionId, operationId, status);
        sql.append(" ORDER BY sh.created_at ASC, spts.step_order ASC, pc.serial_no ASC LIMIT ? OFFSET ?");
        params.add(limit);
        params.add(offset);

        return requireJdbc().query(
                sql.toString(),
                (rs, rn) -> new PmBoardPiecesResponse.BoardPieceItem(
                        MasterDataQuerySupport.readUuid(rs, "piece_operation_id"),
                        MasterDataQuerySupport.readUuid(rs, "piece_id"),
                        rs.getString("serial_number"),
                        rs.getInt("serial_no"),
                        rs.getString("piece_status"),
                        rs.getString("operation_status"),
                        MasterDataQuerySupport.readUuid(rs, "sc_id"),
                        rs.getString("sc_number"),
                        MasterDataQuerySupport.readUuid(rs, "sc_product_id"),
                        rs.getString("product_name"),
                        MasterDataQuerySupport.readUuid(rs, "snapshot_step_id"),
                        rs.getInt("step_order"),
                        MasterDataQuerySupport.readUuid(rs, "operation_id"),
                        rs.getString("operation_code"),
                        rs.getString("operation_name"),
                        MasterDataQuerySupport.readUuid(rs, "section_id"),
                        MasterDataQuerySupport.readUuid(rs, "assigned_operator_id"),
                        rs.getString("assigned_operator_name"),
                        rs.getBoolean("assignee_inactive"),
                        rs.getObject("priority_rank", Integer.class),
                        rs.getLong("version")),
                params.toArray());
    }

    private static void appendQcFilters(
            StringBuilder sql,
            List<Object> params,
            LocalDate date,
            UUID scId,
            UUID scProductId,
            UUID snapshotStepId,
            String status,
            Set<UUID> restrictedSectionIds) {
        if (date != null) {
            sql.append(" AND CAST(sh.created_at AS DATE) = ?");
            params.add(Date.valueOf(date));
        }
        if (scId != null) {
            sql.append(" AND sh.id = ?");
            params.add(scId);
        }
        if (scProductId != null) {
            sql.append(" AND pc.sc_product_id = ?");
            params.add(scProductId);
        }
        if (snapshotStepId != null) {
            sql.append(" AND po.snapshot_step_id = ?");
            params.add(snapshotStepId);
        }
        if (status != null && !status.isBlank()) {
            sql.append(" AND po.status = ?");
            params.add(status.trim().toUpperCase());
        }
        if (restrictedSectionIds != null) {
            String placeholders = String.join(",", Collections.nCopies(restrictedSectionIds.size(), "?"));
            sql.append(" AND op.section_id IN (").append(placeholders).append(")");
            params.addAll(restrictedSectionIds);
        }
    }

    private static void appendBoardPieceFilters(
            StringBuilder sql, List<Object> params, UUID sectionId, UUID operationId, String status) {
        if (sectionId != null) {
            sql.append(" AND op.section_id = ?");
            params.add(sectionId);
        }
        if (operationId != null) {
            sql.append(" AND op.id = ?");
            params.add(operationId);
        }
        if (status != null && !status.isBlank()) {
            sql.append(" AND po.status = ?");
            params.add(status.trim().toUpperCase());
        }
    }

    private JdbcTemplate requireJdbc() {
        if (jdbcTemplate == null) {
            throw new IllegalStateException("JdbcTemplate is not available");
        }
        return jdbcTemplate;
    }
}
