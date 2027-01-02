package com.velan.production.order.internal.infrastructure;

import com.velan.production.order.api.ScStageDtos.ScProductStageHistoryResponse;
import com.velan.production.order.api.ScStageDtos.ScStageHistoryStep;
import com.velan.production.order.api.ScStageDtos.ScStagePageResponse;
import com.velan.production.order.api.ScStageDtos.ScStagePieceItem;
import com.velan.production.order.api.ScStageDtos.ScStageRowResponse;
import com.velan.production.order.api.ScStageDtos.ScStageSummaryResponse;
import com.velan.production.order.internal.application.ScStageRepository;
import com.velan.production.order.internal.application.ScStageService;
import com.velan.production.shared.persistence.MasterDataQuerySupport;
import java.sql.Array;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * JDBC query repository for SC Stage tracking (no N+1, single CTE query).
 * Includes QC transitions explicitly (e.g. Turning -&gt; Turning QC -&gt; Boring)
 * and matches Waiting Hall eligibility from WaitingQueueService.
 */
@Repository
public class JdbcScStageRepository implements ScStageRepository {

    private static final String STAGE_CTE = """
            WITH latest_ops AS (
                SELECT po.id AS piece_operation_id,
                       po.piece_id,
                       po.sc_id,
                       po.snapshot_step_id,
                       s.step_order,
                       s.is_extra_process,
                       o.name AS op_name,
                       o.kind AS op_kind,
                       CASE
                           WHEN po.route_type IS NOT NULL THEN po.route_type
                           WHEN po.vendor_mark_id IS NOT NULL OR po.vendor_dc_tracker_id IS NOT NULL THEN 'VENDOR'
                           ELSE 'IN_HOUSE'
                       END AS effective_route,
                       po.status AS op_status,
                       po.daily_priority_entry_id,
                       po.vendor_mark_id,
                       po.attempt_no,
                       dpe.is_released AS dpe_is_released,
                       dpe.priority_date AS dpe_priority_date,
                       dpe.status AS dpe_status,
                       dpe_u.name AS operator_name,
                       vm.status AS vm_status,
                       vnd.name AS vendor_name,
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
                       ) AS has_open_rm_rework_dc,
                       po.started_at,
                       po.submitted_at,
                       po.completed_at,
                       po.scheduled_at,
                       po.assigned_at,
                       po.routed_at,
                       po.qc_assigned_at,
                       po.qc_started_at,
                       po.qc_decided_at,
                       (
                           SELECT MAX(pe.occurred_at)
                           FROM piece_events pe
                           WHERE pe.piece_operation_id = po.id
                       ) AS last_event_at,
                       ROW_NUMBER() OVER (
                           PARTITION BY po.piece_id, po.snapshot_step_id
                           ORDER BY po.attempt_no DESC
                       ) AS rn
                FROM piece_operations po
                JOIN sc_product_template_steps s ON s.id = po.snapshot_step_id
                JOIN operations o ON o.id = s.operation_id
                LEFT JOIN daily_priority_entries dpe ON dpe.id = po.daily_priority_entry_id AND dpe.status = 'ACTIVE'
                LEFT JOIN users dpe_u ON dpe_u.id = dpe.operator_id
                LEFT JOIN vendor_marks vm ON vm.id = po.vendor_mark_id
                LEFT JOIN vendors vnd ON vnd.id = vm.vendor_id
                WHERE po.status <> 'SUPERSEDED'
                  AND (s.scoped_piece_id IS NULL OR s.scoped_piece_id = po.piece_id)
            ),
            active_ops AS (
                SELECT * FROM latest_ops WHERE rn = 1
            ),
            piece_step_summary AS (
                SELECT ao.piece_id,
                       COUNT(*) FILTER (WHERE ao.op_status <> 'CANCELLED') AS steps_total,
                       COUNT(*) FILTER (
                           WHERE ao.op_status IN (
                               'PASSED', 'CONCESSION_ACCEPTED', 'BYPASSED',
                               'RESOLVED_BY_EXTRA', 'RESOLVED_BY_RETURN', 'COMPLETED'
                           )
                       ) AS steps_completed
                FROM active_ops ao
                GROUP BY ao.piece_id
            ),
            curr_op AS (
                SELECT DISTINCT ON (ao.piece_id)
                       ao.piece_id,
                       ao.step_order,
                       ao.is_extra_process,
                       ao.op_name,
                       ao.op_kind,
                       ao.effective_route,
                       ao.op_status,
                       ao.daily_priority_entry_id,
                       ao.vendor_mark_id,
                       ao.attempt_no,
                       ao.dpe_is_released,
                       ao.dpe_priority_date,
                       ao.dpe_status,
                       ao.operator_name,
                       ao.vm_status,
                       ao.vendor_name,
                       ao.has_open_rm_rework,
                       ao.has_open_rm_rework_dc,
                       ao.started_at,
                       ao.submitted_at,
                       ao.completed_at,
                       ao.scheduled_at,
                       ao.assigned_at,
                       ao.routed_at,
                       ao.qc_assigned_at,
                       ao.qc_started_at,
                       ao.qc_decided_at,
                       ao.last_event_at
                FROM active_ops ao
                WHERE ao.op_status NOT IN (
                    'PASSED', 'CONCESSION_ACCEPTED', 'BYPASSED',
                    'RESOLVED_BY_EXTRA', 'RESOLVED_BY_RETURN', 'COMPLETED', 'CANCELLED'
                )
                ORDER BY ao.piece_id,
                         CASE WHEN ao.op_status = 'FAILED' THEN 0 ELSE 1 END,
                         ao.step_order ASC,
                         ao.is_extra_process ASC
            ),
            prev_op AS (
                SELECT DISTINCT ON (ao.piece_id)
                       ao.piece_id,
                       ao.step_order,
                       ao.is_extra_process,
                       ao.op_name,
                       ao.op_kind,
                       ao.effective_route,
                       ao.qc_decided_at,
                       ao.completed_at,
                       ao.last_event_at
                FROM active_ops ao
                LEFT JOIN curr_op co ON co.piece_id = ao.piece_id
                WHERE ao.op_status IN (
                    'PASSED', 'CONCESSION_ACCEPTED', 'BYPASSED',
                    'RESOLVED_BY_EXTRA', 'RESOLVED_BY_RETURN', 'COMPLETED'
                )
                  AND (
                      co.piece_id IS NULL
                      OR ao.step_order < co.step_order
                      OR (ao.step_order = co.step_order AND ao.is_extra_process = FALSE AND co.is_extra_process = TRUE)
                  )
                ORDER BY ao.piece_id, ao.step_order DESC, ao.is_extra_process DESC
            ),
            sc_delivery_status AS (
                SELECT sp2.sc_id,
                       (
                           EXISTS (
                               SELECT 1 FROM sc_completion_summaries scs
                               WHERE scs.sc_id = sp2.sc_id AND scs.lifecycle_stage = 'DELIVERED'
                           )
                       ) AS all_sc_delivered
                  FROM sc_products sp2
                 GROUP BY sp2.sc_id
            ),
            piece_rows AS (
                SELECT sh.id AS sc_id,
                       sh.sc_number,
                       sh.status AS sc_status,
                       sp.id AS sc_product_id,
                       pr.id AS product_id,
                       pr.name AS product_name,
                       sp.quantity AS product_total_qty,
                       p.id AS piece_id,
                       p.serial_number,
                       p.serial_no,
                       p.status AS piece_status,
                       p.is_replacement,
                       COALESCE(pss.steps_completed, 0) AS steps_completed,
                       COALESCE(pss.steps_total, 0) AS steps_total,
                       CASE
                           WHEN p.status = 'AWAITING_MATERIAL' THEN 'Intake / Design'
                           WHEN p.status = 'COMPLETED' THEN
                               CASE
                                   WHEN prev.op_name IS NULL THEN 'Production'
                                   WHEN prev.op_kind = 'QC' OR UPPER(TRIM(prev.op_name)) LIKE '% QC' THEN prev.op_name
                                   ELSE prev.op_name || ' QC'
                               END
                           WHEN p.status = 'ON_HOLD_QC_FAILED' THEN
                               COALESCE(curr.op_name, prev.op_name, 'Production')
                           WHEN p.status IN ('SCRAPPED', 'REJECTED', 'AWAITING_REPLACEMENT_RELEASE') THEN
                               CASE
                                   WHEN curr.op_name IS NOT NULL THEN
                                       CASE
                                           WHEN curr.op_kind = 'QC' OR UPPER(TRIM(curr.op_name)) LIKE '% QC' THEN curr.op_name
                                           ELSE curr.op_name || ' QC'
                                       END
                                   WHEN prev.op_name IS NOT NULL THEN
                                       CASE
                                           WHEN prev.op_kind = 'QC' OR UPPER(TRIM(prev.op_name)) LIKE '% QC' THEN prev.op_name
                                           ELSE prev.op_name || ' QC'
                                       END
                                   ELSE 'Production'
                               END
                           WHEN p.status = 'CANCELLED' THEN
                               COALESCE(prev.op_name, curr.op_name, 'Intake')
                           WHEN curr.piece_id IS NULL THEN
                               CASE
                                   WHEN prev.op_name IS NULL THEN 'Production'
                                   WHEN prev.op_kind = 'QC' OR UPPER(TRIM(prev.op_name)) LIKE '% QC' THEN prev.op_name
                                   ELSE prev.op_name || ' QC'
                               END
                           WHEN curr.op_status IN ('QC_PENDING', 'QC_IN_PROGRESS') THEN
                               CASE
                                   WHEN curr.effective_route = 'VENDOR' THEN curr.op_name || ' (Vendor)'
                                   ELSE curr.op_name
                               END
                           WHEN prev.op_name IS NOT NULL THEN
                               CASE
                                   WHEN prev.op_kind = 'QC' OR UPPER(TRIM(prev.op_name)) LIKE '% QC' THEN prev.op_name
                                   ELSE prev.op_name || ' QC'
                               END
                           ELSE 'Material Issued'
                       END AS previous_stage,
                       CASE
                           WHEN p.status = 'AWAITING_MATERIAL' THEN 'Waiting RM'
                           WHEN p.status = 'CANCELLED' THEN 'Cancelled'
                           WHEN p.status = 'AWAITING_REPLACEMENT_RELEASE' THEN 'Rejected – Waiting RM'
                           WHEN p.status IN ('REJECTED', 'SCRAPPED') THEN 'Rejected'
                           WHEN p.status = 'COMPLETED' OR curr.piece_id IS NULL THEN
                               CASE
                                   WHEN COALESCE(sds.all_sc_delivered, FALSE) THEN 'Delivered'
                                   WHEN sp.packed_at IS NOT NULL THEN 'Packed'
                                   ELSE 'Completed'
                               END
                           WHEN curr.effective_route = 'VENDOR'
                            AND curr.op_status = 'FAILED'
                            AND COALESCE(curr.has_open_rm_rework, FALSE) THEN
                               CASE
                                   WHEN COALESCE(curr.has_open_rm_rework_dc, FALSE) THEN 'At Vendor'
                                   ELSE 'Vendor Pending'
                               END
                           WHEN p.status = 'ON_HOLD_QC_FAILED'
                             OR (curr.op_status = 'FAILED'
                                 AND p.status NOT IN ('IN_PRODUCTION_EXTRA_PROCESS', 'IN_PRODUCTION_REWORK')) THEN
                               'QC Failed'
                           WHEN curr.effective_route = 'VENDOR' THEN
                               CASE
                                   WHEN curr.op_status = 'QC_IN_PROGRESS' THEN 'Vendor QC In Progress'
                                   WHEN curr.op_status = 'QC_PENDING' THEN 'Vendor QC Pending'
                                   WHEN curr.vm_status IN ('AT_VENDOR', 'PARTIALLY_RETURNED') THEN 'At Vendor'
                                   ELSE 'Vendor Pending'
                               END
                           WHEN curr.op_status = 'QC_IN_PROGRESS' THEN 'QC In Progress'
                           WHEN curr.op_status = 'QC_PENDING' THEN 'QC Pending'
                           WHEN curr.op_status IN ('OPENED', 'IN_PROGRESS') THEN 'In Progress'
                           WHEN curr.daily_priority_entry_id IS NOT NULL AND curr.dpe_status = 'ACTIVE' THEN
                               CASE
                                   WHEN COALESCE(curr.dpe_is_released, FALSE) = FALSE THEN 'Assigned'
                                   WHEN curr.dpe_priority_date > (NOW() AT TIME ZONE 'Asia/Kolkata')::date THEN 'Scheduled'
                                   ELSE 'Today'
                               END
                           ELSE 'Waiting'
                       END AS current_stage,
                       CASE
                           WHEN p.status = 'AWAITING_MATERIAL' THEN 'WAITING_RM'
                           WHEN p.status = 'CANCELLED' THEN 'CANCELLED'
                           WHEN p.status = 'AWAITING_REPLACEMENT_RELEASE' THEN 'REJECTED_WAITING_RM'
                           WHEN p.status IN ('REJECTED', 'SCRAPPED') THEN 'REJECTED'
                           WHEN p.status = 'COMPLETED' OR curr.piece_id IS NULL THEN
                               CASE
                                   WHEN COALESCE(sds.all_sc_delivered, FALSE) THEN 'DELIVERED'
                                   WHEN sp.packed_at IS NOT NULL THEN 'PACKED'
                                   ELSE 'COMPLETED'
                               END
                           WHEN curr.effective_route = 'VENDOR'
                            AND curr.op_status = 'FAILED'
                            AND COALESCE(curr.has_open_rm_rework, FALSE) THEN
                               CASE
                                   WHEN COALESCE(curr.has_open_rm_rework_dc, FALSE) THEN 'AT_VENDOR'
                                   ELSE 'VENDOR_PENDING'
                               END
                           WHEN p.status = 'ON_HOLD_QC_FAILED'
                             OR (curr.op_status = 'FAILED'
                                 AND p.status NOT IN ('IN_PRODUCTION_EXTRA_PROCESS', 'IN_PRODUCTION_REWORK')) THEN
                               'QC_FAILED'
                           WHEN curr.effective_route = 'VENDOR' THEN
                               CASE
                                   WHEN curr.op_status = 'QC_IN_PROGRESS' THEN 'VENDOR_QC_IN_PROGRESS'
                                   WHEN curr.op_status = 'QC_PENDING' THEN 'VENDOR_QC_PENDING'
                                   WHEN curr.vm_status IN ('AT_VENDOR', 'PARTIALLY_RETURNED') THEN 'AT_VENDOR'
                                   ELSE 'VENDOR_PENDING'
                               END
                           WHEN curr.op_status = 'QC_IN_PROGRESS' THEN 'QC_IN_PROGRESS'
                           WHEN curr.op_status = 'QC_PENDING' THEN 'QC_PENDING'
                           WHEN curr.op_status IN ('OPENED', 'IN_PROGRESS') THEN 'IN_PROGRESS'
                           WHEN curr.daily_priority_entry_id IS NOT NULL AND curr.dpe_status = 'ACTIVE' THEN
                               CASE
                                   WHEN COALESCE(curr.dpe_is_released, FALSE) = FALSE THEN 'ASSIGNED'
                                   WHEN curr.dpe_priority_date > (NOW() AT TIME ZONE 'Asia/Kolkata')::date THEN 'SCHEDULED'
                                   ELSE 'TODAY'
                               END
                           ELSE 'WAITING'
                       END AS stage_status,
                       CASE
                           WHEN p.status = 'AWAITING_MATERIAL' THEN
                               COALESCE(pm.updated_at, p.updated_at, sh.updated_at)
                           WHEN p.status = 'COMPLETED' THEN
                               COALESCE(prev.qc_decided_at, prev.completed_at, sp.packed_at, p.updated_at)
                           WHEN p.status IN ('ON_HOLD_QC_FAILED', 'SCRAPPED', 'REJECTED', 'AWAITING_REPLACEMENT_RELEASE') THEN
                               COALESCE(curr.qc_decided_at, curr.completed_at, curr.last_event_at, p.updated_at)
                           WHEN p.status = 'CANCELLED' THEN
                               COALESCE(p.updated_at, sh.updated_at)
                           WHEN curr.piece_id IS NULL THEN
                               COALESCE(prev.qc_decided_at, prev.completed_at, sp.packed_at, p.updated_at)
                           WHEN curr.op_status = 'QC_IN_PROGRESS' THEN
                               COALESCE(curr.qc_started_at, curr.submitted_at, curr.last_event_at, p.updated_at)
                           WHEN curr.op_status = 'QC_PENDING' THEN
                               COALESCE(curr.qc_assigned_at, curr.submitted_at, curr.completed_at, curr.last_event_at, curr.started_at, p.updated_at)
                           WHEN curr.effective_route = 'VENDOR' THEN
                               COALESCE(curr.routed_at, curr.scheduled_at, curr.last_event_at, prev.qc_decided_at, prev.completed_at, p.updated_at)
                           WHEN curr.op_status IN ('OPENED', 'IN_PROGRESS') THEN
                               COALESCE(curr.started_at, curr.last_event_at, curr.scheduled_at, curr.assigned_at, prev.qc_decided_at, prev.completed_at, p.updated_at)
                           WHEN curr.daily_priority_entry_id IS NOT NULL THEN
                               COALESCE(curr.scheduled_at, curr.assigned_at, curr.last_event_at, prev.qc_decided_at, prev.completed_at, p.updated_at)
                           ELSE
                               COALESCE(prev.qc_decided_at, prev.completed_at, curr.last_event_at, p.updated_at, sh.updated_at)
                       END AS moved_at
                FROM pieces p
                JOIN sc_products sp ON sp.id = p.sc_product_id AND sp.sc_id = p.sc_id
                JOIN sc_headers sh ON sh.id = sp.sc_id
                JOIN products pr ON pr.id = sp.product_id
                LEFT JOIN sc_product_material pm ON pm.sc_product_id = sp.id AND pm.sc_id = sp.sc_id
                LEFT JOIN sc_delivery_status sds ON sds.sc_id = sh.id
                LEFT JOIN piece_step_summary pss ON pss.piece_id = p.id
                LEFT JOIN curr_op curr ON curr.piece_id = p.id
                LEFT JOIN prev_op prev ON prev.piece_id = p.id
                WHERE sh.status <> 'PURGED'
                  AND (CAST(:scStatus AS text) IS NULL AND sh.status <> 'CANCELLED' OR sh.status = CAST(:scStatus AS text))
            ),
            draft_product_rows AS (
                SELECT sh.id AS sc_id,
                       sh.sc_number,
                       sh.status AS sc_status,
                       sp.id AS sc_product_id,
                       pr.id AS product_id,
                       pr.name AS product_name,
                       sp.quantity AS product_total_qty,
                       CAST(NULL AS uuid) AS piece_id,
                       CAST(NULL AS text) AS serial_number,
                       0 AS serial_no,
                       sh.status AS piece_status,
                       FALSE AS is_replacement,
                       0 AS steps_completed,
                       COALESCE((
                           SELECT COUNT(*)
                           FROM sc_product_template_steps s
                           WHERE s.sc_product_id = sp.id
                             AND s.node_type = 'OPERATION'
                             AND s.scoped_piece_id IS NULL
                       ), 0) AS steps_total,
                       '—' AS previous_stage,
                       CASE
                           WHEN sh.status = 'CANCELLED' THEN 'Cancelled'
                           WHEN COALESCE(sp.is_stock, FALSE) = FALSE
                                AND COALESCE(pm.status, 'NOT_ISSUED') = 'NOT_ISSUED'
                               THEN 'Waiting RM'
                           ELSE 'Design Pending'
                       END AS current_stage,
                       CASE
                           WHEN sh.status = 'CANCELLED' THEN 'CANCELLED'
                           WHEN COALESCE(sp.is_stock, FALSE) = FALSE
                                AND COALESCE(pm.status, 'NOT_ISSUED') = 'NOT_ISSUED'
                               THEN 'WAITING_RM'
                           ELSE 'DESIGN_PENDING'
                       END AS stage_status,
                       GREATEST(sh.updated_at, sp.updated_at, COALESCE(pm.updated_at, sp.updated_at)) AS moved_at
                FROM sc_products sp
                JOIN sc_headers sh ON sh.id = sp.sc_id
                JOIN products pr ON pr.id = sp.product_id
                LEFT JOIN sc_product_material pm ON pm.sc_product_id = sp.id AND pm.sc_id = sp.sc_id
                WHERE sh.status <> 'PURGED'
                  AND (CAST(:scStatus AS text) IS NULL AND sh.status <> 'CANCELLED' OR sh.status = CAST(:scStatus AS text))
                  AND NOT EXISTS (
                      SELECT 1 FROM pieces p WHERE p.sc_product_id = sp.id
                  )
            ),
            all_rows AS (
                SELECT * FROM piece_rows
                UNION ALL
                SELECT * FROM draft_product_rows
            ),
            grouped_rows AS (
                SELECT ar.sc_id,
                       ar.sc_number,
                       ar.sc_status,
                       ar.sc_product_id,
                       ar.product_id,
                       ar.product_name,
                       ar.product_total_qty,
                       ar.previous_stage,
                       ar.current_stage,
                       ar.stage_status,
                       (ar.stage_status = 'WAITING') AS in_waiting_hall,
                       (ar.stage_status IN ('COMPLETED', 'PACKED', 'DELIVERED')) AS is_completed,
                       CASE
                           WHEN COUNT(ar.piece_id) > 0 THEN COUNT(ar.piece_id)::int
                           ELSE MAX(ar.product_total_qty)
                       END AS stage_qty,
                       COALESCE(MAX(ar.steps_completed), 0) AS steps_completed,
                       COALESCE(MAX(ar.steps_total), 0) AS steps_total,
                       MAX(ar.moved_at) AS moved_at,
                       MIN(ar.moved_at) AS earliest_moved_at,
                       BOOL_OR(ar.is_replacement) AS has_replacements,
                       ARRAY_AGG(
                           ar.piece_id::text || '|' ||
                           REPLACE(COALESCE(ar.serial_number, ''), '|', '/') || '|' ||
                           COALESCE(ar.piece_status, '') || '|' ||
                           ar.is_replacement::text || '|' ||
                           COALESCE(EXTRACT(EPOCH FROM ar.moved_at)::text, '')
                           ORDER BY ar.serial_no ASC
                       ) FILTER (WHERE ar.piece_id IS NOT NULL) AS piece_refs
                FROM all_rows ar
                WHERE (
                        CAST(:q AS text) IS NULL
                        OR LOWER(ar.sc_number) LIKE LOWER(CONCAT('%', CAST(:q AS text), '%'))
                        OR LOWER(ar.product_name) LIKE LOWER(CONCAT('%', CAST(:q AS text), '%'))
                      )
                  AND (
                        CAST(:stageName AS text) IS NULL
                        OR LOWER(ar.previous_stage) LIKE LOWER(CONCAT('%', CAST(:stageName AS text), '%'))
                        OR LOWER(ar.current_stage) LIKE LOWER(CONCAT('%', CAST(:stageName AS text), '%'))
                      )
                GROUP BY ar.sc_id, ar.sc_number, ar.sc_status,
                         ar.sc_product_id, ar.product_id, ar.product_name,
                         ar.product_total_qty, ar.previous_stage, ar.current_stage, ar.stage_status
            )
            """;

    private static final String STAGE_STATUS_FILTER = """
            WHERE (
                CAST(:stageStatus AS text) IS NULL
                OR (CAST(:stageStatus AS text) = 'AT_QC' AND gr.stage_status IN ('QC_PENDING', 'QC_IN_PROGRESS', 'VENDOR_QC_PENDING', 'VENDOR_QC_IN_PROGRESS'))
                OR (CAST(:stageStatus AS text) = 'WAITING_HALL' AND gr.stage_status = 'WAITING')
                OR (CAST(:stageStatus AS text) = 'WAITING_MATERIAL' AND gr.stage_status = 'WAITING_RM')
                OR (CAST(:stageStatus AS text) = 'DRAFT_INTAKE' AND gr.stage_status IN ('WAITING_RM', 'DESIGN_PENDING'))
                OR gr.stage_status = CAST(:stageStatus AS text)
            )
            """;

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcScStageRepository(ObjectProvider<NamedParameterJdbcTemplate> jdbcProvider) {
        this.jdbc = jdbcProvider != null ? jdbcProvider.getIfAvailable() : null;
    }

    @Override
    public ScStagePageResponse findStages(
            String query,
            String stageStatus,
            String scStatus,
            String stageName,
            int page,
            int size) {
        int offset = page * size;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("q", query)
                .addValue("stageStatus", stageStatus)
                .addValue("scStatus", scStatus)
                .addValue("stageName", stageName)
                .addValue("limit", size)
                .addValue("offset", offset);

        ScStageSummaryResponse summary = requireJdbc().queryForObject(
                STAGE_CTE + """
                        SELECT COUNT(*) AS total_line_items,
                               COALESCE(SUM(gr.stage_qty), 0) AS total_pieces,
                               COALESCE(SUM(CASE WHEN gr.stage_status IN ('COMPLETED', 'PACKED', 'DELIVERED') THEN gr.stage_qty ELSE 0 END), 0) AS completed_pieces,
                               COALESCE(SUM(CASE WHEN gr.stage_status = 'WAITING' THEN gr.stage_qty ELSE 0 END), 0) AS waiting_hall_pieces,
                               COALESCE(SUM(CASE WHEN gr.stage_status IN ('QC_PENDING', 'QC_IN_PROGRESS', 'VENDOR_QC_PENDING', 'VENDOR_QC_IN_PROGRESS') THEN gr.stage_qty ELSE 0 END), 0) AS at_qc_pieces,
                               COALESCE(SUM(CASE WHEN gr.stage_status = 'IN_PROGRESS' THEN gr.stage_qty ELSE 0 END), 0) AS in_progress_pieces,
                               COALESCE(SUM(CASE WHEN gr.stage_status IN ('ASSIGNED', 'SCHEDULED', 'TODAY') THEN gr.stage_qty ELSE 0 END), 0) AS scheduled_pieces,
                               COALESCE(SUM(CASE WHEN gr.stage_status IN ('QC_FAILED', 'REJECTED_WAITING_RM', 'REJECTED') THEN gr.stage_qty ELSE 0 END), 0) AS qc_failed_pieces,
                               COALESCE(SUM(CASE WHEN gr.stage_status IN ('VENDOR_PENDING', 'AT_VENDOR') THEN gr.stage_qty ELSE 0 END), 0) AS at_vendor_pieces,
                               COALESCE(SUM(CASE WHEN gr.stage_status IN ('WAITING_RM', 'DESIGN_PENDING') THEN gr.stage_qty ELSE 0 END), 0) AS draft_or_material_pieces
                        FROM grouped_rows gr
                        """,
                params,
                (rs, rowNum) -> new ScStageSummaryResponse(
                        rs.getLong("total_line_items"),
                        rs.getLong("total_pieces"),
                        rs.getLong("completed_pieces"),
                        rs.getLong("waiting_hall_pieces"),
                        rs.getLong("at_qc_pieces"),
                        rs.getLong("in_progress_pieces"),
                        rs.getLong("scheduled_pieces"),
                        rs.getLong("qc_failed_pieces"),
                        rs.getLong("at_vendor_pieces"),
                        rs.getLong("draft_or_material_pieces")
                ));

        Long totalFilteredObj = requireJdbc().queryForObject(
                STAGE_CTE + "SELECT COUNT(*) FROM grouped_rows gr " + STAGE_STATUS_FILTER,
                params,
                Long.class);
        long totalElements = totalFilteredObj != null ? totalFilteredObj : 0L;
        int totalPages = totalElements == 0 ? 0 : (int) Math.ceil((double) totalElements / size);

        List<ScStageRowResponse> items = requireJdbc().query(
                STAGE_CTE + """
                        SELECT gr.*
                        FROM grouped_rows gr
                        """ + STAGE_STATUS_FILTER + """
                        ORDER BY gr.moved_at DESC NULLS LAST, gr.sc_number ASC, gr.product_name ASC, gr.current_stage ASC
                        LIMIT :limit OFFSET :offset
                        """,
                params,
                (rs, rowNum) -> {
                    UUID scId = MasterDataQuerySupport.readUuid(rs, "sc_id");
                    UUID scProductId = MasterDataQuerySupport.readUuid(rs, "sc_product_id");
                    String previousStage = rs.getString("previous_stage");
                    String currentStage = rs.getString("current_stage");
                    String status = rs.getString("stage_status");
                    Timestamp movedTs = rs.getTimestamp("moved_at");
                    Timestamp earliestTs = rs.getTimestamp("earliest_moved_at");

                    return new ScStageRowResponse(
                            scId + "::" + scProductId + "::" + previousStage + "::" + currentStage + "::" + status,
                            scId,
                            rs.getString("sc_number"),
                            rs.getString("sc_status"),
                            scProductId,
                            MasterDataQuerySupport.readUuid(rs, "product_id"),
                            rs.getString("product_name"),
                            rs.getInt("stage_qty"),
                            rs.getInt("product_total_qty"),
                            previousStage,
                            currentStage,
                            status,
                            rs.getBoolean("in_waiting_hall"),
                            rs.getBoolean("is_completed"),
                            rs.getInt("steps_completed"),
                            rs.getInt("steps_total"),
                            movedTs != null ? movedTs.toInstant() : null,
                            earliestTs != null ? earliestTs.toInstant() : null,
                            rs.getBoolean("has_replacements"),
                            parsePieceRefs(rs.getArray("piece_refs"))
                    );
                });

        return new ScStagePageResponse(
                items,
                summary != null ? summary : new ScStageSummaryResponse(0, 0, 0, 0, 0, 0, 0, 0, 0, 0),
                page,
                size,
                totalElements,
                totalPages);
    }

    @Override
    public ScProductStageHistoryResponse findProductStageHistory(UUID scProductId) {
        MapSqlParameterSource params = new MapSqlParameterSource("scProductId", scProductId);

        List<ScProductStageHistoryResponse> headers = requireJdbc().query(
                """
                SELECT sh.id AS sc_id,
                       sh.sc_number,
                       sp.id AS sc_product_id,
                       pr.name AS product_name,
                       sp.quantity AS product_total_qty
                FROM sc_products sp
                JOIN sc_headers sh ON sh.id = sp.sc_id
                JOIN products pr ON pr.id = sp.product_id
                WHERE sp.id = :scProductId
                """,
                params,
                (rs, rowNum) -> new ScProductStageHistoryResponse(
                        MasterDataQuerySupport.readUuid(rs, "sc_id"),
                        rs.getString("sc_number"),
                        MasterDataQuerySupport.readUuid(rs, "sc_product_id"),
                        rs.getString("product_name"),
                        rs.getInt("product_total_qty"),
                        List.of()));
        if (headers.isEmpty()) {
            return null;
        }
        ScProductStageHistoryResponse header = headers.get(0);

        List<RawStepRow> rawSteps = requireJdbc().query(
                """
                WITH latest_ops AS (
                    SELECT po.id AS piece_operation_id,
                           po.piece_id,
                           po.snapshot_step_id,
                           po.status,
                           po.daily_priority_entry_id,
                           po.vendor_mark_id,
                           CASE
                           WHEN po.route_type IS NOT NULL THEN po.route_type
                           WHEN po.vendor_mark_id IS NOT NULL OR po.vendor_dc_tracker_id IS NOT NULL THEN 'VENDOR'
                           ELSE 'IN_HOUSE'
                       END AS effective_route,
                           po.started_at,
                           po.submitted_at,
                           po.completed_at,
                           po.scheduled_at,
                           po.qc_started_at,
                           po.qc_decided_at,
                           ROW_NUMBER() OVER (
                               PARTITION BY po.piece_id, po.snapshot_step_id
                               ORDER BY po.attempt_no DESC
                           ) AS rn
                    FROM piece_operations po
                    JOIN sc_product_template_steps s ON s.id = po.snapshot_step_id
                    JOIN operations o ON o.id = s.operation_id
                    WHERE s.sc_product_id = :scProductId
                      AND po.status <> 'SUPERSEDED'
                ),
                step_ops AS (
                    SELECT * FROM latest_ops WHERE rn = 1
                )
                SELECT s.step_order,
                       o.name AS op_name,
                       o.kind AS op_kind,
                       s.is_extra_process,
                       COUNT(so.piece_id) FILTER (
                           WHERE so.status IN ('WAITING', 'READY', 'PENDING')
                             AND so.daily_priority_entry_id IS NULL
                             AND so.vendor_mark_id IS NULL
                             AND so.effective_route <> 'VENDOR'
                       ) AS waiting_hall_qty,
                       COUNT(so.piece_id) FILTER (
                           WHERE so.status IN ('WAITING', 'READY', 'PENDING')
                             AND so.daily_priority_entry_id IS NOT NULL
                       ) AS scheduled_qty,
                       COUNT(so.piece_id) FILTER (
                           WHERE so.status IN ('OPENED', 'IN_PROGRESS')
                       ) AS in_progress_qty,
                       COUNT(so.piece_id) FILTER (
                           WHERE so.status IN ('QC_PENDING', 'QC_IN_PROGRESS')
                       ) AS at_qc_qty,
                       COUNT(so.piece_id) FILTER (
                           WHERE so.status IN (
                               'PASSED', 'CONCESSION_ACCEPTED', 'BYPASSED',
                               'RESOLVED_BY_EXTRA', 'RESOLVED_BY_RETURN', 'COMPLETED'
                           )
                       ) AS completed_qty,
                       COUNT(so.piece_id) FILTER (
                           WHERE so.status = 'FAILED'
                       ) AS failed_qty,
                       MAX(COALESCE(so.submitted_at, so.started_at, so.scheduled_at)) AS op_last_moved_at,
                       MAX(COALESCE(so.qc_decided_at, so.qc_started_at, so.submitted_at, so.completed_at)) AS qc_last_moved_at
                FROM sc_product_template_steps s
                JOIN operations o ON o.id = s.operation_id
                LEFT JOIN step_ops so ON so.snapshot_step_id = s.id
                WHERE s.sc_product_id = :scProductId
                  AND s.node_type = 'OPERATION'
                  AND s.scoped_piece_id IS NULL
                GROUP BY s.id, s.step_order, o.name, o.kind, s.is_extra_process
                ORDER BY s.step_order ASC, s.is_extra_process ASC
                """,
                params,
                (rs, rowNum) -> {
                    Timestamp opTs = rs.getTimestamp("op_last_moved_at");
                    Timestamp qcTs = rs.getTimestamp("qc_last_moved_at");
                    return new RawStepRow(
                            rs.getInt("step_order"),
                            rs.getString("op_name"),
                            rs.getString("op_kind"),
                            rs.getBoolean("is_extra_process"),
                            rs.getLong("waiting_hall_qty"),
                            rs.getLong("scheduled_qty"),
                            rs.getLong("in_progress_qty"),
                            rs.getLong("at_qc_qty"),
                            rs.getLong("completed_qty"),
                            rs.getLong("failed_qty"),
                            opTs != null ? opTs.toInstant() : null,
                            qcTs != null ? qcTs.toInstant() : null);
                });

        List<ScStageHistoryStep> steps = new ArrayList<>();
        for (RawStepRow row : rawSteps) {
            boolean isPureQc = "QC".equalsIgnoreCase(row.opKind())
                    || (row.opName() != null && row.opName().trim().toUpperCase().endsWith(" QC"));
            if (isPureQc) {
                steps.add(new ScStageHistoryStep(
                        row.stepOrder(),
                        row.opName(),
                        "QC",
                        row.opKind(),
                        row.isExtraProcess(),
                        row.waitingHallQty(),
                        row.scheduledQty(),
                        row.inProgressQty(),
                        row.atQcQty(),
                        row.completedQty(),
                        row.failedQty(),
                        row.qcLastMovedAt() != null ? row.qcLastMovedAt() : row.opLastMovedAt()));
            } else {
                long opDoneCount = row.atQcQty() + row.completedQty() + row.failedQty();
                steps.add(new ScStageHistoryStep(
                        row.stepOrder(),
                        row.opName(),
                        "OPERATION",
                        row.opKind(),
                        row.isExtraProcess(),
                        row.waitingHallQty(),
                        row.scheduledQty(),
                        row.inProgressQty(),
                        0,
                        opDoneCount,
                        0,
                        row.opLastMovedAt()));
                steps.add(new ScStageHistoryStep(
                        row.stepOrder(),
                        ScStageService.formatQcLabel(row.opName(), row.opKind()),
                        "QC",
                        row.opKind(),
                        row.isExtraProcess(),
                        0,
                        0,
                        0,
                        row.atQcQty(),
                        row.completedQty(),
                        row.failedQty(),
                        row.qcLastMovedAt()));
            }
        }

        return new ScProductStageHistoryResponse(
                header.scId(),
                header.scNumber(),
                header.scProductId(),
                header.productName(),
                header.productTotalQty(),
                steps);
    }

    private static List<ScStagePieceItem> parsePieceRefs(Array arr) throws java.sql.SQLException {
        if (arr == null) {
            return List.of();
        }
        String[] raw = (String[]) arr.getArray();
        List<ScStagePieceItem> list = new ArrayList<>(raw.length);
        for (String entry : raw) {
            String[] parts = entry.split("\\|", 5);
            if (parts.length < 4 || parts[0].isBlank()) {
                continue;
            }
            Instant movedAt = null;
            if (parts.length == 5 && !parts[4].isBlank()) {
                try {
                    double epochSeconds = Double.parseDouble(parts[4]);
                    long millis = Math.round(epochSeconds * 1000.0);
                    movedAt = Instant.ofEpochMilli(millis);
                } catch (NumberFormatException ignored) {
                    movedAt = null;
                }
            }
            list.add(new ScStagePieceItem(
                    UUID.fromString(parts[0]),
                    parts[1],
                    parts[2],
                    Boolean.parseBoolean(parts[3]),
                    movedAt));
        }
        return list;
    }

    private NamedParameterJdbcTemplate requireJdbc() {
        if (jdbc == null) {
            throw new IllegalStateException("NamedParameterJdbcTemplate is not available");
        }
        return jdbc;
    }

    private record RawStepRow(
            int stepOrder,
            String opName,
            String opKind,
            boolean isExtraProcess,
            long waitingHallQty,
            long scheduledQty,
            long inProgressQty,
            long atQcQty,
            long completedQty,
            long failedQty,
            Instant opLastMovedAt,
            Instant qcLastMovedAt
    ) {
    }
}
