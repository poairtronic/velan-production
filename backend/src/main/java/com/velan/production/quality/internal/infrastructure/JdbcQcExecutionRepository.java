package com.velan.production.quality.internal.infrastructure;

import com.velan.production.quality.internal.domain.QcExecutionRepository;
import com.velan.production.quality.internal.domain.QcValueStatus;
import com.velan.production.shared.persistence.MasterDataQuerySupport;
import com.velan.production.vendor.api.domain.VendorDcStatus;
import java.math.BigDecimal;
import java.sql.Array;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcQcExecutionRepository implements QcExecutionRepository {

    private final JdbcTemplate jdbcTemplate;

    public JdbcQcExecutionRepository(ObjectProvider<JdbcTemplate> jdbcTemplateProvider) {
        this.jdbcTemplate = jdbcTemplateProvider.getIfAvailable();
    }

    @Override
    public Optional<QcStepContextRow> findStepContext(UUID scProductId, UUID snapshotStepId) {
        return queryStepContext(scProductId, snapshotStepId, false);
    }

    @Override
    public Optional<QcStepContextRow> lockStepContext(UUID scProductId, UUID snapshotStepId) {
        return queryStepContext(scProductId, snapshotStepId, true);
    }

    private Optional<QcStepContextRow> queryStepContext(UUID scProductId, UUID snapshotStepId, boolean forUpdate) {
        if (jdbcTemplate == null || scProductId == null || snapshotStepId == null) {
            return Optional.empty();
        }
        String sql = """
                SELECT spts.sc_id,
                       spts.sc_product_id,
                       spts.id AS snapshot_step_id,
                       spts.operation_id,
                       o.section_id,
                       o.kind AS operation_kind,
                       sh.status AS sc_status
                FROM sc_product_template_steps spts
                JOIN sc_products sp ON sp.id = spts.sc_product_id AND sp.sc_id = spts.sc_id
                JOIN sc_headers sh ON sh.id = spts.sc_id
                LEFT JOIN operations o ON o.id = spts.operation_id
                WHERE spts.sc_product_id = ?
                  AND spts.id = ?
                """ + (forUpdate ? "FOR UPDATE OF sp, sh" : "");
        List<QcStepContextRow> rows = jdbcTemplate.query(
                sql,
                (rs, rowNum) -> new QcStepContextRow(
                        MasterDataQuerySupport.readUuid(rs, "sc_id"),
                        MasterDataQuerySupport.readUuid(rs, "sc_product_id"),
                        MasterDataQuerySupport.readUuid(rs, "snapshot_step_id"),
                        MasterDataQuerySupport.readUuid(rs, "operation_id"),
                        MasterDataQuerySupport.readUuid(rs, "section_id"),
                        rs.getString("operation_kind"),
                        rs.getString("sc_status")),
                scProductId,
                snapshotStepId);
        return rows.stream().findFirst();
    }

    @Override
    public List<QcPieceOperationRow> lockPieceOperationsForQcOpen(List<UUID> pieceOperationIds) {
        if (jdbcTemplate == null || pieceOperationIds == null || pieceOperationIds.isEmpty()) {
            return List.of();
        }
        return jdbcTemplate.query(
                con -> {
                    PreparedStatement ps = con.prepareStatement(
                            """
                            SELECT po.id,
                                   po.sc_id,
                                   po.piece_id,
                                   pc.sc_product_id,
                                   po.snapshot_step_id,
                                   spts.step_order,
                                   pc.serial_number,
                                   po.status,
                                   pc.status AS piece_status,
                                   po.qc_started_by,
                                   qcu.name AS qc_started_by_name,
                                   po.qc_started_at,
                                   po.qc_decided_by,
                                   po.qc_decided_at,
                                   po.version,
                                   NULL::uuid AS active_qc_inspection_id,
                                   po.vendor_dc_tracker_id,
                                   vdt.status AS vendor_dc_status,
                                   po.vendor_mark_id,
                                   (SELECT prev_po.status
                                    FROM piece_operations prev_po
                                    JOIN sc_product_template_steps prev_spts
                                      ON prev_spts.id = prev_po.snapshot_step_id AND prev_spts.sc_id = prev_po.sc_id
                                    WHERE prev_po.piece_id = po.piece_id
                                      AND prev_po.status <> 'SUPERSEDED'
                                      AND prev_spts.is_extra_process = FALSE
                                      AND (prev_spts.step_order < spts.step_order
                                           OR (prev_spts.step_order = spts.step_order AND prev_po.id < po.id))
                                    ORDER BY prev_spts.step_order DESC, prev_po.id DESC
                                    LIMIT 1) AS previous_operation_status,
                                   COALESCE((SELECT ARRAY_AGG(DISTINCT ov.submitted_by)
                                             FROM operator_values ov
                                             WHERE ov.piece_operation_id = po.id
                                               AND ov.status = 'SUBMITTED'
                                               AND ov.submitted_by IS NOT NULL), ARRAY[]::uuid[])
                                       AS operator_submitter_ids
                            FROM piece_operations po
                            JOIN pieces pc ON pc.id = po.piece_id AND pc.sc_id = po.sc_id
                            JOIN sc_product_template_steps spts ON spts.id = po.snapshot_step_id AND spts.sc_id = po.sc_id
                            LEFT JOIN users qcu ON qcu.id = po.qc_started_by
                            LEFT JOIN vendor_dc_trackers vdt ON vdt.id = po.vendor_dc_tracker_id AND vdt.sc_id = po.sc_id
                            WHERE po.id = ANY(?)
                            ORDER BY pc.id ASC, po.id ASC
                            FOR UPDATE OF pc, po
                            """);
                    ps.setArray(1, con.createArrayOf("uuid", pieceOperationIds.toArray(UUID[]::new)));
                    return ps;
                },
                (rs, rowNum) -> mapPieceOperationRow(rs));
    }

    @Override
    public int markPieceOperationsQcInProgress(List<UUID> pieceOperationIds, UUID actorId, Instant now) {
        return markPieceOperationsQcInProgress(pieceOperationIds, "QC_PENDING", actorId, now);
    }

    @Override
    public int markPieceOperationsQcInProgress(
            List<UUID> pieceOperationIds, String expectedStatus, UUID actorId, Instant now) {
        if (jdbcTemplate == null || pieceOperationIds == null || pieceOperationIds.isEmpty()) {
            return 0;
        }
        Timestamp nowTs = Timestamp.from(now);
        return jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    """
                    UPDATE piece_operations
                    SET status = 'QC_IN_PROGRESS',
                        qc_started_at = ?,
                        qc_started_by = ?,
                        version = version + 1
                    WHERE id = ANY(?)
                      AND status = ?
                    """);
            ps.setTimestamp(1, nowTs);
            ps.setObject(2, actorId);
            ps.setArray(3, con.createArrayOf("uuid", pieceOperationIds.toArray(UUID[]::new)));
            ps.setString(4, expectedStatus);
            return ps;
        });
    }

    @Override
    public int markPieceOperationsQcInProgressFromStatuses(
            List<UUID> pieceOperationIds, Set<String> allowedFromStatuses, UUID actorId, Instant now) {
        if (jdbcTemplate == null
                || pieceOperationIds == null
                || pieceOperationIds.isEmpty()
                || allowedFromStatuses == null
                || allowedFromStatuses.isEmpty()) {
            return 0;
        }
        Timestamp nowTs = Timestamp.from(now);
        String[] fromArr = allowedFromStatuses.toArray(String[]::new);
        return jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    """
                    UPDATE piece_operations
                    SET status = 'QC_IN_PROGRESS',
                        qc_started_at = ?,
                        qc_started_by = ?,
                        version = version + 1
                    WHERE id = ANY(?)
                      AND status = ANY(?)
                    """);
            ps.setTimestamp(1, nowTs);
            ps.setObject(2, actorId);
            ps.setArray(3, con.createArrayOf("uuid", pieceOperationIds.toArray(UUID[]::new)));
            ps.setArray(4, con.createArrayOf("varchar", fromArr));
            return ps;
        });
    }

    @Override
    public void upsertClaimedQcInspections(List<QcInspectionClaimUpsert> claims) {
        if (jdbcTemplate == null || claims == null || claims.isEmpty()) {
            return;
        }
        int n = claims.size();
        UUID[] ids = new UUID[n];
        UUID[] scIds = new UUID[n];
        UUID[] pieceIds = new UUID[n];
        UUID[] opIds = new UUID[n];
        UUID[] inspectorIds = new UUID[n];
        Timestamp[] startedAts = new Timestamp[n];
        for (int i = 0; i < n; i++) {
            QcInspectionClaimUpsert c = claims.get(i);
            ids[i] = c.id();
            scIds[i] = c.scId();
            pieceIds[i] = c.pieceId();
            opIds[i] = c.pieceOperationId();
            inspectorIds[i] = c.inspectorId();
            startedAts[i] = Timestamp.from(c.startedAt());
        }
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    """
                    INSERT INTO qc_inspections (
                        id, sc_id, piece_id, piece_operation_id, inspector_id,
                        decision, started_at, inspected_at, version
                    )
                    SELECT u.id, u.sc_id, u.piece_id, u.piece_operation_id, u.inspector_id,
                           'CLAIMED_IN_PROGRESS', u.started_at, NULL, 0
                    FROM UNNEST(
                        ?::uuid[], ?::uuid[], ?::uuid[], ?::uuid[], ?::uuid[], ?::timestamptz[]
                    ) AS u(id, sc_id, piece_id, piece_operation_id, inspector_id, started_at)
                    ON CONFLICT (piece_operation_id) WHERE decision IN ('SCHEDULED', 'CLAIMED_IN_PROGRESS')
                    DO UPDATE SET
                        inspector_id = EXCLUDED.inspector_id,
                        decision = 'CLAIMED_IN_PROGRESS',
                        started_at = EXCLUDED.started_at,
                        version = qc_inspections.version + 1
                    """);
            ps.setArray(1, con.createArrayOf("uuid", ids));
            ps.setArray(2, con.createArrayOf("uuid", scIds));
            ps.setArray(3, con.createArrayOf("uuid", pieceIds));
            ps.setArray(4, con.createArrayOf("uuid", opIds));
            ps.setArray(5, con.createArrayOf("uuid", inspectorIds));
            ps.setArray(6, con.createArrayOf("timestamptz", startedAts));
            return ps;
        });
    }

    @Override
    public void upsertScheduledQcInspections(List<QcInspectionClaimUpsert> rows) {
        if (jdbcTemplate == null || rows == null || rows.isEmpty()) {
            return;
        }
        int n = rows.size();
        UUID[] ids = new UUID[n];
        UUID[] scIds = new UUID[n];
        UUID[] pieceIds = new UUID[n];
        UUID[] opIds = new UUID[n];
        UUID[] inspectorIds = new UUID[n];
        for (int i = 0; i < n; i++) {
            QcInspectionClaimUpsert c = rows.get(i);
            ids[i] = c.id();
            scIds[i] = c.scId();
            pieceIds[i] = c.pieceId();
            opIds[i] = c.pieceOperationId();
            inspectorIds[i] = c.inspectorId();
        }
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    """
                    INSERT INTO qc_inspections (
                        id, sc_id, piece_id, piece_operation_id, inspector_id,
                        decision, started_at, inspected_at, version
                    )
                    SELECT u.id, u.sc_id, u.piece_id, u.piece_operation_id, u.inspector_id,
                           'SCHEDULED', NULL, NULL, 0
                    FROM UNNEST(
                        ?::uuid[], ?::uuid[], ?::uuid[], ?::uuid[], ?::uuid[]
                    ) AS u(id, sc_id, piece_id, piece_operation_id, inspector_id)
                    ON CONFLICT (piece_operation_id) WHERE decision IN ('SCHEDULED', 'CLAIMED_IN_PROGRESS')
                    DO NOTHING
                    """);
            ps.setArray(1, con.createArrayOf("uuid", ids));
            ps.setArray(2, con.createArrayOf("uuid", scIds));
            ps.setArray(3, con.createArrayOf("uuid", pieceIds));
            ps.setArray(4, con.createArrayOf("uuid", opIds));
            ps.setArray(5, con.createArrayOf("uuid", inspectorIds));
            return ps;
        });
    }

    @Override
    public int updateQcInspectionDraftNotes(List<QcInspectionDraftNoteUpdate> updates) {
        if (jdbcTemplate == null || updates == null || updates.isEmpty()) {
            return 0;
        }
        int n = updates.size();
        UUID[] opIds = new UUID[n];
        String[] notes = new String[n];
        for (int i = 0; i < n; i++) {
            QcInspectionDraftNoteUpdate u = updates.get(i);
            opIds[i] = u.pieceOperationId();
            notes[i] = u.notes();
        }
        return jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    """
                    UPDATE qc_inspections qi
                    SET notes = NULLIF(u.notes, ''),
                        version = qi.version + 1
                    FROM UNNEST(?::uuid[], ?::text[]) AS u(piece_operation_id, notes)
                    WHERE qi.piece_operation_id = ANY(?)
                      AND qi.piece_operation_id = u.piece_operation_id
                      AND qi.decision IN ('SCHEDULED', 'CLAIMED_IN_PROGRESS')
                    """);
            ps.setArray(1, con.createArrayOf("uuid", opIds));
            ps.setArray(2, con.createArrayOf("text", notes));
            ps.setArray(3, con.createArrayOf("uuid", opIds));
            return ps;
        });
    }

    @Override
    public int bumpPieceOperationVersionsFromStatuses(
            List<UUID> pieceOperationIds, Set<String> allowedStatuses) {
        if (jdbcTemplate == null || pieceOperationIds == null || pieceOperationIds.isEmpty()
                || allowedStatuses == null || allowedStatuses.isEmpty()) {
            return 0;
        }
        String[] statusArr = allowedStatuses.toArray(String[]::new);
        return jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    """
                    UPDATE piece_operations
                    SET version = version + 1
                    WHERE id = ANY(?)
                      AND status = ANY(?)
                    """);
            ps.setArray(1, con.createArrayOf("uuid", pieceOperationIds.toArray(UUID[]::new)));
            ps.setArray(2, con.createArrayOf("varchar", statusArr));
            return ps;
        });
    }

    @Override
    public void insertPieceEvents(List<QcPieceEventInsert> events) {
        if (jdbcTemplate == null || events == null || events.isEmpty()) {
            return;
        }
        int n = events.size();
        UUID[] ids = new UUID[n];
        UUID[] scIds = new UUID[n];
        UUID[] pieceIds = new UUID[n];
        UUID[] opIds = new UUID[n];
        String[] eventTypes = new String[n];
        String[] fromStatuses = new String[n];
        String[] toStatuses = new String[n];
        UUID[] actorIds = new UUID[n];
        Timestamp[] occurredAts = new Timestamp[n];
        String[] notes = new String[n];
        for (int i = 0; i < n; i++) {
            QcPieceEventInsert ev = events.get(i);
            ids[i] = ev.id();
            scIds[i] = ev.scId();
            pieceIds[i] = ev.pieceId();
            opIds[i] = ev.pieceOperationId();
            eventTypes[i] = ev.eventType();
            fromStatuses[i] = ev.fromStatus();
            toStatuses[i] = ev.toStatus();
            actorIds[i] = ev.actorId();
            occurredAts[i] = Timestamp.from(ev.occurredAt());
            notes[i] = ev.note();
        }
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    """
                    INSERT INTO piece_events (
                        id, sc_id, piece_id, piece_operation_id,
                        event_type, from_status, to_status, actor_id, occurred_at, note
                    )
                    SELECT * FROM UNNEST(
                        ?::uuid[], ?::uuid[], ?::uuid[], ?::uuid[],
                        ?::varchar[], ?::varchar[], ?::varchar[], ?::uuid[], ?::timestamptz[], ?::text[]
                    )
                    """);
            ps.setArray(1, con.createArrayOf("uuid", ids));
            ps.setArray(2, con.createArrayOf("uuid", scIds));
            ps.setArray(3, con.createArrayOf("uuid", pieceIds));
            ps.setArray(4, con.createArrayOf("uuid", opIds));
            ps.setArray(5, con.createArrayOf("varchar", eventTypes));
            ps.setArray(6, con.createArrayOf("varchar", fromStatuses));
            ps.setArray(7, con.createArrayOf("varchar", toStatuses));
            ps.setArray(8, con.createArrayOf("uuid", actorIds));
            ps.setArray(9, con.createArrayOf("timestamptz", occurredAts));
            ps.setArray(10, con.createArrayOf("text", notes));
            return ps;
        });
    }

    @Override
    public List<QcPieceOperationRow> findQcInProgressPieceOperations(UUID scProductId, UUID snapshotStepId) {
        return findQcInProgressPieceOperations(scProductId, snapshotStepId, null);
    }

    @Override
    public List<QcPieceOperationRow> findQcInProgressPieceOperations(
            UUID scProductId, UUID snapshotStepId, UUID qcStartedBy) {
        if (jdbcTemplate == null || scProductId == null || snapshotStepId == null) {
            return List.of();
        }
        String sql = """
                SELECT po.id,
                       po.sc_id,
                       po.piece_id,
                       pc.sc_product_id,
                       po.snapshot_step_id,
                       spts.step_order,
                       pc.serial_number,
                       po.status,
                       pc.status AS piece_status,
                       po.qc_started_by,
                       qcu.name AS qc_started_by_name,
                       po.qc_started_at,
                       po.qc_decided_by,
                       po.qc_decided_at,
                       po.version,
                       qi.id AS active_qc_inspection_id,
                       po.vendor_dc_tracker_id,
                       NULL::varchar AS vendor_dc_status,
                       po.vendor_mark_id,
                       NULL::varchar AS previous_operation_status,
                       ARRAY[]::uuid[] AS operator_submitter_ids
                FROM piece_operations po
                JOIN pieces pc ON pc.id = po.piece_id AND pc.sc_id = po.sc_id
                JOIN sc_product_template_steps spts ON spts.id = po.snapshot_step_id AND spts.sc_id = po.sc_id
                LEFT JOIN users qcu ON qcu.id = po.qc_started_by
                LEFT JOIN qc_inspections qi ON qi.piece_operation_id = po.id AND qi.decision IN ('SCHEDULED', 'CLAIMED_IN_PROGRESS')
                WHERE pc.sc_product_id = ?
                  AND po.snapshot_step_id = ?
                  AND po.status = 'QC_IN_PROGRESS'
                """ + (qcStartedBy != null ? "  AND po.qc_started_by = ?\n" : "") + """
                ORDER BY pc.serial_no ASC, po.id ASC
                LIMIT 150
                """;
        if (qcStartedBy != null) {
            return jdbcTemplate.query(sql, (rs, rn) -> mapPieceOperationRow(rs), scProductId, snapshotStepId, qcStartedBy);
        }
        return jdbcTemplate.query(sql, (rs, rn) -> mapPieceOperationRow(rs), scProductId, snapshotStepId);
    }

    @Override
    public List<QcPieceOperationRow> findQcPieceOperationsForStep(
            UUID scProductId, UUID snapshotStepId, Set<String> statuses) {
        if (jdbcTemplate == null || scProductId == null || snapshotStepId == null || statuses == null || statuses.isEmpty()) {
            return List.of();
        }
        String[] statusArr = statuses.toArray(String[]::new);
        return jdbcTemplate.query(
                con -> {
                    PreparedStatement ps = con.prepareStatement(
                            """
                            SELECT po.id,
                                   po.sc_id,
                                   po.piece_id,
                                   pc.sc_product_id,
                                   po.snapshot_step_id,
                                   spts.step_order,
                                   pc.serial_number,
                                   po.status,
                                   pc.status AS piece_status,
                                   po.qc_started_by,
                                   qcu.name AS qc_started_by_name,
                                   po.qc_started_at,
                                   po.qc_decided_by,
                                   po.qc_decided_at,
                                   po.version,
                                   qi.id AS active_qc_inspection_id,
                                   po.vendor_dc_tracker_id,
                                   NULL::varchar AS vendor_dc_status,
                                   po.vendor_mark_id,
                                   NULL::varchar AS previous_operation_status,
                                   COALESCE((SELECT ARRAY_AGG(DISTINCT ov.submitted_by)
                                             FROM operator_values ov
                                             WHERE ov.piece_operation_id = po.id
                                               AND ov.status = 'SUBMITTED'
                                               AND ov.submitted_by IS NOT NULL), ARRAY[]::uuid[])
                                       AS operator_submitter_ids
                            FROM piece_operations po
                            JOIN pieces pc ON pc.id = po.piece_id AND pc.sc_id = po.sc_id
                            JOIN sc_product_template_steps spts ON spts.id = po.snapshot_step_id AND spts.sc_id = po.sc_id
                            LEFT JOIN users qcu ON qcu.id = po.qc_started_by
                            LEFT JOIN qc_inspections qi ON qi.piece_operation_id = po.id AND qi.decision IN ('SCHEDULED', 'CLAIMED_IN_PROGRESS')
                            WHERE pc.sc_product_id = ?
                              AND po.snapshot_step_id = ?
                              AND po.status = ANY(?)
                              AND pc.status NOT IN ('REJECTED', 'CANCELLED', 'AWAITING_REPLACEMENT_RELEASE')
                            ORDER BY pc.serial_no ASC, po.id ASC
                            LIMIT 150
                            """);
                    ps.setObject(1, scProductId);
                    ps.setObject(2, snapshotStepId);
                    ps.setArray(3, con.createArrayOf("varchar", statusArr));
                    return ps;
                },
                (rs, rn) -> mapPieceOperationRow(rs));
    }

    @Override
    public java.util.Map<UUID, QcAssignmentAndRemarkRow> findQcAssignmentAndRemarks(List<UUID> pieceOperationIds) {
        if (jdbcTemplate == null || pieceOperationIds == null || pieceOperationIds.isEmpty()) {
            return java.util.Map.of();
        }
        java.util.Map<UUID, QcAssignmentAndRemarkRow> map = new java.util.HashMap<>();
        jdbcTemplate.query(
                con -> {
                    PreparedStatement ps = con.prepareStatement(
                            """
                            SELECT po.id AS piece_operation_id,
                                   po.qc_assigned_to,
                                   qca.name AS qc_assigned_to_name,
                                   (SELECT qi.notes
                                    FROM qc_inspections qi
                                    WHERE qi.piece_operation_id = po.id
                                    ORDER BY qi.inspected_at DESC NULLS LAST, qi.started_at DESC NULLS LAST, qi.id DESC
                                    LIMIT 1) AS qc_remark
                            FROM piece_operations po
                            LEFT JOIN users qca ON qca.id = po.qc_assigned_to
                            WHERE po.id = ANY(?)
                            """);
                    ps.setArray(1, con.createArrayOf("uuid", pieceOperationIds.toArray(UUID[]::new)));
                    return ps;
                },
                rs -> {
                    UUID opId = MasterDataQuerySupport.readUuid(rs, "piece_operation_id");
                    map.put(opId, new QcAssignmentAndRemarkRow(
                            opId,
                            MasterDataQuerySupport.readUuid(rs, "qc_assigned_to"),
                            rs.getString("qc_assigned_to_name"),
                            rs.getString("qc_remark")));
                });
        return map;
    }

    @Override
    public List<EligibleQcUserRow> findEligibleQcUsersForSection(UUID sectionId) {
        if (jdbcTemplate == null || sectionId == null) {
            return List.of();
        }
        return jdbcTemplate.query(
                """
                SELECT DISTINCT u.id, u.name, u.employee_id
                FROM users u
                JOIN user_sections us ON us.user_id = u.id
                JOIN user_roles ur ON ur.user_id = u.id
                JOIN roles r ON r.id = ur.role_id
                WHERE u.active = TRUE
                  AND us.section_id = ?
                  AND r.name = 'QC'
                ORDER BY u.name ASC
                """,
                (rs, rn) -> new EligibleQcUserRow(
                        MasterDataQuerySupport.readUuid(rs, "id"),
                        rs.getString("name"),
                        rs.getString("employee_id")),
                sectionId);
    }

    @Override
    public boolean isEligibleQcUserForSection(UUID userId, UUID sectionId) {
        if (jdbcTemplate == null || userId == null || sectionId == null) {
            return false;
        }
        Integer cnt = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM users u
                JOIN user_sections us ON us.user_id = u.id
                JOIN user_roles ur ON ur.user_id = u.id
                JOIN roles r ON r.id = ur.role_id
                WHERE u.id = ?
                  AND u.active = TRUE
                  AND us.section_id = ?
                  AND r.name = 'QC'
                """,
                Integer.class,
                userId,
                sectionId);
        return cnt != null && cnt > 0;
    }

    @Override
    public List<UUID> findAssignableQcPieceOperationIds(
            UUID scProductId, UUID snapshotStepId, Set<String> allowedStatuses) {
        if (jdbcTemplate == null || scProductId == null || snapshotStepId == null
                || allowedStatuses == null || allowedStatuses.isEmpty()) {
            return List.of();
        }
        String[] statusArr = allowedStatuses.toArray(String[]::new);
        return jdbcTemplate.query(
                con -> {
                    PreparedStatement ps = con.prepareStatement(
                            """
                            SELECT po.id
                            FROM piece_operations po
                            JOIN pieces pc ON pc.id = po.piece_id AND pc.sc_id = po.sc_id
                            WHERE pc.sc_product_id = ?
                              AND po.snapshot_step_id = ?
                              AND po.status = ANY(?)
                              AND pc.status NOT IN ('REJECTED', 'CANCELLED', 'AWAITING_REPLACEMENT_RELEASE')
                            ORDER BY po.id ASC
                            """);
                    ps.setObject(1, scProductId);
                    ps.setObject(2, snapshotStepId);
                    ps.setArray(3, con.createArrayOf("varchar", statusArr));
                    return ps;
                },
                (rs, rn) -> MasterDataQuerySupport.readUuid(rs, "id"));
    }

    @Override
    public int assignQcPieceOperations(
            List<UUID> pieceOperationIds,
            Set<String> allowedStatuses,
            UUID assigneeUserId,
            UUID actorId,
            Instant now) {
        if (jdbcTemplate == null || pieceOperationIds == null || pieceOperationIds.isEmpty()
                || allowedStatuses == null || allowedStatuses.isEmpty()) {
            return 0;
        }
        String[] statusArr = allowedStatuses.toArray(String[]::new);
        Timestamp nowTs = assigneeUserId != null ? Timestamp.from(now) : null;
        UUID assignedBy = assigneeUserId != null ? actorId : null;
        return jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    """
                    UPDATE piece_operations
                    SET qc_assigned_to = ?,
                        qc_assigned_at = ?,
                        qc_assigned_by = ?,
                        version = version + 1
                    WHERE id = ANY(?)
                      AND status = ANY(?)
                    """);
            ps.setObject(1, assigneeUserId);
            ps.setTimestamp(2, nowTs);
            ps.setObject(3, assignedBy);
            ps.setArray(4, con.createArrayOf("uuid", pieceOperationIds.toArray(UUID[]::new)));
            ps.setArray(5, con.createArrayOf("varchar", statusArr));
            return ps;
        });
    }

    @Override
    public List<QcPieceOperationRow> lockPieceOperationsForQcGrid(List<UUID> pieceOperationIds) {
        return queryPieceOperationsForQcGrid(pieceOperationIds, true);
    }

    @Override
    public List<QcPieceOperationRow> findPieceOperationsForQcGrid(List<UUID> pieceOperationIds) {
        return queryPieceOperationsForQcGrid(pieceOperationIds, false);
    }

    private List<QcPieceOperationRow> queryPieceOperationsForQcGrid(
            List<UUID> pieceOperationIds, boolean forUpdate) {
        if (jdbcTemplate == null || pieceOperationIds == null || pieceOperationIds.isEmpty()) {
            return List.of();
        }
        String sql = """
                SELECT po.id,
                       po.sc_id,
                       po.piece_id,
                       pc.sc_product_id,
                       po.snapshot_step_id,
                       spts.step_order,
                       pc.serial_number,
                       po.status,
                       pc.status AS piece_status,
                       po.qc_started_by,
                       qcu.name AS qc_started_by_name,
                       po.qc_started_at,
                       po.qc_decided_by,
                       po.qc_decided_at,
                       po.version,
                       qi.id AS active_qc_inspection_id,
                       po.vendor_dc_tracker_id,
                       vdt.status AS vendor_dc_status,
                       po.vendor_mark_id,
                       (SELECT prev_po.status
                        FROM piece_operations prev_po
                        JOIN sc_product_template_steps prev_spts
                          ON prev_spts.id = prev_po.snapshot_step_id AND prev_spts.sc_id = prev_po.sc_id
                        WHERE prev_po.piece_id = po.piece_id
                          AND prev_po.status <> 'SUPERSEDED'
                          AND prev_spts.is_extra_process = FALSE
                          AND (prev_spts.step_order < spts.step_order
                               OR (prev_spts.step_order = spts.step_order AND prev_po.id < po.id))
                        ORDER BY prev_spts.step_order DESC, prev_po.id DESC
                        LIMIT 1) AS previous_operation_status,
                       COALESCE((SELECT ARRAY_AGG(DISTINCT ov.submitted_by)
                                 FROM operator_values ov
                                 WHERE ov.piece_operation_id = po.id
                                   AND ov.status = 'SUBMITTED'
                                   AND ov.submitted_by IS NOT NULL), ARRAY[]::uuid[])
                           AS operator_submitter_ids
                FROM piece_operations po
                JOIN pieces pc ON pc.id = po.piece_id AND pc.sc_id = po.sc_id
                JOIN sc_product_template_steps spts ON spts.id = po.snapshot_step_id AND spts.sc_id = po.sc_id
                LEFT JOIN users qcu ON qcu.id = po.qc_started_by
                LEFT JOIN qc_inspections qi ON qi.piece_operation_id = po.id AND qi.decision IN ('SCHEDULED', 'CLAIMED_IN_PROGRESS')
                LEFT JOIN vendor_dc_trackers vdt ON vdt.id = po.vendor_dc_tracker_id AND vdt.sc_id = po.sc_id
                WHERE po.id = ANY(?)
                ORDER BY pc.id ASC, po.id ASC
                """ + (forUpdate ? "FOR UPDATE OF pc, po" : "");
        return jdbcTemplate.query(
                con -> {
                    PreparedStatement ps = con.prepareStatement(sql);
                    ps.setArray(1, con.createArrayOf("uuid", pieceOperationIds.toArray(UUID[]::new)));
                    return ps;
                },
                (rs, rowNum) -> mapPieceOperationRow(rs));
    }

    @Override
    public List<QcStepParameterSpecRow> findStepParameterSpecs(UUID snapshotStepId) {
        if (jdbcTemplate == null || snapshotStepId == null) {
            return List.of();
        }
        return jdbcTemplate.query(
                """
                SELECT p.id AS step_parameter_id,
                       p.code,
                       p.name,
                       p.kind,
                       p.data_type,
                       p.is_optional,
                       p.expected_numeric,
                       p.expected_bool,
                       p.expected_option_code,
                       dv.min_value,
                       dv.target_value,
                       dv.max_value,
                       p.options_json::text AS options_json
                FROM sc_product_step_parameters p
                LEFT JOIN sc_product_dynamic_values dv
                       ON dv.snapshot_step_id = p.snapshot_step_id
                      AND dv.step_parameter_id = p.id
                WHERE p.snapshot_step_id = ?
                ORDER BY p.param_order ASC, p.id ASC
                """,
                (rs, rowNum) -> new QcStepParameterSpecRow(
                        MasterDataQuerySupport.readUuid(rs, "step_parameter_id"),
                        rs.getString("code"),
                        rs.getString("name"),
                        rs.getString("kind"),
                        rs.getString("data_type"),
                        rs.getBoolean("is_optional"),
                        rs.getBigDecimal("expected_numeric"),
                        rs.getObject("expected_bool", Boolean.class),
                        rs.getString("expected_option_code"),
                        rs.getBigDecimal("min_value"),
                        rs.getBigDecimal("target_value"),
                        rs.getBigDecimal("max_value"),
                        rs.getString("options_json")),
                snapshotStepId);
    }

    @Override
    public List<OperatorSubmittedValueRow> findSubmittedOperatorValues(List<UUID> pieceOperationIds) {
        if (jdbcTemplate == null || pieceOperationIds == null || pieceOperationIds.isEmpty()) {
            return List.of();
        }
        return jdbcTemplate.query(
                con -> {
                    PreparedStatement ps = con.prepareStatement(
                            """
                            SELECT piece_operation_id,
                                   step_parameter_id,
                                   val_numeric,
                                   val_bool,
                                   val_text,
                                   val_option_code,
                                   val_option_label,
                                   val_file_id,
                                   judged_min,
                                   judged_max,
                                   judged_target,
                                   result,
                                   submitted_at,
                                   submitted_by
                            FROM operator_values
                            WHERE piece_operation_id = ANY(?)
                              AND status = 'SUBMITTED'
                            """);
                    ps.setArray(1, con.createArrayOf("uuid", pieceOperationIds.toArray(UUID[]::new)));
                    return ps;
                },
                (rs, rowNum) -> {
                    Timestamp submittedTs = rs.getTimestamp("submitted_at");
                    return new OperatorSubmittedValueRow(
                            MasterDataQuerySupport.readUuid(rs, "piece_operation_id"),
                            MasterDataQuerySupport.readUuid(rs, "step_parameter_id"),
                            rs.getBigDecimal("val_numeric"),
                            rs.getObject("val_bool", Boolean.class),
                            rs.getString("val_text"),
                            rs.getString("val_option_code"),
                            rs.getString("val_option_label"),
                            MasterDataQuerySupport.readUuid(rs, "val_file_id"),
                            rs.getBigDecimal("judged_min"),
                            rs.getBigDecimal("judged_max"),
                            rs.getBigDecimal("judged_target"),
                            rs.getString("result"),
                            submittedTs == null ? null : submittedTs.toInstant(),
                            MasterDataQuerySupport.readUuid(rs, "submitted_by"));
                });
    }

    @Override
    public List<MeasurementValueRow> findMeasurementValuesByPieceOperationIds(List<UUID> pieceOperationIds) {
        if (jdbcTemplate == null || pieceOperationIds == null || pieceOperationIds.isEmpty()) {
            return List.of();
        }
        return jdbcTemplate.query(
                con -> {
                    PreparedStatement ps = con.prepareStatement(
                            """
                            SELECT id,
                                   qc_inspection_id,
                                   piece_operation_id,
                                   step_parameter_id,
                                   status,
                                   val_numeric,
                                   val_bool,
                                   val_text,
                                   val_option_code,
                                   val_option_label,
                                   val_file_id,
                                   result,
                                   updated_at,
                                   updated_by,
                                   submitted_at,
                                   submitted_by
                            FROM measurement_values
                            WHERE piece_operation_id = ANY(?)
                            """);
                    ps.setArray(1, con.createArrayOf("uuid", pieceOperationIds.toArray(UUID[]::new)));
                    return ps;
                },
                (rs, rowNum) -> {
                    Timestamp updatedTs = rs.getTimestamp("updated_at");
                    Timestamp submittedTs = rs.getTimestamp("submitted_at");
                    String statusStr = rs.getString("status");
                    return new MeasurementValueRow(
                            MasterDataQuerySupport.readUuid(rs, "id"),
                            MasterDataQuerySupport.readUuid(rs, "qc_inspection_id"),
                            MasterDataQuerySupport.readUuid(rs, "piece_operation_id"),
                            MasterDataQuerySupport.readUuid(rs, "step_parameter_id"),
                            statusStr != null ? QcValueStatus.valueOf(statusStr) : QcValueStatus.DRAFT,
                            rs.getBigDecimal("val_numeric"),
                            rs.getObject("val_bool", Boolean.class),
                            rs.getString("val_text"),
                            rs.getString("val_option_code"),
                            rs.getString("val_option_label"),
                            MasterDataQuerySupport.readUuid(rs, "val_file_id"),
                            rs.getString("result"),
                            updatedTs == null ? null : updatedTs.toInstant(),
                            MasterDataQuerySupport.readUuid(rs, "updated_by"),
                            submittedTs == null ? null : submittedTs.toInstant(),
                            MasterDataQuerySupport.readUuid(rs, "submitted_by"));
                });
    }

    @Override
    public void upsertDraftMeasurementValues(List<QcDraftValueUpsert> values, UUID actorId, Instant now) {
        if (jdbcTemplate == null || values == null || values.isEmpty()) {
            return;
        }
        int n = values.size();
        UUID[] ids = new UUID[n];
        UUID[] scIds = new UUID[n];
        UUID[] qcInspIds = new UUID[n];
        UUID[] pieceIds = new UUID[n];
        UUID[] opIds = new UUID[n];
        UUID[] stepIds = new UUID[n];
        UUID[] paramIds = new UUID[n];
        BigDecimal[] valNumerics = new BigDecimal[n];
        Boolean[] valBools = new Boolean[n];
        String[] valTexts = new String[n];
        String[] valOptionCodes = new String[n];
        String[] valOptionLabels = new String[n];
        UUID[] valFileIds = new UUID[n];
        BigDecimal[] judgedMins = new BigDecimal[n];
        BigDecimal[] judgedMaxs = new BigDecimal[n];
        BigDecimal[] judgedTargets = new BigDecimal[n];
        String[] results = new String[n];
        for (int i = 0; i < n; i++) {
            QcDraftValueUpsert v = values.get(i);
            ids[i] = v.id();
            scIds[i] = v.scId();
            qcInspIds[i] = v.qcInspectionId();
            pieceIds[i] = v.pieceId();
            opIds[i] = v.pieceOperationId();
            stepIds[i] = v.snapshotStepId();
            paramIds[i] = v.stepParameterId();
            valNumerics[i] = v.valNumeric();
            valBools[i] = v.valBool();
            valTexts[i] = v.valText();
            valOptionCodes[i] = v.valOptionCode();
            valOptionLabels[i] = v.valOptionLabel();
            valFileIds[i] = v.valFileId();
            judgedMins[i] = v.judgedMin();
            judgedMaxs[i] = v.judgedMax();
            judgedTargets[i] = v.judgedTarget();
            results[i] = v.result();
        }
        Timestamp nowTs = Timestamp.from(now);
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    """
                    INSERT INTO measurement_values (
                        id, sc_id, qc_inspection_id, piece_id, piece_operation_id,
                        snapshot_step_id, step_parameter_id, status,
                        val_numeric, val_bool, val_text, val_option_code, val_option_label,
                        val_file_id, judged_min, judged_max, judged_target, result,
                        updated_by, updated_at
                    )
                    SELECT u.id, u.sc_id, u.qc_inspection_id, u.piece_id, u.piece_operation_id,
                           u.snapshot_step_id, u.step_parameter_id, 'DRAFT',
                           u.val_numeric, u.val_bool, u.val_text, u.val_option_code, u.val_option_label,
                           u.val_file_id, u.judged_min, u.judged_max, u.judged_target, u.result,
                           ?, ?
                    FROM UNNEST(
                        ?::uuid[], ?::uuid[], ?::uuid[], ?::uuid[], ?::uuid[],
                        ?::uuid[], ?::uuid[],
                        ?::numeric[], ?::boolean[], ?::text[], ?::varchar[], ?::varchar[],
                        ?::uuid[], ?::numeric[], ?::numeric[], ?::numeric[], ?::varchar[]
                    ) AS u(
                        id, sc_id, qc_inspection_id, piece_id, piece_operation_id,
                        snapshot_step_id, step_parameter_id,
                        val_numeric, val_bool, val_text, val_option_code, val_option_label,
                        val_file_id, judged_min, judged_max, judged_target, result
                    )
                    ON CONFLICT (piece_operation_id, step_parameter_id) DO UPDATE SET
                        qc_inspection_id = EXCLUDED.qc_inspection_id,
                        val_numeric = EXCLUDED.val_numeric,
                        val_bool = EXCLUDED.val_bool,
                        val_text = EXCLUDED.val_text,
                        val_option_code = EXCLUDED.val_option_code,
                        val_option_label = EXCLUDED.val_option_label,
                        val_file_id = EXCLUDED.val_file_id,
                        judged_min = EXCLUDED.judged_min,
                        judged_max = EXCLUDED.judged_max,
                        judged_target = EXCLUDED.judged_target,
                        result = EXCLUDED.result,
                        updated_by = EXCLUDED.updated_by,
                        updated_at = EXCLUDED.updated_at
                    """);
            ps.setObject(1, actorId);
            ps.setTimestamp(2, nowTs);
            ps.setArray(3, con.createArrayOf("uuid", ids));
            ps.setArray(4, con.createArrayOf("uuid", scIds));
            ps.setArray(5, con.createArrayOf("uuid", qcInspIds));
            ps.setArray(6, con.createArrayOf("uuid", pieceIds));
            ps.setArray(7, con.createArrayOf("uuid", opIds));
            ps.setArray(8, con.createArrayOf("uuid", stepIds));
            ps.setArray(9, con.createArrayOf("uuid", paramIds));
            ps.setArray(10, con.createArrayOf("numeric", valNumerics));
            ps.setArray(11, con.createArrayOf("boolean", valBools));
            ps.setArray(12, con.createArrayOf("text", valTexts));
            ps.setArray(13, con.createArrayOf("varchar", valOptionCodes));
            ps.setArray(14, con.createArrayOf("varchar", valOptionLabels));
            ps.setArray(15, con.createArrayOf("uuid", valFileIds));
            ps.setArray(16, con.createArrayOf("numeric", judgedMins));
            ps.setArray(17, con.createArrayOf("numeric", judgedMaxs));
            ps.setArray(18, con.createArrayOf("numeric", judgedTargets));
            ps.setArray(19, con.createArrayOf("varchar", results));
            return ps;
        });
    }

    @Override
    public int bumpPieceOperationVersions(List<UUID> pieceOperationIds) {
        if (jdbcTemplate == null || pieceOperationIds == null || pieceOperationIds.isEmpty()) {
            return 0;
        }
        return jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    """
                    UPDATE piece_operations
                    SET version = version + 1
                    WHERE id = ANY(?)
                      AND status = 'QC_IN_PROGRESS'
                    """);
            ps.setArray(1, con.createArrayOf("uuid", pieceOperationIds.toArray(UUID[]::new)));
            return ps;
        });
    }

    @Override
    public void lockDailyPriorityEntries(UUID scProductId, UUID snapshotStepId) {
        if (jdbcTemplate == null || scProductId == null || snapshotStepId == null) {
            return;
        }
        jdbcTemplate.queryForList(
                """
                SELECT id
                FROM daily_priority_entries
                WHERE sc_product_id = ?
                  AND snapshot_step_id = ?
                  AND status = 'ACTIVE'
                ORDER BY id ASC
                FOR UPDATE
                """,
                UUID.class,
                scProductId,
                snapshotStepId);
    }

    @Override
    public int deleteBlankOptionalQcDrafts(List<UUID> pieceOperationIds) {
        if (jdbcTemplate == null || pieceOperationIds == null || pieceOperationIds.isEmpty()) {
            return 0;
        }
        return jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    """
                    DELETE FROM measurement_values
                    WHERE piece_operation_id = ANY(?)
                      AND status = 'DRAFT'
                      AND val_numeric IS NULL
                      AND val_bool IS NULL
                      AND val_text IS NULL
                      AND val_option_code IS NULL
                      AND val_file_id IS NULL
                    """);
            ps.setArray(1, con.createArrayOf("uuid", pieceOperationIds.toArray(UUID[]::new)));
            return ps;
        });
    }

    @Override
    public int markMeasurementValuesSubmitted(List<QcSubmittedValueUpdate> updates, UUID actorId, Instant now) {
        if (jdbcTemplate == null || updates == null || updates.isEmpty()) {
            return 0;
        }
        int n = updates.size();
        UUID[] opIds = new UUID[n];
        UUID[] paramIds = new UUID[n];
        BigDecimal[] judgedMins = new BigDecimal[n];
        BigDecimal[] judgedMaxs = new BigDecimal[n];
        BigDecimal[] judgedTargets = new BigDecimal[n];
        String[] results = new String[n];
        java.util.LinkedHashSet<UUID> distinctOpIds = new java.util.LinkedHashSet<>();
        for (int i = 0; i < n; i++) {
            QcSubmittedValueUpdate u = updates.get(i);
            opIds[i] = u.pieceOperationId();
            paramIds[i] = u.stepParameterId();
            judgedMins[i] = u.judgedMin();
            judgedMaxs[i] = u.judgedMax();
            judgedTargets[i] = u.judgedTarget();
            results[i] = u.result();
            distinctOpIds.add(u.pieceOperationId());
        }
        UUID[] opIdFilter = distinctOpIds.toArray(UUID[]::new);
        Timestamp nowTs = Timestamp.from(now);
        return jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    """
                    UPDATE measurement_values mv
                    SET status = 'SUBMITTED',
                        judged_min = u.judged_min,
                        judged_max = u.judged_max,
                        judged_target = u.judged_target,
                        result = u.result,
                        submitted_by = ?,
                        submitted_at = ?,
                        recorded_by = COALESCE(mv.recorded_by, ?),
                        recorded_at = COALESCE(mv.recorded_at, ?)
                    FROM UNNEST(
                        ?::uuid[], ?::uuid[], ?::numeric[], ?::numeric[], ?::numeric[], ?::varchar[]
                    ) AS u(piece_operation_id, step_parameter_id, judged_min, judged_max, judged_target, result)
                    WHERE mv.piece_operation_id = ANY(?)
                      AND mv.piece_operation_id = u.piece_operation_id
                      AND mv.step_parameter_id = u.step_parameter_id
                      AND mv.status = 'DRAFT'
                    """);
            ps.setObject(1, actorId);
            ps.setTimestamp(2, nowTs);
            ps.setObject(3, actorId);
            ps.setTimestamp(4, nowTs);
            ps.setArray(5, con.createArrayOf("uuid", opIds));
            ps.setArray(6, con.createArrayOf("uuid", paramIds));
            ps.setArray(7, con.createArrayOf("numeric", judgedMins));
            ps.setArray(8, con.createArrayOf("numeric", judgedMaxs));
            ps.setArray(9, con.createArrayOf("numeric", judgedTargets));
            ps.setArray(10, con.createArrayOf("varchar", results));
            ps.setArray(11, con.createArrayOf("uuid", opIdFilter));
            return ps;
        });
    }

    @Override
    public int markPieceOperationsQcDecided(List<QcPieceOperationDecisionUpdate> updates, UUID actorId, Instant now) {
        return markPieceOperationsQcDecided(updates, false, actorId, now);
    }

    @Override
    public int markPieceOperationsQcDecided(
            List<QcPieceOperationDecisionUpdate> updates,
            boolean stampVendorSubmittedAt,
            UUID actorId,
            Instant now) {
        if (jdbcTemplate == null || updates == null || updates.isEmpty()) {
            return 0;
        }
        int n = updates.size();
        UUID[] opIds = new UUID[n];
        String[] targetStatuses = new String[n];
        for (int i = 0; i < n; i++) {
            QcPieceOperationDecisionUpdate u = updates.get(i);
            opIds[i] = u.pieceOperationId();
            targetStatuses[i] = u.targetStatus();
        }
        Timestamp nowTs = Timestamp.from(now);
        return jdbcTemplate.update(con -> {
            String sql = stampVendorSubmittedAt
                    ? """
                      UPDATE piece_operations po
                      SET status = u.target_status,
                          qc_decided_at = ?,
                          qc_decided_by = ?,
                          completed_at = ?,
                          completed_by = ?,
                          submitted_at = COALESCE(po.submitted_at, ?),
                          version = po.version + 1
                      FROM UNNEST(?::uuid[], ?::varchar[]) AS u(piece_operation_id, target_status)
                      WHERE po.id = ANY(?)
                        AND po.id = u.piece_operation_id
                        AND po.status = 'QC_IN_PROGRESS'
                      """
                    : """
                      UPDATE piece_operations po
                      SET status = u.target_status,
                          qc_decided_at = ?,
                          qc_decided_by = ?,
                          completed_at = ?,
                          completed_by = ?,
                          version = po.version + 1
                      FROM UNNEST(?::uuid[], ?::varchar[]) AS u(piece_operation_id, target_status)
                      WHERE po.id = ANY(?)
                        AND po.id = u.piece_operation_id
                        AND po.status = 'QC_IN_PROGRESS'
                      """;
            PreparedStatement ps = con.prepareStatement(sql);
            ps.setTimestamp(1, nowTs);
            ps.setObject(2, actorId);
            ps.setTimestamp(3, nowTs);
            ps.setObject(4, actorId);
            int idx = 5;
            if (stampVendorSubmittedAt) {
                ps.setTimestamp(idx++, nowTs);
            }
            ps.setArray(idx++, con.createArrayOf("uuid", opIds));
            ps.setArray(idx++, con.createArrayOf("varchar", targetStatuses));
            ps.setArray(idx, con.createArrayOf("uuid", opIds));
            return ps;
        });
    }

    @Override
    public int markPieceOperationsQcDecidedFromStatuses(
            List<QcPieceOperationDecisionUpdate> updates,
            Set<String> allowedFromStatuses,
            UUID actorId,
            Instant now) {
        if (jdbcTemplate == null || updates == null || updates.isEmpty()
                || allowedFromStatuses == null || allowedFromStatuses.isEmpty()) {
            return 0;
        }
        int n = updates.size();
        UUID[] opIds = new UUID[n];
        String[] targetStatuses = new String[n];
        for (int i = 0; i < n; i++) {
            QcPieceOperationDecisionUpdate u = updates.get(i);
            opIds[i] = u.pieceOperationId();
            targetStatuses[i] = u.targetStatus();
        }
        String[] fromArr = allowedFromStatuses.toArray(String[]::new);
        Timestamp nowTs = Timestamp.from(now);
        return jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    """
                    UPDATE piece_operations po
                    SET status = u.target_status,
                        qc_started_at = COALESCE(po.qc_started_at, ?),
                        qc_started_by = COALESCE(po.qc_started_by, ?),
                        qc_decided_at = ?,
                        qc_decided_by = ?,
                        completed_at = ?,
                        completed_by = ?,
                        version = po.version + 1
                    FROM UNNEST(?::uuid[], ?::varchar[]) AS u(piece_operation_id, target_status)
                    WHERE po.id = ANY(?)
                      AND po.id = u.piece_operation_id
                      AND po.status = ANY(?)
                    """);
            ps.setTimestamp(1, nowTs);
            ps.setObject(2, actorId);
            ps.setTimestamp(3, nowTs);
            ps.setObject(4, actorId);
            ps.setTimestamp(5, nowTs);
            ps.setObject(6, actorId);
            ps.setArray(7, con.createArrayOf("uuid", opIds));
            ps.setArray(8, con.createArrayOf("varchar", targetStatuses));
            ps.setArray(9, con.createArrayOf("uuid", opIds));
            ps.setArray(10, con.createArrayOf("varchar", fromArr));
            return ps;
        });
    }

    @Override
    public List<VendorReturnOperationRow> lockVendorPieceOperationsForReturn(List<UUID> pieceOperationIds) {
        if (jdbcTemplate == null || pieceOperationIds == null || pieceOperationIds.isEmpty()) {
            return List.of();
        }
        return jdbcTemplate.query(
                con -> {
                    PreparedStatement ps = con.prepareStatement(
                            """
                            SELECT po.id,
                                   po.sc_id,
                                   po.piece_id,
                                   pc.sc_product_id,
                                   po.snapshot_step_id,
                                   spts.step_order,
                                   pc.serial_number,
                                   po.status,
                                   pc.status AS piece_status,
                                   sh.status AS sc_status,
                                   (CASE
                                       WHEN po.route_type IS NOT NULL THEN po.route_type
                                       WHEN po.vendor_mark_id IS NOT NULL OR po.vendor_dc_tracker_id IS NOT NULL THEN 'VENDOR'
                                       WHEN po.daily_priority_entry_id IS NOT NULL OR po.scheduled_operator_id IS NOT NULL THEN 'IN_HOUSE'
                                       ELSE o.kind
                                   END) AS operation_kind,
                                   po.vendor_dc_tracker_id,
                                   vdt.status AS vendor_dc_status,
                                   po.version
                            FROM piece_operations po
                            JOIN pieces pc ON pc.id = po.piece_id AND pc.sc_id = po.sc_id
                            JOIN sc_headers sh ON sh.id = po.sc_id
                            JOIN sc_product_template_steps spts ON spts.id = po.snapshot_step_id AND spts.sc_id = po.sc_id
                            LEFT JOIN operations o ON o.id = spts.operation_id
                            LEFT JOIN vendor_dc_trackers vdt ON vdt.id = po.vendor_dc_tracker_id AND vdt.sc_id = po.sc_id
                            WHERE po.id = ANY(?)
                            ORDER BY pc.id ASC, po.id ASC
                            FOR UPDATE OF pc, po
                            """);
                    ps.setArray(1, con.createArrayOf("uuid", pieceOperationIds.toArray(UUID[]::new)));
                    return ps;
                },
                (rs, rowNum) -> new VendorReturnOperationRow(
                        MasterDataQuerySupport.readUuid(rs, "id"),
                        MasterDataQuerySupport.readUuid(rs, "sc_id"),
                        MasterDataQuerySupport.readUuid(rs, "piece_id"),
                        MasterDataQuerySupport.readUuid(rs, "sc_product_id"),
                        MasterDataQuerySupport.readUuid(rs, "snapshot_step_id"),
                        rs.getInt("step_order"),
                        rs.getString("serial_number"),
                        rs.getString("status"),
                        rs.getString("piece_status"),
                        rs.getString("sc_status"),
                        rs.getString("operation_kind"),
                        MasterDataQuerySupport.readUuid(rs, "vendor_dc_tracker_id"),
                        rs.getString("vendor_dc_status"),
                        rs.getLong("version")));
    }

    @Override
    public int markVendorPieceOperationsQcPending(List<UUID> pieceOperationIds, Instant submittedAt) {
        if (jdbcTemplate == null || pieceOperationIds == null || pieceOperationIds.isEmpty()) {
            return 0;
        }
        Timestamp submittedTs = Timestamp.from(submittedAt);
        return jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    """
                    UPDATE piece_operations
                    SET status = 'QC_PENDING',
                        submitted_at = ?,
                        version = version + 1
                    WHERE id = ANY(?)
                      AND status = 'PENDING'
                    """);
            ps.setTimestamp(1, submittedTs);
            ps.setArray(2, con.createArrayOf("uuid", pieceOperationIds.toArray(UUID[]::new)));
            return ps;
        });
    }

    @Override
    public int deleteAllDraftMeasurementValues(List<UUID> pieceOperationIds) {
        if (jdbcTemplate == null || pieceOperationIds == null || pieceOperationIds.isEmpty()) {
            return 0;
        }
        return jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    """
                    DELETE FROM measurement_values
                    WHERE piece_operation_id = ANY(?)
                      AND status = 'DRAFT'
                    """);
            ps.setArray(1, con.createArrayOf("uuid", pieceOperationIds.toArray(UUID[]::new)));
            return ps;
        });
    }

    @Override
    public int releaseClaimedQcInspections(List<UUID> pieceOperationIds) {
        if (jdbcTemplate == null || pieceOperationIds == null || pieceOperationIds.isEmpty()) {
            return 0;
        }
        return jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    """
                    UPDATE qc_inspections
                    SET decision = 'SCHEDULED',
                        started_at = NULL,
                        version = version + 1
                    WHERE piece_operation_id = ANY(?)
                      AND decision = 'CLAIMED_IN_PROGRESS'
                    """);
            ps.setArray(1, con.createArrayOf("uuid", pieceOperationIds.toArray(UUID[]::new)));
            return ps;
        });
    }

    @Override
    public int releasePieceOperationsFromQc(List<QcPieceOperationReleaseUpdate> updates) {
        if (jdbcTemplate == null || updates == null || updates.isEmpty()) {
            return 0;
        }
        int n = updates.size();
        UUID[] opIds = new UUID[n];
        String[] targetStatuses = new String[n];
        for (int i = 0; i < n; i++) {
            QcPieceOperationReleaseUpdate u = updates.get(i);
            opIds[i] = u.pieceOperationId();
            targetStatuses[i] = u.targetStatus();
        }
        return jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    """
                    UPDATE piece_operations po
                    SET status = u.target_status,
                        qc_started_at = NULL,
                        qc_started_by = NULL,
                        version = po.version + 1
                    FROM UNNEST(?::uuid[], ?::varchar[]) AS u(piece_operation_id, target_status)
                    WHERE po.id = ANY(?)
                      AND po.id = u.piece_operation_id
                      AND po.status = 'QC_IN_PROGRESS'
                    """);
            ps.setArray(1, con.createArrayOf("uuid", opIds));
            ps.setArray(2, con.createArrayOf("varchar", targetStatuses));
            ps.setArray(3, con.createArrayOf("uuid", opIds));
            return ps;
        });
    }

    @Override
    public int markQcInspectionsDecided(List<QcInspectionDecisionUpdate> updates, Instant now) {
        return markQcInspectionsDecided(updates, null, now);
    }

    @Override
    public int markQcInspectionsDecided(List<QcInspectionDecisionUpdate> updates, UUID inspectorId, Instant now) {
        if (jdbcTemplate == null || updates == null || updates.isEmpty()) {
            return 0;
        }
        int n = updates.size();
        UUID[] opIds = new UUID[n];
        String[] decisions = new String[n];
        String[] notes = new String[n];
        for (int i = 0; i < n; i++) {
            QcInspectionDecisionUpdate u = updates.get(i);
            opIds[i] = u.pieceOperationId();
            decisions[i] = u.decision().name();
            notes[i] = u.notes();
        }
        Timestamp nowTs = Timestamp.from(now);
        return jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    """
                    UPDATE qc_inspections qi
                    SET decision = u.decision,
                        inspector_id = COALESCE(?, qi.inspector_id),
                        notes = COALESCE(u.notes, qi.notes),
                        inspected_at = ?,
                        version = qi.version + 1
                    FROM UNNEST(?::uuid[], ?::varchar[], ?::text[]) AS u(piece_operation_id, decision, notes)
                    WHERE qi.piece_operation_id = ANY(?)
                      AND qi.piece_operation_id = u.piece_operation_id
                      AND qi.decision IN ('SCHEDULED', 'CLAIMED_IN_PROGRESS')
                    """);
            ps.setObject(1, inspectorId);
            ps.setTimestamp(2, nowTs);
            ps.setArray(3, con.createArrayOf("uuid", opIds));
            ps.setArray(4, con.createArrayOf("varchar", decisions));
            ps.setArray(5, con.createArrayOf("text", notes));
            ps.setArray(6, con.createArrayOf("uuid", opIds));
            return ps;
        });
    }

    @Override
    public List<QcPieceLockRow> lockPiecesByIdOrder(List<UUID> pieceIds) {
        if (jdbcTemplate == null || pieceIds == null || pieceIds.isEmpty()) {
            return List.of();
        }
        return jdbcTemplate.query(
                con -> {
                    PreparedStatement ps = con.prepareStatement(
                            """
                            SELECT id, sc_id, sc_product_id, status, version
                            FROM pieces
                            WHERE id = ANY(?)
                            ORDER BY id ASC
                            FOR UPDATE
                            """);
                    ps.setArray(1, con.createArrayOf("uuid", pieceIds.toArray(UUID[]::new)));
                    return ps;
                },
                (rs, rowNum) -> new QcPieceLockRow(
                        MasterDataQuerySupport.readUuid(rs, "id"),
                        MasterDataQuerySupport.readUuid(rs, "sc_id"),
                        MasterDataQuerySupport.readUuid(rs, "sc_product_id"),
                        rs.getString("status"),
                        rs.getLong("version")));
    }

    @Override
    public List<NextOperationCandidateRow> findNextPendingOperationsForPieces(List<UUID> pieceIds) {
        if (jdbcTemplate == null || pieceIds == null || pieceIds.isEmpty()) {
            return List.of();
        }
        return jdbcTemplate.query(
                con -> {
                    PreparedStatement ps = con.prepareStatement(
                            """
                            SELECT DISTINCT ON (po.piece_id)
                                   po.piece_id,
                                   po.id AS next_piece_operation_id,
                                   po.snapshot_step_id AS next_snapshot_step_id,
                                   spts.step_order AS next_step_order,
                                   (CASE
                                       WHEN po.route_type IS NOT NULL THEN po.route_type
                                       WHEN po.vendor_mark_id IS NOT NULL OR po.vendor_dc_tracker_id IS NOT NULL THEN 'VENDOR'
                                       WHEN po.daily_priority_entry_id IS NOT NULL OR po.scheduled_operator_id IS NOT NULL THEN 'IN_HOUSE'
                                       ELSE o.kind
                                   END) AS next_operation_kind
                            FROM piece_operations po
                            JOIN sc_product_template_steps spts ON spts.id = po.snapshot_step_id AND spts.sc_id = po.sc_id
                            JOIN operations o ON o.id = spts.operation_id
                            WHERE po.piece_id = ANY(?)
                              AND po.status <> 'SUPERSEDED'
                              AND (spts.scoped_piece_id IS NULL OR spts.scoped_piece_id = po.piece_id)
                              AND po.status = 'PENDING'
                              AND (
                                  (CASE
                                      WHEN po.route_type IS NOT NULL THEN po.route_type
                                      WHEN po.vendor_mark_id IS NOT NULL OR po.vendor_dc_tracker_id IS NOT NULL THEN 'VENDOR'
                                      WHEN po.daily_priority_entry_id IS NOT NULL OR po.scheduled_operator_id IS NOT NULL THEN 'IN_HOUSE'
                                      ELSE o.kind
                                  END) = 'VENDOR'
                                  OR NOT EXISTS (
                                      SELECT 1
                                      FROM piece_operations prev_po
                                      JOIN sc_product_template_steps prev_spts
                                        ON prev_spts.id = prev_po.snapshot_step_id
                                       AND prev_spts.sc_id = prev_po.sc_id
                                      WHERE prev_po.piece_id = po.piece_id
                                        AND prev_spts.is_extra_process = FALSE
                                        AND (prev_spts.scoped_piece_id IS NULL OR prev_spts.scoped_piece_id = po.piece_id)
                                        AND prev_spts.step_order < spts.step_order
                                        AND prev_po.status NOT IN (
                                            'PASSED', 'CONCESSION_ACCEPTED', 'BYPASSED', 'CANCELLED',
                                            'SUPERSEDED', 'RESOLVED_BY_EXTRA', 'RESOLVED_BY_RETURN')
                                  )
                              )
                            ORDER BY po.piece_id ASC, spts.step_order ASC, po.id ASC
                            """);
                    ps.setArray(1, con.createArrayOf("uuid", pieceIds.toArray(UUID[]::new)));
                    return ps;
                },
                (rs, rowNum) -> new NextOperationCandidateRow(
                        MasterDataQuerySupport.readUuid(rs, "piece_id"),
                        MasterDataQuerySupport.readUuid(rs, "next_piece_operation_id"),
                        MasterDataQuerySupport.readUuid(rs, "next_snapshot_step_id"),
                        rs.getInt("next_step_order"),
                        rs.getString("next_operation_kind")));
    }

    @Override
    public List<UUID> findPiecesWithUnresolvedOperations(List<UUID> pieceIds, List<UUID> excludePieceOperationIds) {
        if (jdbcTemplate == null || pieceIds == null || pieceIds.isEmpty()) {
            return List.of();
        }
        UUID[] excludeArr = excludePieceOperationIds == null
                ? new UUID[0]
                : excludePieceOperationIds.toArray(UUID[]::new);
        return jdbcTemplate.query(
                con -> {
                    PreparedStatement ps = con.prepareStatement(
                            """
                            SELECT DISTINCT po.piece_id
                            FROM piece_operations po
                            WHERE po.piece_id = ANY(?)
                              AND NOT (po.id = ANY(?))
                              AND po.status NOT IN ('PASSED', 'CONCESSION_ACCEPTED', 'BYPASSED', 'CANCELLED', 'SUPERSEDED', 'RESOLVED_BY_EXTRA', 'RESOLVED_BY_RETURN')
                            """);
                    ps.setArray(1, con.createArrayOf("uuid", pieceIds.toArray(UUID[]::new)));
                    ps.setArray(2, con.createArrayOf("uuid", excludeArr));
                    return ps;
                },
                (rs, rowNum) -> MasterDataQuerySupport.readUuid(rs, "piece_id"));
    }

    @Override
    public int markPieceOperationsReady(List<UUID> pieceOperationIds) {
        if (jdbcTemplate == null || pieceOperationIds == null || pieceOperationIds.isEmpty()) {
            return 0;
        }
        return jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    """
                    UPDATE piece_operations
                    SET status = 'WAITING',
                        version = version + 1
                    WHERE id = ANY(?)
                      AND status = 'PENDING'
                    """);
            ps.setArray(1, con.createArrayOf("uuid", pieceOperationIds.toArray(UUID[]::new)));
            return ps;
        });
    }

    @Override
    public int updatePiecesStatus(List<QcPieceStatusUpdate> updates, Instant now) {
        if (jdbcTemplate == null || updates == null || updates.isEmpty()) {
            return 0;
        }
        int n = updates.size();
        UUID[] pieceIds = new UUID[n];
        String[] targetStatuses = new String[n];
        for (int i = 0; i < n; i++) {
            QcPieceStatusUpdate u = updates.get(i);
            pieceIds[i] = u.pieceId();
            targetStatuses[i] = u.targetStatus();
        }
        Timestamp nowTs = Timestamp.from(now);
        return jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    """
                    UPDATE pieces pc
                    SET status = u.target_status,
                        version = pc.version + 1,
                        updated_at = ?
                    FROM UNNEST(?::uuid[], ?::varchar[]) AS u(piece_id, target_status)
                    WHERE pc.id = ANY(?)
                      AND pc.id = u.piece_id
                    """);
            ps.setTimestamp(1, nowTs);
            ps.setArray(2, con.createArrayOf("uuid", pieceIds));
            ps.setArray(3, con.createArrayOf("varchar", targetStatuses));
            ps.setArray(4, con.createArrayOf("uuid", pieceIds));
            return ps;
        });
    }

    private static QcPieceOperationRow mapPieceOperationRow(ResultSet rs) throws SQLException {
        Timestamp qcStartedTs = rs.getTimestamp("qc_started_at");
        Timestamp qcDecidedTs = rs.getTimestamp("qc_decided_at");
        return new QcPieceOperationRow(
                MasterDataQuerySupport.readUuid(rs, "id"),
                MasterDataQuerySupport.readUuid(rs, "sc_id"),
                MasterDataQuerySupport.readUuid(rs, "piece_id"),
                MasterDataQuerySupport.readUuid(rs, "sc_product_id"),
                MasterDataQuerySupport.readUuid(rs, "snapshot_step_id"),
                rs.getInt("step_order"),
                rs.getString("serial_number"),
                rs.getString("status"),
                rs.getString("piece_status"),
                MasterDataQuerySupport.readUuid(rs, "qc_started_by"),
                rs.getString("qc_started_by_name"),
                qcStartedTs == null ? null : qcStartedTs.toInstant(),
                MasterDataQuerySupport.readUuid(rs, "qc_decided_by"),
                qcDecidedTs == null ? null : qcDecidedTs.toInstant(),
                rs.getLong("version"),
                MasterDataQuerySupport.readUuid(rs, "active_qc_inspection_id"),
                MasterDataQuerySupport.readUuid(rs, "vendor_dc_tracker_id"),
                rs.getString("vendor_dc_status"),
                rs.getString("previous_operation_status"),
                readUuidSet(rs, "operator_submitter_ids"),
                MasterDataQuerySupport.readUuid(rs, "vendor_mark_id"));
    }

    private static Set<UUID> readUuidSet(ResultSet rs, String column) throws SQLException {
        Array sqlArray = rs.getArray(column);
        if (sqlArray == null) {
            return Set.of();
        }
        Object raw = sqlArray.getArray();
        if (!(raw instanceof Object[] arr) || arr.length == 0) {
            return Set.of();
        }
        Set<UUID> result = new HashSet<>(arr.length);
        for (Object item : arr) {
            if (item instanceof UUID uuid) {
                result.add(uuid);
            } else if (item != null) {
                result.add(UUID.fromString(item.toString()));
            }
        }
        return Set.copyOf(result);
    }

    @Override
    public VendorFallbackCapacity checkUntrackedVendorFallbackCapacity(
            UUID scProductId, UUID snapshotStepId, List<UUID> excludePieceOpIds) {
        if (jdbcTemplate == null || excludePieceOpIds == null || excludePieceOpIds.isEmpty()) {
            return new VendorFallbackCapacity(Integer.MAX_VALUE, 0);
        }
        VendorFallbackCapacity result = jdbcTemplate.query(
                con -> {
                    PreparedStatement ps = con.prepareStatement(
                            """
                            SELECT
                                (SELECT COUNT(*)
                                 FROM piece_operations po
                                 JOIN pieces pc ON pc.id = po.piece_id AND pc.sc_id = po.sc_id
                                 WHERE pc.sc_product_id = ?
                                   AND po.snapshot_step_id = ?
                                   AND po.status = 'PENDING'
                                   AND po.vendor_dc_tracker_id IS NULL
                                   AND pc.status = 'IN_PRODUCTION'
                                   AND NOT (po.id = ANY(?))) AS remaining_eligible,
                                (SELECT COALESCE(SUM(vdt.quantity_sent - (
                                            SELECT COUNT(*)
                                            FROM piece_operations po2
                                            WHERE po2.vendor_dc_tracker_id = vdt.id
                                              AND po2.status <> 'SUPERSEDED'
                                        )), 0)
                                 FROM vendor_dc_trackers vdt
                                 WHERE vdt.sc_product_id = ?
                                   AND vdt.snapshot_step_id = ?
                                   AND vdt.status = ANY(?)) AS outstanding_count
                            """);
                    ps.setObject(1, scProductId);
                    ps.setObject(2, snapshotStepId);
                    ps.setArray(3, con.createArrayOf("uuid", excludePieceOpIds.toArray(UUID[]::new)));
                    ps.setObject(4, scProductId);
                    ps.setObject(5, snapshotStepId);
                    ps.setArray(6, con.createArrayOf("varchar", VendorDcStatus.openStateNames()));
                    return ps;
                },
                rs -> rs.next()
                        ? new VendorFallbackCapacity(rs.getInt("remaining_eligible"), rs.getInt("outstanding_count"))
                        : new VendorFallbackCapacity(0, 0));
        return result != null ? result : new VendorFallbackCapacity(0, 0);
    }

    @Override
    public java.util.Map<UUID, QcVendorDcInfo> findVendorDcInfoByTrackerIds(List<UUID> trackerIds) {
        if (jdbcTemplate == null || trackerIds == null || trackerIds.isEmpty()) {
            return java.util.Map.of();
        }
        java.util.Map<UUID, QcVendorDcInfo> map = new java.util.LinkedHashMap<>();
        jdbcTemplate.query(
                con -> {
                    PreparedStatement ps = con.prepareStatement(
                            """
                            SELECT vdt.id AS dc_id,
                                   vdt.dc_number,
                                   v.name AS vendor_name
                            FROM vendor_dc_trackers vdt
                            JOIN vendors v ON v.id = vdt.vendor_id
                            WHERE vdt.id = ANY(?)
                            """);
                    ps.setArray(1, con.createArrayOf("uuid", trackerIds.toArray(UUID[]::new)));
                    return ps;
                },
                rs -> {
                    UUID id = MasterDataQuerySupport.readUuid(rs, "dc_id");
                    map.put(id, new QcVendorDcInfo(id, rs.getString("dc_number"), rs.getString("vendor_name")));
                });
        return map;
    }
}
