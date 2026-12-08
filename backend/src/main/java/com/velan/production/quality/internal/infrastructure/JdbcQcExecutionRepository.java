package com.velan.production.quality.internal.infrastructure;

import com.velan.production.quality.internal.domain.QcExecutionRepository;
import com.velan.production.shared.persistence.MasterDataQuerySupport;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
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
                                   po.version
                            FROM piece_operations po
                            JOIN pieces pc ON pc.id = po.piece_id AND pc.sc_id = po.sc_id
                            JOIN sc_product_template_steps spts ON spts.id = po.snapshot_step_id AND spts.sc_id = po.sc_id
                            LEFT JOIN users qcu ON qcu.id = po.qc_started_by
                            WHERE po.id = ANY(?)
                            ORDER BY pc.id ASC, po.id ASC
                            FOR UPDATE OF pc, po
                            """);
                    ps.setArray(1, con.createArrayOf("uuid", pieceOperationIds.toArray(UUID[]::new)));
                    return ps;
                },
                (rs, rowNum) -> {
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
                            rs.getLong("version"));
                });
    }

    @Override
    public int markPieceOperationsQcInProgress(List<UUID> pieceOperationIds, UUID actorId, Instant now) {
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
                      AND status = 'QC_PENDING'
                    """);
            ps.setTimestamp(1, nowTs);
            ps.setObject(2, actorId);
            ps.setArray(3, con.createArrayOf("uuid", pieceOperationIds.toArray(UUID[]::new)));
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
        throw new UnsupportedOperationException("Implemented in Phase 26.4");
    }

    @Override
    public List<QcPieceOperationRow> lockPieceOperationsForQcGrid(List<UUID> pieceOperationIds) {
        throw new UnsupportedOperationException("Implemented in Phase 26.4");
    }

    @Override
    public List<QcPieceOperationRow> findPieceOperationsForQcGrid(List<UUID> pieceOperationIds) {
        throw new UnsupportedOperationException("Implemented in Phase 26.4");
    }

    @Override
    public List<QcStepParameterSpecRow> findStepParameterSpecs(UUID snapshotStepId) {
        throw new UnsupportedOperationException("Implemented in Phase 26.4");
    }

    @Override
    public List<OperatorSubmittedValueRow> findSubmittedOperatorValues(List<UUID> pieceOperationIds) {
        throw new UnsupportedOperationException("Implemented in Phase 26.4");
    }

    @Override
    public List<MeasurementValueRow> findMeasurementValuesByPieceOperationIds(List<UUID> pieceOperationIds) {
        throw new UnsupportedOperationException("Implemented in Phase 26.4");
    }

    @Override
    public void upsertDraftMeasurementValues(List<QcDraftValueUpsert> values, UUID actorId, Instant now) {
        throw new UnsupportedOperationException("Implemented in Phase 26.4");
    }

    @Override
    public int bumpPieceOperationVersions(List<UUID> pieceOperationIds) {
        throw new UnsupportedOperationException("Implemented in Phase 26.4");
    }

    @Override
    public int deleteBlankOptionalQcDrafts(List<UUID> pieceOperationIds) {
        throw new UnsupportedOperationException("Implemented in Phase 26.5");
    }

    @Override
    public int markMeasurementValuesSubmitted(List<QcSubmittedValueUpdate> updates, UUID actorId, Instant now) {
        throw new UnsupportedOperationException("Implemented in Phase 26.5");
    }

    @Override
    public int markPieceOperationsQcDecided(List<QcPieceOperationDecisionUpdate> updates, UUID actorId, Instant now) {
        throw new UnsupportedOperationException("Implemented in Phase 26.5");
    }

    @Override
    public int markQcInspectionsDecided(List<QcInspectionDecisionUpdate> updates, Instant now) {
        throw new UnsupportedOperationException("Implemented in Phase 26.5");
    }

    @Override
    public List<QcPieceLockRow> lockPiecesByIdOrder(List<UUID> pieceIds) {
        throw new UnsupportedOperationException("Implemented in Phase 26.5");
    }

    @Override
    public List<NextOperationCandidateRow> findNextPendingOperationsForPieces(List<UUID> pieceIds) {
        throw new UnsupportedOperationException("Implemented in Phase 26.5");
    }

    @Override
    public int markPieceOperationsReady(List<UUID> pieceOperationIds) {
        throw new UnsupportedOperationException("Implemented in Phase 26.5");
    }

    @Override
    public int updatePiecesStatus(List<QcPieceStatusUpdate> updates, Instant now) {
        throw new UnsupportedOperationException("Implemented in Phase 26.5");
    }
}
