package com.velan.production.execution.traceability;

import com.velan.production.execution.traceability.TraceabilityDtos.ParameterTraceRow;
import com.velan.production.execution.traceability.TraceabilityDtos.PieceEventTraceItem;
import com.velan.production.execution.traceability.TraceabilityDtos.PieceTraceDetail;
import com.velan.production.execution.traceability.TraceabilityDtos.PieceTraceSummary;
import com.velan.production.execution.traceability.TraceabilityDtos.PmDispositionTraceItem;
import com.velan.production.execution.traceability.TraceabilityDtos.ProductTraceSummary;
import com.velan.production.execution.traceability.TraceabilityDtos.QcExceptionTraceItem;
import com.velan.production.execution.traceability.TraceabilityDtos.ReplacementLink;
import com.velan.production.execution.traceability.TraceabilityDtos.ScTraceDetail;
import com.velan.production.execution.traceability.TraceabilityDtos.ScTraceSummary;
import com.velan.production.execution.traceability.TraceabilityDtos.ScTraceSummaryPage;
import com.velan.production.execution.traceability.TraceabilityDtos.StepTraceItem;
import com.velan.production.execution.traceability.TraceabilityDtos.VendorReworkTraceItem;
import com.velan.production.shared.error.NotFoundException;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Set-based read-only JDBC repository for Piece Traceability (no N+1 loops).
 */
@Repository
public class JdbcPieceTraceabilityRepository {

    private static final int MAX_EXPORT_PIECES = 500;
    private static final Set<String> TERMINAL_OP_STATUSES =
            com.velan.production.shared.persistence.StageClassification.TERMINAL_OP_STATUSES;

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcPieceTraceabilityRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public ScTraceSummaryPage listSizeCards(String q, String status, String source, int page, int size) {
        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), 100);
        int offset = safePage * safeSize;

        StringBuilder where = new StringBuilder(" WHERE 1=1 ");
        MapSqlParameterSource params = new MapSqlParameterSource();

        if (q != null && !q.isBlank()) {
            where.append(" AND (LOWER(sh.sc_number) LIKE :q OR LOWER(COALESCE(po.po_number, '')) LIKE :q) ");
            params.addValue("q", "%" + q.trim().toLowerCase(Locale.ROOT) + "%");
        }
        if (source != null && !source.isBlank() && !"ALL".equalsIgnoreCase(source)) {
            where.append(" AND sh.source = :source ");
            params.addValue("source", source.trim().toUpperCase(Locale.ROOT));
        }
        if (status != null && !status.isBlank() && !"ALL".equalsIgnoreCase(status)) {
            String upperStatus = status.trim().toUpperCase(Locale.ROOT);
            if ("COMPLETED".equals(upperStatus)) {
                where.append("""
                         AND sh.status = 'ACTIVE'
                         AND EXISTS (SELECT 1 FROM pieces pc WHERE pc.sc_id = sh.id)
                         AND NOT EXISTS (
                             SELECT 1 FROM pieces pc
                             WHERE pc.sc_id = sh.id AND pc.status NOT IN ('COMPLETED', 'SCRAPPED', 'REJECTED', 'CANCELLED')
                         )
                        """);
            } else {
                where.append(" AND sh.status = :status ");
                params.addValue("status", upperStatus);
            }
        }

        String countSql = """
                SELECT COUNT(*)
                FROM sc_headers sh
                LEFT JOIN purchase_orders po ON po.id = sh.po_id
                """ + where;
        Long totalObj = jdbc.queryForObject(countSql, params, Long.class);
        long total = totalObj != null ? totalObj : 0L;

        params.addValue("limit", safeSize);
        params.addValue("offset", offset);

        String sql = """
                SELECT
                    sh.id,
                    sh.sc_number,
                    po.po_number,
                    sh.status,
                    sh.source,
                    sh.created_at,
                    COALESCE((SELECT COUNT(*) FROM sc_products sp WHERE sp.sc_id = sh.id), 0) AS product_count,
                    COALESCE(p_agg.piece_count, 0) AS piece_count,
                    COALESCE(p_agg.completed_pieces, 0) AS completed_pieces,
                    COALESCE(p_agg.failed_or_hold_pieces, 0) AS failed_or_hold_pieces,
                    COALESCE(p_agg.issue_pieces, 0) AS issue_pieces
                FROM sc_headers sh
                LEFT JOIN purchase_orders po ON po.id = sh.po_id
                LEFT JOIN (
                    SELECT
                        p.sc_id,
                        COUNT(*) AS piece_count,
                        COUNT(*) FILTER (WHERE p.status = 'COMPLETED') AS completed_pieces,
                        COUNT(*) FILTER (WHERE p.status IN ('ON_HOLD_QC_FAILED', 'REJECTED', 'SCRAPPED', 'AWAITING_REPLACEMENT_RELEASE')) AS failed_or_hold_pieces,
                        COUNT(*) FILTER (WHERE
                            p.status IN ('ON_HOLD_QC_FAILED', 'IN_PRODUCTION_REWORK', 'IN_PRODUCTION_EXTRA_PROCESS', 'REJECTED', 'SCRAPPED')
                            OR p.is_replacement = TRUE
                            OR EXISTS (SELECT 1 FROM qc_exceptions qe WHERE qe.piece_id = p.id)
                            OR EXISTS (SELECT 1 FROM piece_operations pop WHERE pop.piece_id = p.id AND pop.status IN ('FAILED', 'SUPERSEDED', 'CONCESSION_ACCEPTED'))
                            OR EXISTS (SELECT 1 FROM operator_values ov WHERE ov.piece_id = p.id AND ov.result = 'FAIL')
                            OR EXISTS (SELECT 1 FROM measurement_values mv WHERE mv.piece_id = p.id AND mv.result = 'FAIL')
                        ) AS issue_pieces
                    FROM pieces p
                    GROUP BY p.sc_id
                ) p_agg ON p_agg.sc_id = sh.id
                """ + where + """
                ORDER BY sh.created_at DESC, sh.sc_number DESC
                LIMIT :limit OFFSET :offset
                """;

        List<ScTraceSummary> items = jdbc.query(sql, params, JdbcPieceTraceabilityRepository::mapScSummary);
        int totalPages = total == 0 ? 1 : (int) Math.ceil((double) total / safeSize);
        return new ScTraceSummaryPage(items, safePage, safeSize, total, totalPages);
    }

    public ScTraceDetail getScDetail(UUID scId) {
        ScTraceSummary sc = jdbc.query("""
                SELECT
                    sh.id,
                    sh.sc_number,
                    po.po_number,
                    sh.status,
                    sh.source,
                    sh.created_at,
                    COALESCE((SELECT COUNT(*) FROM sc_products sp WHERE sp.sc_id = sh.id), 0) AS product_count,
                    COALESCE((SELECT COUNT(*) FROM pieces p WHERE p.sc_id = sh.id), 0) AS piece_count,
                    COALESCE((SELECT COUNT(*) FROM pieces p WHERE p.sc_id = sh.id AND p.status = 'COMPLETED'), 0) AS completed_pieces,
                    COALESCE((SELECT COUNT(*) FROM pieces p WHERE p.sc_id = sh.id AND p.status IN ('ON_HOLD_QC_FAILED', 'REJECTED', 'SCRAPPED', 'AWAITING_REPLACEMENT_RELEASE')), 0) AS failed_or_hold_pieces,
                    COALESCE((SELECT COUNT(*) FROM pieces p WHERE p.sc_id = sh.id AND (
                        p.status IN ('ON_HOLD_QC_FAILED', 'IN_PRODUCTION_REWORK', 'IN_PRODUCTION_EXTRA_PROCESS', 'REJECTED', 'SCRAPPED')
                        OR p.is_replacement = TRUE
                        OR EXISTS (SELECT 1 FROM qc_exceptions qe WHERE qe.piece_id = p.id)
                        OR EXISTS (SELECT 1 FROM piece_operations pop WHERE pop.piece_id = p.id AND pop.status IN ('FAILED', 'SUPERSEDED', 'CONCESSION_ACCEPTED'))
                        OR EXISTS (SELECT 1 FROM operator_values ov WHERE ov.piece_id = p.id AND ov.result = 'FAIL')
                        OR EXISTS (SELECT 1 FROM measurement_values mv WHERE mv.piece_id = p.id AND mv.result = 'FAIL')
                    )), 0) AS issue_pieces
                FROM sc_headers sh
                LEFT JOIN purchase_orders po ON po.id = sh.po_id
                WHERE sh.id = :scId
                """, new MapSqlParameterSource("scId", scId), JdbcPieceTraceabilityRepository::mapScSummary)
                .stream()
                .findFirst()
                .orElseThrow(() -> new NotFoundException("Size Card not found: " + scId));

        List<ProductTraceSummary> products = jdbc.query("""
                SELECT
                    sp.id AS sc_product_id,
                    sp.product_id,
                    pr.name AS product_name,
                    sp.quantity,
                    COALESCE(p_agg.piece_count, 0) AS piece_count,
                    COALESCE((
                        SELECT COUNT(*)
                        FROM sc_product_template_steps s
                        WHERE s.sc_product_id = sp.id
                          AND s.node_type IN ('OPERATION', 'QC')
                          AND s.scoped_piece_id IS NULL
                    ), 0) AS step_count,
                    COALESCE(p_agg.completed_pieces, 0) AS completed_pieces,
                    COALESCE(p_agg.in_progress_pieces, 0) AS in_progress_pieces,
                    COALESCE(p_agg.failed_or_hold_pieces, 0) AS failed_or_hold_pieces,
                    COALESCE(p_agg.scrapped_pieces, 0) AS scrapped_pieces,
                    COALESCE(p_agg.replacement_pieces, 0) AS replacement_pieces,
                    COALESCE(p_agg.issue_count, 0) AS issue_count
                FROM sc_products sp
                JOIN products pr ON pr.id = sp.product_id
                LEFT JOIN (
                    SELECT
                        p.sc_product_id,
                        COUNT(*) AS piece_count,
                        COUNT(*) FILTER (WHERE p.status = 'COMPLETED') AS completed_pieces,
                        COUNT(*) FILTER (WHERE p.status IN ('IN_PRODUCTION', 'IN_PRODUCTION_REWORK', 'IN_PRODUCTION_EXTRA_PROCESS')) AS in_progress_pieces,
                        COUNT(*) FILTER (WHERE p.status IN ('ON_HOLD_QC_FAILED', 'REJECTED', 'AWAITING_REPLACEMENT_RELEASE')) AS failed_or_hold_pieces,
                        COUNT(*) FILTER (WHERE p.status = 'SCRAPPED') AS scrapped_pieces,
                        COUNT(*) FILTER (WHERE p.is_replacement = TRUE) AS replacement_pieces,
                        COUNT(*) FILTER (WHERE
                            p.status IN ('ON_HOLD_QC_FAILED', 'IN_PRODUCTION_REWORK', 'IN_PRODUCTION_EXTRA_PROCESS', 'REJECTED', 'SCRAPPED')
                            OR p.is_replacement = TRUE
                            OR EXISTS (SELECT 1 FROM qc_exceptions qe WHERE qe.piece_id = p.id)
                            OR EXISTS (SELECT 1 FROM piece_operations pop WHERE pop.piece_id = p.id AND pop.status IN ('FAILED', 'SUPERSEDED', 'CONCESSION_ACCEPTED'))
                            OR EXISTS (SELECT 1 FROM operator_values ov WHERE ov.piece_id = p.id AND ov.result = 'FAIL')
                            OR EXISTS (SELECT 1 FROM measurement_values mv WHERE mv.piece_id = p.id AND mv.result = 'FAIL')
                            OR EXISTS (SELECT 1 FROM vendor_rework_cycle_pieces vrcp WHERE vrcp.piece_id = p.id)
                            OR EXISTS (
                                SELECT 1 FROM sc_product_template_steps s2
                                WHERE s2.sc_product_id = p.sc_product_id
                                  AND (s2.is_extra_process = TRUE OR s2.scoped_piece_id = p.id)
                            )
                        ) AS issue_count
                    FROM pieces p
                    GROUP BY p.sc_product_id
                ) p_agg ON p_agg.sc_product_id = sp.id
                WHERE sp.sc_id = :scId
                ORDER BY pr.name ASC, sp.created_at ASC
                """, new MapSqlParameterSource("scId", scId), (rs, rowNum) -> new ProductTraceSummary(
                rs.getObject("sc_product_id", UUID.class),
                rs.getObject("product_id", UUID.class),
                rs.getString("product_name"),
                rs.getInt("quantity"),
                rs.getInt("piece_count"),
                rs.getInt("step_count"),
                rs.getInt("completed_pieces"),
                rs.getInt("in_progress_pieces"),
                rs.getInt("failed_or_hold_pieces"),
                rs.getInt("scrapped_pieces"),
                rs.getInt("replacement_pieces"),
                rs.getInt("issue_count")));

        return new ScTraceDetail(sc, products);
    }

    public List<PieceTraceSummary> listPieces(UUID scProductId, String q, String status, Boolean issuesOnly) {
        // Confirm scProduct exists
        List<Map<String, Object>> exists = jdbc.queryForList(
                "SELECT sp.id, pr.name AS product_name FROM sc_products sp JOIN products pr ON pr.id = sp.product_id WHERE sp.id = :id",
                new MapSqlParameterSource("id", scProductId));
        if (exists.isEmpty()) {
            throw new NotFoundException("SC Product not found: " + scProductId);
        }
        String productName = String.valueOf(exists.getFirst().get("product_name"));

        MapSqlParameterSource params = new MapSqlParameterSource("scProductId", scProductId);
        StringBuilder where = new StringBuilder(" WHERE p.sc_product_id = :scProductId ");
        if (q != null && !q.isBlank()) {
            where.append(" AND LOWER(p.serial_number) LIKE :q ");
            params.addValue("q", "%" + q.trim().toLowerCase(Locale.ROOT) + "%");
        }
        if (status != null && !status.isBlank() && !"ALL".equalsIgnoreCase(status)) {
            where.append(" AND p.status = :status ");
            params.addValue("status", status.trim().toUpperCase(Locale.ROOT));
        }

        String sql = """
                SELECT
                    p.id AS piece_id,
                    p.serial_number,
                    p.status,
                    p.is_replacement,
                    (
                        SELECT COUNT(*)
                        FROM sc_product_template_steps s
                        WHERE s.sc_product_id = p.sc_product_id
                          AND s.node_type IN ('OPERATION', 'QC')
                          AND (s.scoped_piece_id IS NULL OR s.scoped_piece_id = p.id)
                    ) AS total_steps,
                    (
                        SELECT COUNT(DISTINCT po.snapshot_step_id)
                        FROM piece_operations po
                        WHERE po.piece_id = p.id
                          AND po.status IN ('PASSED', 'CONCESSION_ACCEPTED', 'BYPASSED', 'RESOLVED_BY_EXTRA', 'RESOLVED_BY_RETURN', 'COMPLETED')
                    ) AS completed_steps,
                    curr.op_name AS current_step_name,
                    curr.op_status AS current_op_status,
                    curr.has_curr_op,
                    curr.effective_route,
                    curr.has_priority_entry,
                    curr.priority_released,
                    curr.priority_date,
                    curr.vendor_mark_status,
                    COALESCE(curr.has_open_rm_rework, FALSE) AS has_open_rm_rework,
                    COALESCE(curr.has_open_rm_rework_dc, FALSE) AS has_open_rm_rework_dc,
                    (sp_hdr.packed_at IS NOT NULL) AS product_packed,
                    EXISTS (
                        SELECT 1 FROM sc_completion_summaries scs
                        WHERE scs.sc_id = sh_hdr.id AND scs.lifecycle_stage = 'DELIVERED'
                    ) AS sc_all_delivered,
                    (
                        p.status IN ('ON_HOLD_QC_FAILED', 'REJECTED', 'SCRAPPED')
                        OR EXISTS (SELECT 1 FROM piece_operations po WHERE po.piece_id = p.id AND po.status IN ('FAILED', 'SUPERSEDED', 'CONCESSION_ACCEPTED'))
                        OR EXISTS (SELECT 1 FROM operator_values ov WHERE ov.piece_id = p.id AND ov.result = 'FAIL')
                        OR EXISTS (SELECT 1 FROM measurement_values mv WHERE mv.piece_id = p.id AND mv.result = 'FAIL')
                        OR EXISTS (SELECT 1 FROM vendor_qc_verdicts vqv WHERE vqv.piece_id = p.id AND vqv.verdict = 'FAIL' AND vqv.apply_status <> 'CLEARED')
                    ) AS has_fail,
                    (
                        EXISTS (
                            SELECT 1 FROM operator_values ov
                            WHERE ov.piece_id = p.id
                              AND ov.val_numeric IS NOT NULL
                              AND (
                                  (ov.judged_min IS NOT NULL AND ov.val_numeric < ov.judged_min)
                                  OR (ov.judged_max IS NOT NULL AND ov.val_numeric > ov.judged_max)
                              )
                        )
                    ) AS has_oot,
                    EXISTS (SELECT 1 FROM qc_exceptions qe WHERE qe.piece_id = p.id) AS has_exception,
                    (
                        p.status = 'IN_PRODUCTION_REWORK'
                        OR EXISTS (SELECT 1 FROM vendor_rework_cycle_pieces vrcp WHERE vrcp.piece_id = p.id)
                        OR EXISTS (
                            SELECT 1 FROM piece_operations po
                            WHERE po.piece_id = p.id AND po.attempt_no > 1
                        )
                        OR EXISTS (
                            SELECT 1 FROM vendor_rework_cycle_pieces vrcp
                            JOIN vendor_rework_cycles vrc ON vrc.id = vrcp.rework_cycle_id
                            JOIN piece_operations po ON po.id = vrcp.piece_operation_id
                            WHERE po.piece_id = p.id
                              AND vrc.status NOT IN ('PASSED', 'CLOSED', 'CLOSED_NO_REWORK', 'FAILED_REWORK')
                        )
                    ) AS has_rework,
                    (
                        p.status = 'IN_PRODUCTION_EXTRA_PROCESS'
                        OR EXISTS (
                            SELECT 1 FROM sc_product_template_steps s
                            WHERE s.sc_product_id = p.sc_product_id
                              AND (s.is_extra_process = TRUE OR s.scoped_piece_id = p.id)
                              AND (s.scoped_piece_id IS NULL OR s.scoped_piece_id = p.id)
                        )
                    ) AS has_extra_or_adhoc,
                    EXISTS (
                        SELECT 1 FROM sc_product_dynamic_values dv
                        WHERE dv.sc_product_id = p.sc_product_id
                    ) AS has_dynamic_specs,
                    EXISTS (
                        SELECT 1 FROM measurement_values mv
                        WHERE mv.piece_id = p.id
                    ) AS has_qc_values,
                    GREATEST(
                        p.updated_at,
                        COALESCE((SELECT MAX(pe.occurred_at) FROM piece_events pe WHERE pe.piece_id = p.id), p.updated_at)
                    ) AS last_activity_at
                FROM pieces p
                JOIN sc_products sp_hdr ON sp_hdr.id = p.sc_product_id
                JOIN sc_headers sh_hdr ON sh_hdr.id = p.sc_id
                LEFT JOIN LATERAL (
                    SELECT
                        TRUE AS has_curr_op,
                        CASE
                            WHEN s.node_type = 'QC' AND op.name IS NULL THEN 'QC Inspection'
                            ELSE COALESCE(op.name, s.node_type)
                        END AS op_name,
                        po.status AS op_status,
                        CASE
                            WHEN po.route_type IS NOT NULL THEN po.route_type
                            WHEN po.vendor_mark_id IS NOT NULL OR po.vendor_dc_tracker_id IS NOT NULL THEN 'VENDOR'
                            ELSE 'IN_HOUSE'
                        END AS effective_route,
                        (po.daily_priority_entry_id IS NOT NULL) AS has_priority_entry,
                        COALESCE(dpe.is_released, FALSE) AS priority_released,
                        dpe.priority_date AS priority_date,
                        vm.status AS vendor_mark_status,
                        (
                            vm.verification_mode IN ('RM', 'SINGLE')
                            AND EXISTS (
                                SELECT 1
                                FROM vendor_rework_cycle_pieces vrcp
                                JOIN vendor_rework_cycles vrc ON vrc.id = vrcp.rework_cycle_id
                                WHERE vrcp.piece_operation_id = po.id
                                  AND vrc.status NOT IN ('PASSED', 'CLOSED', 'CLOSED_NO_REWORK', 'FAILED_REWORK')
                            )
                        ) AS has_open_rm_rework,
                        (
                            vm.verification_mode IN ('RM', 'SINGLE')
                            AND EXISTS (
                                SELECT 1
                                FROM vendor_rework_cycle_pieces vrcp
                                JOIN vendor_rework_cycles vrc ON vrc.id = vrcp.rework_cycle_id
                                WHERE vrcp.piece_operation_id = po.id
                                  AND vrc.status NOT IN ('PASSED', 'CLOSED', 'CLOSED_NO_REWORK', 'FAILED_REWORK')
                                  AND (
                                      vrc.status IN ('RE_DISPATCHED', 'REWORK_DC_RAISED', 'PARTIALLY_RETURNED')
                                      OR (vrc.rework_dc_number IS NOT NULL AND btrim(vrc.rework_dc_number) <> '')
                                  )
                            )
                        ) AS has_open_rm_rework_dc
                    FROM piece_operations po
                    JOIN sc_product_template_steps s ON s.id = po.snapshot_step_id
                    LEFT JOIN operations op ON op.id = s.operation_id
                    LEFT JOIN daily_priority_entries dpe ON dpe.id = po.daily_priority_entry_id
                    LEFT JOIN vendor_marks vm ON vm.id = po.vendor_mark_id
                    WHERE po.piece_id = p.id
                      AND po.status NOT IN ('SUPERSEDED', 'CANCELLED', 'PASSED', 'CONCESSION_ACCEPTED', 'BYPASSED', 'RESOLVED_BY_EXTRA', 'RESOLVED_BY_RETURN', 'COMPLETED')
                    ORDER BY
                        CASE WHEN po.status = 'FAILED' THEN 0 ELSE 1 END,
                        s.step_order ASC,
                        s.is_extra_process ASC,
                        po.attempt_no DESC
                    LIMIT 1
                ) curr ON TRUE
                """ + where + """
                ORDER BY p.serial_no ASC, p.serial_number ASC
                """;

        java.time.LocalDate todayIst = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata"));
        List<PieceTraceSummary> rows = jdbc.query(sql, params, (rs, rowNum) -> {
            String serial = rs.getString("serial_number");
            java.sql.Date pd = rs.getDate("priority_date");
            var stage = com.velan.production.shared.persistence.StageClassification.classifyPiece(
                    new com.velan.production.shared.persistence.StageClassification.PieceStageInput(
                            rs.getString("status"),
                            Boolean.TRUE.equals(rs.getObject("has_curr_op", Boolean.class)),
                            rs.getString("current_op_status"),
                            rs.getString("effective_route"),
                            Boolean.TRUE.equals(rs.getObject("has_priority_entry", Boolean.class)),
                            Boolean.TRUE.equals(rs.getObject("priority_released", Boolean.class)),
                            pd != null ? pd.toLocalDate() : null,
                            rs.getString("vendor_mark_status"),
                            rs.getBoolean("product_packed"),
                            rs.getBoolean("sc_all_delivered"),
                            todayIst,
                            Boolean.TRUE.equals(rs.getObject("has_open_rm_rework", Boolean.class)),
                            Boolean.TRUE.equals(rs.getObject("has_open_rm_rework_dc", Boolean.class))));
            return new PieceTraceSummary(
                    rs.getObject("piece_id", UUID.class),
                    serial,
                    formatDisplayLabel(productName, serial),
                    rs.getString("status"),
                    stage.key(),
                    stage.label(),
                    rs.getBoolean("is_replacement"),
                    rs.getString("current_step_name"),
                    rs.getString("current_op_status"),
                    rs.getInt("completed_steps"),
                    rs.getInt("total_steps"),
                    rs.getBoolean("has_fail"),
                    rs.getBoolean("has_oot"),
                    rs.getBoolean("has_exception"),
                    rs.getBoolean("has_rework"),
                    rs.getBoolean("has_extra_or_adhoc"),
                    rs.getBoolean("has_dynamic_specs"),
                    rs.getBoolean("has_qc_values"),
                    toInstant(rs.getTimestamp("last_activity_at")));
        });

        if (Boolean.TRUE.equals(issuesOnly)) {
            return rows.stream().filter(p -> p.hasAnyIssue()).toList();
        }
        return rows;
    }

    public PieceTraceDetail getPieceTrace(UUID pieceId) {
        List<PieceTraceDetail> list = loadPieceTraces(List.of(pieceId));
        if (list.isEmpty()) {
            throw new NotFoundException("Piece not found: " + pieceId);
        }
        return list.getFirst();
    }

    public List<PieceTraceDetail> getProductTracesForExport(UUID scProductId) {
        List<UUID> pieceIds = jdbc.queryForList("""
                SELECT id FROM pieces
                WHERE sc_product_id = :scProductId
                ORDER BY serial_no ASC, serial_number ASC
                LIMIT :limit
                """, new MapSqlParameterSource("scProductId", scProductId)
                .addValue("limit", MAX_EXPORT_PIECES), UUID.class);
        return pieceIds.isEmpty() ? List.of() : loadPieceTraces(pieceIds);
    }

    public List<PieceTraceDetail> getScTracesForExport(UUID scId) {
        List<UUID> pieceIds = jdbc.queryForList("""
                SELECT p.id
                FROM pieces p
                JOIN sc_products sp ON sp.id = p.sc_product_id
                JOIN products pr ON pr.id = sp.product_id
                WHERE p.sc_id = :scId
                ORDER BY pr.name ASC, p.serial_no ASC, p.serial_number ASC
                LIMIT :limit
                """, new MapSqlParameterSource("scId", scId)
                .addValue("limit", MAX_EXPORT_PIECES), UUID.class);
        return pieceIds.isEmpty() ? List.of() : loadPieceTraces(pieceIds);
    }

    public boolean isTraceableFile(UUID fileId) {
        Integer count = jdbc.queryForObject("""
                SELECT CASE
                    WHEN EXISTS (SELECT 1 FROM operator_values WHERE val_file_id = :fileId)
                      OR EXISTS (SELECT 1 FROM measurement_values WHERE val_file_id = :fileId)
                      OR EXISTS (SELECT 1 FROM drawing_documents WHERE file_id = :fileId)
                    THEN 1 ELSE 0
                END
                """, new MapSqlParameterSource("fileId", fileId), Integer.class);
        return count != null && count == 1;
    }

    public Map<String, Object> findScExportHeader(UUID scId) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT sh.sc_number, po.po_number, sh.status
                FROM sc_headers sh
                LEFT JOIN purchase_orders po ON po.id = sh.po_id
                WHERE sh.id = :scId
                """, new MapSqlParameterSource("scId", scId));
        if (rows.isEmpty()) {
            throw new NotFoundException("Size Card not found: " + scId);
        }
        return rows.getFirst();
    }

    public Map<String, Object> findProductExportHeader(UUID scProductId) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT sh.sc_number, po.po_number, pr.name AS product_name, sp.quantity
                FROM sc_products sp
                JOIN sc_headers sh ON sh.id = sp.sc_id
                JOIN products pr ON pr.id = sp.product_id
                LEFT JOIN purchase_orders po ON po.id = sh.po_id
                WHERE sp.id = :scProductId
                """, new MapSqlParameterSource("scProductId", scProductId));
        if (rows.isEmpty()) {
            throw new NotFoundException("SC Product not found: " + scProductId);
        }
        return rows.getFirst();
    }

    /**
     * Loads full traceability for 1..N pieces in a constant number of SQL queries (no N+1).
     */
    private List<PieceTraceDetail> loadPieceTraces(List<UUID> pieceIds) {
        if (pieceIds.isEmpty()) {
            return List.of();
        }
        MapSqlParameterSource pieceParams = new MapSqlParameterSource("pieceIds", pieceIds);

        // 1. Piece + SC + Product headers
        List<PieceHeaderRow> headers = jdbc.query("""
                SELECT
                    sh.id AS sc_id,
                    sh.sc_number,
                    po.po_number,
                    sh.status AS sc_status,
                    sh.source AS sc_source,
                    sp.id AS sc_product_id,
                    sp.product_id,
                    pr.name AS product_name,
                    sp.quantity AS product_quantity,
                    p.id AS piece_id,
                    p.serial_number,
                    p.status AS piece_status,
                    p.is_replacement
                FROM pieces p
                JOIN sc_products sp ON sp.id = p.sc_product_id
                JOIN sc_headers sh ON sh.id = sp.sc_id
                JOIN products pr ON pr.id = sp.product_id
                LEFT JOIN purchase_orders po ON po.id = sh.po_id
                WHERE p.id IN (:pieceIds)
                """, pieceParams, (rs, rowNum) -> new PieceHeaderRow(
                rs.getObject("sc_id", UUID.class),
                rs.getString("sc_number"),
                rs.getString("po_number"),
                rs.getString("sc_status"),
                rs.getString("sc_source"),
                rs.getObject("sc_product_id", UUID.class),
                rs.getObject("product_id", UUID.class),
                rs.getString("product_name"),
                rs.getInt("product_quantity"),
                rs.getObject("piece_id", UUID.class),
                rs.getString("serial_number"),
                rs.getString("piece_status"),
                rs.getBoolean("is_replacement")));

        if (headers.isEmpty()) {
            return List.of();
        }

        Map<UUID, PieceHeaderRow> headerById = new HashMap<>();
        Set<UUID> scProductIds = new HashSet<>();
        for (PieceHeaderRow h : headers) {
            headerById.put(h.pieceId(), h);
            scProductIds.add(h.scProductId());
        }

        // 2. Replacement lineage
        Map<UUID, ReplacementLink> originalByRepl = new HashMap<>();
        Map<UUID, List<ReplacementLink>> replsByOrig = new HashMap<>();
        jdbc.query("""
                SELECT
                    l.original_piece_id,
                    op.serial_number AS orig_serial,
                    op.status AS orig_status,
                    l.replacement_piece_id,
                    rp.serial_number AS repl_serial,
                    rp.status AS repl_status,
                    l.lineage_depth
                FROM piece_replacement_lineage l
                JOIN pieces op ON op.id = l.original_piece_id
                JOIN pieces rp ON rp.id = l.replacement_piece_id
                WHERE l.original_piece_id IN (:pieceIds) OR l.replacement_piece_id IN (:pieceIds)
                ORDER BY l.lineage_depth ASC, l.created_at ASC
                """, pieceParams, rs -> {
            UUID origId = rs.getObject("original_piece_id", UUID.class);
            UUID replId = rs.getObject("replacement_piece_id", UUID.class);
            int depth = rs.getInt("lineage_depth");
            originalByRepl.put(replId, new ReplacementLink(origId, rs.getString("orig_serial"), rs.getString("orig_status"), depth));
            replsByOrig.computeIfAbsent(origId, k -> new ArrayList<>())
                    .add(new ReplacementLink(replId, rs.getString("repl_serial"), rs.getString("repl_status"), depth));
        });

        // 3. Template steps for all involved sc_products
        MapSqlParameterSource spParams = new MapSqlParameterSource("scProductIds", scProductIds);
        Map<UUID, List<TemplateStepRow>> stepsByProduct = new HashMap<>();
        jdbc.query("""
                SELECT
                    s.id AS snapshot_step_id,
                    s.sc_product_id,
                    s.step_order,
                    s.node_type,
                    s.is_extra_process,
                    s.scoped_piece_id,
                    op.code AS operation_code,
                    op.name AS operation_name,
                    op.kind AS operation_kind
                FROM sc_product_template_steps s
                LEFT JOIN operations op ON op.id = s.operation_id
                WHERE s.sc_product_id IN (:scProductIds)
                  AND s.node_type IN ('OPERATION', 'QC')
                ORDER BY s.step_order ASC, s.id ASC
                """, spParams, rs -> {
            UUID spId = rs.getObject("sc_product_id", UUID.class);
            String nodeType = rs.getString("node_type");
            String opName = rs.getString("operation_name");
            String opCode = rs.getString("operation_code");
            String opKind = rs.getString("operation_kind");
            if (opName == null) {
                opName = "QC".equals(nodeType) ? "QC Inspection" : nodeType;
            }
            if (opKind == null) {
                opKind = "QC".equals(nodeType) ? "QC" : "IN_HOUSE";
            }
            stepsByProduct.computeIfAbsent(spId, k -> new ArrayList<>()).add(new TemplateStepRow(
                    rs.getObject("snapshot_step_id", UUID.class),
                    rs.getInt("step_order"),
                    nodeType,
                    opCode,
                    opName,
                    opKind,
                    rs.getBoolean("is_extra_process"),
                    rs.getObject("scoped_piece_id", UUID.class)));
        });

        // 4. All step parameters + dynamic targets/min/max + master description
        Map<UUID, List<StepParamSpec>> paramsByStep = new HashMap<>();
        jdbc.query("""
                SELECT
                    sp.id AS step_parameter_id,
                    sp.snapshot_step_id,
                    sp.param_order,
                    sp.code,
                    sp.name,
                    mp.description AS param_description,
                    sp.kind,
                    sp.data_type,
                    sp.unit,
                    sp.source_parameter_id,
                    sp.expected_numeric,
                    sp.expected_bool,
                    sp.expected_option_code,
                    sp.expected_option_label,
                    (dv.id IS NOT NULL) AS has_dynamic_spec,
                    dv.target_value,
                    dv.min_value,
                    dv.max_value
                FROM sc_product_step_parameters sp
                LEFT JOIN sc_product_dynamic_values dv
                  ON dv.snapshot_step_id = sp.snapshot_step_id
                 AND dv.step_parameter_id = sp.id
                LEFT JOIN parameters mp
                  ON mp.id = sp.source_parameter_id
                WHERE sp.sc_product_id IN (:scProductIds)
                ORDER BY sp.param_order ASC, sp.code ASC
                """, spParams, rs -> {
            UUID stepId = rs.getObject("snapshot_step_id", UUID.class);
            boolean hasDynSpec = rs.getBoolean("has_dynamic_spec");
            BigDecimal target = rs.getBigDecimal("target_value");
            BigDecimal expectedNum = rs.getBigDecimal("expected_numeric");
            if (target == null && expectedNum != null) {
                target = expectedNum;
            }
            Boolean expectedBool = (Boolean) rs.getObject("expected_bool");
            String expOptLabel = rs.getString("expected_option_label");
            String expOptCode = rs.getString("expected_option_code");
            String unit = rs.getString("unit");
            BigDecimal minVal = rs.getBigDecimal("min_value");
            BigDecimal maxVal = rs.getBigDecimal("max_value");
            String expectedDisplay = formatExpected(
                    rs.getString("kind"), rs.getString("data_type"), hasDynSpec,
                    target, minVal, maxVal, expectedBool, expOptLabel, expOptCode, unit);
            paramsByStep.computeIfAbsent(stepId, k -> new ArrayList<>()).add(new StepParamSpec(
                    rs.getObject("step_parameter_id", UUID.class),
                    rs.getInt("param_order"),
                    rs.getString("code"),
                    rs.getString("name"),
                    rs.getString("param_description"),
                    rs.getString("kind"),
                    rs.getString("data_type"),
                    unit,
                    rs.getObject("source_parameter_id", UUID.class) != null,
                    hasDynSpec,
                    target,
                    minVal,
                    maxVal,
                    expectedDisplay));
        });

        // 5. All piece_operations (all attempts!) with operator, machine, vendor, latest QC inspection, latest vendor verdict
        Map<UUID, Map<UUID, List<PieceOpRow>>> opsByPieceThenStep = new HashMap<>();
        jdbc.query("""
                SELECT
                    po.id AS piece_operation_id,
                    po.piece_id,
                    po.snapshot_step_id,
                    po.attempt_no,
                    po.status,
                    po.route_type,
                    po.started_at,
                    po.completed_at,
                    COALESCE(u_done.name, u_start.name, u_sched.name) AS operator_name,
                    COALESCE(m.name, m_sched.name) AS machine_name,
                    COALESCE(v_dc.name, v_mark.name) AS vendor_name,
                    vdc.dc_number AS vendor_dc_number,
                    vdc.status AS vendor_dc_status,
                    COALESCE(qci.inspector_name, u_qc_dec.name, u_qc_st.name) AS qc_inspector_name,
                    qci.decision AS qc_decision,
                    qci.notes AS qc_notes,
                    COALESCE(qci.inspected_at, po.qc_decided_at, po.qc_started_at) AS qc_inspected_at,
                    vqv.verdict AS vendor_verdict,
                    vqv.apply_status AS vendor_apply_status,
                    COALESCE(vqv.differs_from_rm, FALSE) AS vendor_differs_from_rm,
                    vqv.remark AS vendor_remark
                FROM piece_operations po
                LEFT JOIN users u_done ON u_done.id = po.completed_by
                LEFT JOIN users u_start ON u_start.id = po.started_by
                LEFT JOIN users u_sched ON u_sched.id = po.scheduled_operator_id
                LEFT JOIN users u_qc_dec ON u_qc_dec.id = po.qc_decided_by
                LEFT JOIN users u_qc_st ON u_qc_st.id = po.qc_started_by
                LEFT JOIN machines m ON m.id = po.machine_id
                LEFT JOIN machines m_sched ON m_sched.id = po.scheduled_machine_id
                LEFT JOIN vendor_dc_trackers vdc ON vdc.id = po.vendor_dc_tracker_id
                LEFT JOIN vendors v_dc ON v_dc.id = vdc.vendor_id
                LEFT JOIN vendor_marks vm ON vm.id = po.vendor_mark_id
                LEFT JOIN vendors v_mark ON v_mark.id = vm.vendor_id
                LEFT JOIN LATERAL (
                    SELECT uq.name AS inspector_name, qi.decision, qi.notes, qi.inspected_at
                    FROM qc_inspections qi
                    JOIN users uq ON uq.id = qi.inspector_id
                    WHERE qi.piece_operation_id = po.id
                    ORDER BY qi.inspected_at DESC
                    LIMIT 1
                ) qci ON TRUE
                LEFT JOIN LATERAL (
                    SELECT v.verdict, v.apply_status, v.differs_from_rm, v.remark
                    FROM vendor_qc_verdicts v
                    WHERE v.piece_operation_id = po.id
                    ORDER BY CASE WHEN v.apply_status <> 'CLEARED' THEN 0 ELSE 1 END, v.submitted_at DESC
                    LIMIT 1
                ) vqv ON TRUE
                WHERE po.piece_id IN (:pieceIds)
                ORDER BY po.attempt_no ASC, po.id ASC
                """, pieceParams, rs -> {
            UUID pieceId = rs.getObject("piece_id", UUID.class);
            UUID stepId = rs.getObject("snapshot_step_id", UUID.class);
            opsByPieceThenStep
                    .computeIfAbsent(pieceId, k -> new HashMap<>())
                    .computeIfAbsent(stepId, k -> new ArrayList<>())
                    .add(new PieceOpRow(
                            rs.getObject("piece_operation_id", UUID.class),
                            rs.getInt("attempt_no"),
                            rs.getString("status"),
                            rs.getString("route_type"),
                            rs.getString("operator_name"),
                            rs.getString("machine_name"),
                            toInstant(rs.getTimestamp("started_at")),
                            toInstant(rs.getTimestamp("completed_at")),
                            rs.getString("qc_inspector_name"),
                            rs.getString("qc_decision"),
                            rs.getString("qc_notes"),
                            toInstant(rs.getTimestamp("qc_inspected_at")),
                            rs.getString("vendor_name"),
                            rs.getString("vendor_dc_number"),
                            rs.getString("vendor_dc_status"),
                            rs.getString("vendor_verdict"),
                            rs.getString("vendor_apply_status"),
                            rs.getBoolean("vendor_differs_from_rm"),
                            rs.getString("vendor_remark")));
        });

        // 6. Operator values
        Map<UUID, Map<UUID, OpValRow>> opValsByOpThenParam = new HashMap<>();
        jdbc.query("""
                SELECT
                    ov.piece_operation_id,
                    ov.step_parameter_id,
                    ov.status,
                    ov.val_numeric,
                    ov.val_bool,
                    ov.val_text,
                    ov.val_option_code,
                    ov.val_option_label,
                    ov.val_file_id,
                    f.file_name AS file_name,
                    ov.judged_min,
                    ov.judged_max,
                    ov.judged_target,
                    ov.result,
                    u.name AS submitted_by_name,
                    ov.submitted_at
                FROM operator_values ov
                LEFT JOIN users u ON u.id = ov.submitted_by
                LEFT JOIN files f ON f.id = ov.val_file_id
                WHERE ov.piece_id IN (:pieceIds)
                """, pieceParams, rs -> {
            UUID opId = rs.getObject("piece_operation_id", UUID.class);
            UUID paramId = rs.getObject("step_parameter_id", UUID.class);
            opValsByOpThenParam
                    .computeIfAbsent(opId, k -> new HashMap<>())
                    .put(paramId, new OpValRow(
                            rs.getString("status"),
                            rs.getBigDecimal("val_numeric"),
                            (Boolean) rs.getObject("val_bool"),
                            rs.getString("val_text"),
                            rs.getString("val_option_code"),
                            rs.getString("val_option_label"),
                            rs.getObject("val_file_id", UUID.class),
                            rs.getString("file_name"),
                            rs.getBigDecimal("judged_min"),
                            rs.getBigDecimal("judged_max"),
                            rs.getBigDecimal("judged_target"),
                            rs.getString("result"),
                            rs.getString("submitted_by_name"),
                            toInstant(rs.getTimestamp("submitted_at"))));
        });

        // 7. QC measurement values (supports V033 status/submitted_*/updated_* with fallback to recorded_*)
        Map<UUID, Map<UUID, QcValRow>> qcValsByOpThenParam = new HashMap<>();
        jdbc.query("""
                SELECT
                    mv.piece_operation_id,
                    mv.step_parameter_id,
                    mv.status AS qc_status,
                    mv.val_numeric,
                    mv.val_bool,
                    mv.val_text,
                    mv.val_option_code,
                    mv.val_option_label,
                    mv.val_file_id,
                    f.file_name AS file_name,
                    mv.judged_min,
                    mv.judged_max,
                    mv.judged_target,
                    mv.result,
                    COALESCE(u_sub.name, u_upd.name, u_rec.name) AS recorded_by_name,
                    COALESCE(mv.submitted_at, mv.updated_at, mv.recorded_at) AS qc_time
                FROM measurement_values mv
                LEFT JOIN users u_sub ON u_sub.id = mv.submitted_by
                LEFT JOIN users u_upd ON u_upd.id = mv.updated_by
                LEFT JOIN users u_rec ON u_rec.id = mv.recorded_by
                LEFT JOIN files f ON f.id = mv.val_file_id
                WHERE mv.piece_id IN (:pieceIds)
                ORDER BY COALESCE(mv.submitted_at, mv.updated_at, mv.recorded_at) ASC NULLS FIRST
                """, pieceParams, rs -> {
            UUID opId = rs.getObject("piece_operation_id", UUID.class);
            UUID paramId = rs.getObject("step_parameter_id", UUID.class);
            qcValsByOpThenParam
                    .computeIfAbsent(opId, k -> new HashMap<>())
                    .put(paramId, new QcValRow(
                            rs.getString("qc_status"),
                            rs.getBigDecimal("val_numeric"),
                            (Boolean) rs.getObject("val_bool"),
                            rs.getString("val_text"),
                            rs.getString("val_option_code"),
                            rs.getString("val_option_label"),
                            rs.getObject("val_file_id", UUID.class),
                            rs.getString("file_name"),
                            rs.getBigDecimal("judged_min"),
                            rs.getBigDecimal("judged_max"),
                            rs.getBigDecimal("judged_target"),
                            rs.getString("result"),
                            rs.getString("recorded_by_name"),
                            toInstant(rs.getTimestamp("qc_time"))));
        });

        // 8. Exceptions + PM dispositions + Vendor rework cycles + Piece events
        Map<UUID, List<PmDispositionTraceItem>> dispositionsByExc = new HashMap<>();
        jdbc.query("""
                SELECT
                    d.id,
                    d.qc_exception_id,
                    d.disposition,
                    d.reason,
                    u.name AS decided_by_name,
                    d.decided_at
                FROM pm_dispositions d
                LEFT JOIN users u ON u.id = d.decided_by
                WHERE d.piece_id IN (:pieceIds)
                ORDER BY d.decided_at ASC
                """, pieceParams, rs -> {
            UUID excId = rs.getObject("qc_exception_id", UUID.class);
            dispositionsByExc.computeIfAbsent(excId, k -> new ArrayList<>())
                    .add(new PmDispositionTraceItem(
                            rs.getObject("id", UUID.class),
                            rs.getString("disposition"),
                            rs.getString("reason"),
                            rs.getString("decided_by_name"),
                            toInstant(rs.getTimestamp("decided_at"))));
        });

        Map<UUID, List<QcExceptionTraceItem>> excByOp = new HashMap<>();
        jdbc.query("""
                SELECT
                    qe.id,
                    qe.piece_operation_id,
                    qe.exception_type,
                    qe.reason,
                    qe.status,
                    qe.attempt_no,
                    qe.ecr_status,
                    qe.ecr_report_number AS ecr_reference,
                    qe.replacement_piece_id,
                    rp.serial_number AS replacement_serial,
                    u.name AS raised_by_name,
                    qe.raised_at
                FROM qc_exceptions qe
                LEFT JOIN pieces rp ON rp.id = qe.replacement_piece_id
                LEFT JOIN users u ON u.id = qe.raised_by
                WHERE qe.piece_id IN (:pieceIds)
                ORDER BY qe.raised_at ASC
                """, pieceParams, rs -> {
            UUID excId = rs.getObject("id", UUID.class);
            UUID opId = rs.getObject("piece_operation_id", UUID.class);
            excByOp.computeIfAbsent(opId, k -> new ArrayList<>())
                    .add(new QcExceptionTraceItem(
                            excId,
                            rs.getString("exception_type"),
                            rs.getString("reason"),
                            rs.getString("status"),
                            rs.getInt("attempt_no"),
                            rs.getString("ecr_status"),
                            rs.getString("ecr_reference"),
                            rs.getObject("replacement_piece_id", UUID.class),
                            rs.getString("replacement_serial"),
                            rs.getString("raised_by_name"),
                            toInstant(rs.getTimestamp("raised_at")),
                            dispositionsByExc.getOrDefault(excId, List.of())));
        });

        Map<UUID, List<VendorReworkTraceItem>> reworksByOp = new HashMap<>();
        jdbc.query("""
                SELECT
                    vrc.id,
                    vrcp.piece_operation_id,
                    vrc.cycle_no,
                    vrc.origin,
                    vrc.qc_mode,
                    vrc.status,
                    vrc.rework_vendor_name,
                    vrc.rework_dc_number,
                    vrc.quantity,
                    vrc.remarks,
                    vrcp.verdict AS piece_verdict,
                    vrcp.remark AS piece_remark,
                    u.name AS decided_by_name,
                    vrc.dispatched_at,
                    vrcp.decided_at,
                    vrc.created_at
                FROM vendor_rework_cycle_pieces vrcp
                JOIN vendor_rework_cycles vrc ON vrc.id = vrcp.rework_cycle_id
                LEFT JOIN users u ON u.id = vrcp.decided_by
                WHERE vrcp.piece_id IN (:pieceIds)
                ORDER BY vrc.cycle_no ASC, vrc.created_at ASC
                """, pieceParams, rs -> {
            UUID opId = rs.getObject("piece_operation_id", UUID.class);
            reworksByOp.computeIfAbsent(opId, k -> new ArrayList<>())
                    .add(new VendorReworkTraceItem(
                            rs.getObject("id", UUID.class),
                            rs.getInt("cycle_no"),
                            rs.getString("origin"),
                            rs.getString("qc_mode"),
                            rs.getString("status"),
                            rs.getString("rework_vendor_name"),
                            rs.getString("rework_dc_number"),
                            rs.getInt("quantity"),
                            rs.getString("remarks"),
                            rs.getString("piece_verdict"),
                            rs.getString("piece_remark"),
                            rs.getString("decided_by_name"),
                            toInstant(rs.getTimestamp("dispatched_at")),
                            toInstant(rs.getTimestamp("decided_at")),
                            toInstant(rs.getTimestamp("created_at"))));
        });

        Map<UUID, List<PieceEventTraceItem>> eventsByPiece = new HashMap<>();
        jdbc.query("""
                SELECT
                    pe.id,
                    pe.piece_id,
                    pe.piece_operation_id,
                    pe.event_type,
                    pe.from_status,
                    pe.to_status,
                    u.name AS actor_name,
                    pe.occurred_at,
                    pe.note
                FROM piece_events pe
                LEFT JOIN users u ON u.id = pe.actor_id
                WHERE pe.piece_id IN (:pieceIds)
                ORDER BY pe.occurred_at ASC, pe.id ASC
                """, pieceParams, rs -> {
            UUID pieceId = rs.getObject("piece_id", UUID.class);
            eventsByPiece.computeIfAbsent(pieceId, k -> new ArrayList<>())
                    .add(new PieceEventTraceItem(
                            rs.getObject("id", UUID.class),
                            rs.getObject("piece_operation_id", UUID.class),
                            rs.getString("event_type"),
                            rs.getString("from_status"),
                            rs.getString("to_status"),
                            rs.getString("actor_name"),
                            toInstant(rs.getTimestamp("occurred_at")),
                            rs.getString("note")));
        });

        // Assemble preserving requested order
        List<PieceTraceDetail> results = new ArrayList<>(pieceIds.size());
        for (UUID pieceId : pieceIds) {
            PieceHeaderRow h = headerById.get(pieceId);
            if (h == null) {
                continue;
            }

            List<TemplateStepRow> allSteps = stepsByProduct.getOrDefault(h.scProductId(), List.of()).stream()
                    .filter(s -> s.scopedPieceId() == null || s.scopedPieceId().equals(pieceId))
                    .sorted(Comparator.comparingInt(s -> s.stepOrder()))
                    .toList();

            Map<UUID, List<PieceOpRow>> opsForPiece = opsByPieceThenStep.getOrDefault(pieceId, Map.of());
            List<StepTraceItem> stepItems = new ArrayList<>();
            int completedSteps = 0;
            boolean hasFail = h.pieceStatus().equals("ON_HOLD_QC_FAILED")
                    || h.pieceStatus().equals("REJECTED")
                    || h.pieceStatus().equals("SCRAPPED");
            boolean hasOot = false;
            boolean hasException = false;
            boolean hasRework = h.pieceStatus().equals("IN_PRODUCTION_REWORK");
            boolean hasExtraOrAdhoc = h.pieceStatus().equals("IN_PRODUCTION_EXTRA_PROCESS");

            for (TemplateStepRow step : allSteps) {
                if (step.isExtraProcess() || step.scopedPieceId() != null) {
                    hasExtraOrAdhoc = true;
                }
                List<StepParamSpec> paramSpecs = paramsByStep.getOrDefault(step.snapshotStepId(), List.of());
                List<PieceOpRow> attempts = opsForPiece.getOrDefault(step.snapshotStepId(), List.of());

                if (attempts.isEmpty()) {
                    List<ParameterTraceRow> upcomingParams = paramSpecs.stream()
                            .filter(ps -> !isUnusedDynamicPlaceholder(ps, null, null))
                            .map(ps -> buildParamRow(ps, null, null))
                            .toList();
                    stepItems.add(new StepTraceItem(
                            step.snapshotStepId(),
                            step.stepOrder(),
                            step.nodeType(),
                            step.operationName(),
                            step.operationCode(),
                            step.operationKind(),
                            step.isExtraProcess(),
                            step.scopedPieceId() != null,
                            true,
                            null,
                            0,
                            "UPCOMING",
                            null,
                            null,
                            null,
                            null,
                            null,
                            null,
                            null,
                            null,
                            null,
                            null,
                            null,
                            null,
                            null,
                            null,
                            false,
                            null,
                            upcomingParams,
                            List.of(),
                            List.of()));
                } else {
                    boolean stepCompleted = false;
                    for (PieceOpRow op : attempts) {
                        if (TERMINAL_OP_STATUSES.contains(op.status())) {
                            stepCompleted = true;
                        }
                        if ("FAILED".equals(op.status()) || "SUPERSEDED".equals(op.status()) || "CONCESSION_ACCEPTED".equals(op.status())) {
                            hasFail = true;
                        }
                        if (op.attemptNo() > 1) {
                            hasRework = true;
                        }
                        if ("FAIL".equalsIgnoreCase(op.vendorVerdict())) {
                            hasFail = true;
                        }

                        Map<UUID, OpValRow> opVals = opValsByOpThenParam.getOrDefault(op.pieceOperationId(), Map.of());
                        Map<UUID, QcValRow> qcVals = qcValsByOpThenParam.getOrDefault(op.pieceOperationId(), Map.of());
                        List<ParameterTraceRow> paramRows = new ArrayList<>(paramSpecs.size());
                        for (StepParamSpec ps : paramSpecs) {
                            OpValRow ov = opVals.get(ps.stepParameterId());
                            QcValRow qv = qcVals.get(ps.stepParameterId());
                            if (isUnusedDynamicPlaceholder(ps, ov, qv)) {
                                continue;
                            }
                            ParameterTraceRow row = buildParamRow(ps, ov, qv);
                            if (row.operatorOot()) {
                                hasOot = true;
                            }
                            if ("FAIL".equalsIgnoreCase(row.operatorResult()) || "FAIL".equalsIgnoreCase(row.qcResult())) {
                                hasFail = true;
                            }
                            paramRows.add(row);
                        }

                        List<QcExceptionTraceItem> stepExcs = excByOp.getOrDefault(op.pieceOperationId(), List.of());
                        if (!stepExcs.isEmpty()) {
                            hasException = true;
                        }
                        List<VendorReworkTraceItem> stepReworks = reworksByOp.getOrDefault(op.pieceOperationId(), List.of());
                        if (!stepReworks.isEmpty()) {
                            hasRework = true;
                        }

                        stepItems.add(new StepTraceItem(
                                step.snapshotStepId(),
                                step.stepOrder(),
                                step.nodeType(),
                                step.operationName(),
                                step.operationCode(),
                                step.operationKind(),
                                step.isExtraProcess(),
                                step.scopedPieceId() != null,
                                false,
                                op.pieceOperationId(),
                                op.attemptNo(),
                                op.status(),
                                op.routeType(),
                                op.operatorName(),
                                op.machineName(),
                                op.startedAt(),
                                op.completedAt(),
                                op.qcInspectorName(),
                                op.qcDecision(),
                                op.qcNotes(),
                                op.qcInspectedAt(),
                                op.vendorName(),
                                op.vendorDcNumber(),
                                op.vendorDcStatus(),
                                op.vendorVerdict(),
                                op.vendorApplyStatus(),
                                op.vendorDiffersFromRm(),
                                op.vendorRemark(),
                                paramRows,
                                stepExcs,
                                stepReworks));
                    }
                    if (stepCompleted) {
                        completedSteps++;
                    }
                }
            }

            results.add(new PieceTraceDetail(
                    h.scId(),
                    h.scNumber(),
                    h.poNumber(),
                    h.scStatus(),
                    h.scSource(),
                    h.scProductId(),
                    h.productId(),
                    h.productName(),
                    h.productQuantity(),
                    h.pieceId(),
                    h.serialNumber(),
                    formatDisplayLabel(h.productName(), h.serialNumber()),
                    h.pieceStatus(),
                    h.isReplacement(),
                    originalByRepl.get(pieceId),
                    replsByOrig.getOrDefault(pieceId, List.of()),
                    hasFail,
                    hasOot,
                    hasException,
                    hasRework,
                    hasExtraOrAdhoc,
                    completedSteps,
                    allSteps.size(),
                    stepItems,
                    eventsByPiece.getOrDefault(pieceId, Collections.emptyList())));
        }

        return results;
    }

    private static boolean isUnusedDynamicPlaceholder(StepParamSpec spec, OpValRow ov, QcValRow qv) {
        return "DYNAMIC".equalsIgnoreCase(spec.kind())
                && spec.hasSourceParameterId()
                && !spec.hasDynamicSpec()
                && ov == null
                && qv == null;
    }

    private static ParameterTraceRow buildParamRow(StepParamSpec spec, OpValRow ov, QcValRow qv) {
        BigDecimal effMin = (ov != null && ov.judgedMin() != null) ? ov.judgedMin()
                : (qv != null && qv.judgedMin() != null) ? qv.judgedMin() : spec.minValue();
        BigDecimal effMax = (ov != null && ov.judgedMax() != null) ? ov.judgedMax()
                : (qv != null && qv.judgedMax() != null) ? qv.judgedMax() : spec.maxValue();
        BigDecimal effTarget = (ov != null && ov.judgedTarget() != null) ? ov.judgedTarget()
                : (qv != null && qv.judgedTarget() != null) ? qv.judgedTarget() : spec.targetValue();

        boolean hasDyn = spec.hasDynamicSpec()
                || effMin != null || effMax != null
                || ("DYNAMIC".equalsIgnoreCase(spec.kind()) && effTarget != null);

        boolean oot = false;
        if (ov != null && ov.valNumeric() != null) {
            if (effMin != null && ov.valNumeric().compareTo(effMin) < 0) {
                oot = true;
            }
            if (effMax != null && ov.valNumeric().compareTo(effMax) > 0) {
                oot = true;
            }
        }

        String opDisplay = ov == null ? null : formatEnteredValue(
                ov.valNumeric(), ov.valBool(), ov.valText(), ov.valOptionLabel(), ov.valOptionCode(), ov.fileName(), ov.valFileId(), spec.unit());
        String qcDisplay = qv == null ? null : formatEnteredValue(
                qv.valNumeric(), qv.valBool(), qv.valText(), qv.valOptionLabel(), qv.valOptionCode(), qv.fileName(), qv.valFileId(), spec.unit());

        String expectedDisplay = (hasDyn && (effTarget != null || effMin != null || effMax != null))
                ? formatExpected(spec.kind(), spec.dataType(), true, effTarget, effMin, effMax, null, null, null, spec.unit())
                : spec.expectedDisplay();

        return new ParameterTraceRow(
                spec.stepParameterId(),
                spec.paramOrder(),
                spec.code(),
                spec.name(),
                spec.description(),
                spec.kind(),
                spec.dataType(),
                spec.unit(),
                hasDyn,
                effTarget,
                effMin,
                effMax,
                expectedDisplay,
                ov != null ? ov.status() : null,
                opDisplay,
                ov != null ? ov.result() : null,
                ov != null ? ov.valFileId() : null,
                ov != null ? ov.fileName() : null,
                ov != null ? ov.submittedByName() : null,
                ov != null ? ov.submittedAt() : null,
                oot,
                qv != null ? qv.status() : null,
                qcDisplay,
                qv != null ? qv.result() : null,
                qv != null ? qv.valFileId() : null,
                qv != null ? qv.fileName() : null,
                qv != null ? qv.recordedByName() : null,
                qv != null ? qv.recordedAt() : null);
    }

    static String formatDisplayLabel(String productName, String serialNumber) {
        if (serialNumber == null || serialNumber.isBlank()) {
            return productName != null ? productName : "";
        }
        if (productName == null || productName.isBlank()) {
            return serialNumber;
        }
        String normSerial = serialNumber.toUpperCase(Locale.ROOT);
        String normProd = productName.trim().toUpperCase(Locale.ROOT);
        if (normSerial.contains(normProd)) {
            return serialNumber;
        }
        return productName.trim() + " — " + serialNumber;
    }

    private static String formatExpected(
            String kind,
            String dataType,
            boolean hasDynamicSpec,
            BigDecimal target,
            BigDecimal minVal,
            BigDecimal maxVal,
            Boolean expectedBool,
            String expOptLabel,
            String expOptCode,
            String unit) {
        String suffix = (unit != null && !unit.isBlank()) ? " " + unit : "";
        if (hasDynamicSpec || minVal != null || maxVal != null) {
            StringBuilder sb = new StringBuilder();
            if (target != null) {
                sb.append("Target ").append(strip(target)).append(suffix);
            }
            if (minVal != null || maxVal != null) {
                if (!sb.isEmpty()) {
                    sb.append(" ");
                }
                sb.append("[Min ")
                        .append(minVal != null ? strip(minVal) : "—")
                        .append(" – Max ")
                        .append(maxVal != null ? strip(maxVal) : "—")
                        .append("]");
            }
            return !sb.isEmpty() ? sb.toString() : "Dynamic (not set)";
        }
        if (target != null) {
            return "Expected " + strip(target) + suffix;
        }
        if (expectedBool != null) {
            return expectedBool ? "YES" : "NO";
        }
        if (expOptLabel != null && !expOptLabel.isBlank()) {
            return expOptLabel;
        }
        if (expOptCode != null && !expOptCode.isBlank()) {
            return expOptCode;
        }
        if ("DYNAMIC".equalsIgnoreCase(kind)) {
            return "Awaiting Design Excel";
        }
        return "NUMERIC".equals(dataType) ? "—" : dataType;
    }

    private static String formatEnteredValue(
            BigDecimal numeric,
            Boolean boolVal,
            String text,
            String optLabel,
            String optCode,
            String fileName,
            UUID fileId,
            String unit) {
        if (numeric != null) {
            return strip(numeric) + ((unit != null && !unit.isBlank()) ? " " + unit : "");
        }
        if (boolVal != null) {
            return boolVal ? "YES" : "NO";
        }
        if (text != null && !text.isBlank()) {
            return text;
        }
        if (optLabel != null && !optLabel.isBlank()) {
            return optLabel;
        }
        if (optCode != null && !optCode.isBlank()) {
            return optCode;
        }
        if (fileId != null) {
            return fileName != null && !fileName.isBlank() ? fileName : "Attachment";
        }
        return null;
    }

    private static String strip(BigDecimal value) {
        if (value == null) {
            return "";
        }
        BigDecimal normalized = value.stripTrailingZeros();
        if (normalized.scale() < 0) {
            normalized = normalized.setScale(0);
        }
        return normalized.toPlainString();
    }

    private static Instant toInstant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }

    private static ScTraceSummary mapScSummary(ResultSet rs, int rowNum) throws SQLException {
        return new ScTraceSummary(
                rs.getObject("id", UUID.class),
                rs.getString("sc_number"),
                rs.getString("po_number"),
                rs.getString("status"),
                rs.getString("source"),
                rs.getInt("product_count"),
                rs.getInt("piece_count"),
                rs.getInt("completed_pieces"),
                rs.getInt("failed_or_hold_pieces"),
                rs.getInt("issue_pieces"),
                toInstant(rs.getTimestamp("created_at")));
    }

    private record PieceHeaderRow(
            UUID scId,
            String scNumber,
            String poNumber,
            String scStatus,
            String scSource,
            UUID scProductId,
            UUID productId,
            String productName,
            int productQuantity,
            UUID pieceId,
            String serialNumber,
            String pieceStatus,
            boolean isReplacement) {
    }

    private record TemplateStepRow(
            UUID snapshotStepId,
            int stepOrder,
            String nodeType,
            String operationCode,
            String operationName,
            String operationKind,
            boolean isExtraProcess,
            UUID scopedPieceId) {
    }

    private record StepParamSpec(
            UUID stepParameterId,
            int paramOrder,
            String code,
            String name,
            String description,
            String kind,
            String dataType,
            String unit,
            boolean hasSourceParameterId,
            boolean hasDynamicSpec,
            BigDecimal targetValue,
            BigDecimal minValue,
            BigDecimal maxValue,
            String expectedDisplay) {
    }

    private record PieceOpRow(
            UUID pieceOperationId,
            int attemptNo,
            String status,
            String routeType,
            String operatorName,
            String machineName,
            Instant startedAt,
            Instant completedAt,
            String qcInspectorName,
            String qcDecision,
            String qcNotes,
            Instant qcInspectedAt,
            String vendorName,
            String vendorDcNumber,
            String vendorDcStatus,
            String vendorVerdict,
            String vendorApplyStatus,
            boolean vendorDiffersFromRm,
            String vendorRemark) {
    }

    private record OpValRow(
            String status,
            BigDecimal valNumeric,
            Boolean valBool,
            String valText,
            String valOptionCode,
            String valOptionLabel,
            UUID valFileId,
            String fileName,
            BigDecimal judgedMin,
            BigDecimal judgedMax,
            BigDecimal judgedTarget,
            String result,
            String submittedByName,
            Instant submittedAt) {
    }

    private record QcValRow(
            String status,
            BigDecimal valNumeric,
            Boolean valBool,
            String valText,
            String valOptionCode,
            String valOptionLabel,
            UUID valFileId,
            String fileName,
            BigDecimal judgedMin,
            BigDecimal judgedMax,
            BigDecimal judgedTarget,
            String result,
            String recordedByName,
            Instant recordedAt) {
    }
}
