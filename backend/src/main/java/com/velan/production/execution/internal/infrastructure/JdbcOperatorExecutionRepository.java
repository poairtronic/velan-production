package com.velan.production.execution.internal.infrastructure;

import com.velan.production.execution.internal.domain.OperatorExecutionRepository;
import com.velan.production.shared.persistence.MasterDataQuerySupport;
import java.math.BigDecimal;
import java.sql.Array;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcOperatorExecutionRepository implements OperatorExecutionRepository {

    private final JdbcTemplate jdbcTemplate;

    public JdbcOperatorExecutionRepository(ObjectProvider<JdbcTemplate> jdbcTemplateProvider) {
        this.jdbcTemplate = jdbcTemplateProvider.getIfAvailable();
    }

    @Override
    public Optional<DailyPriorityEntryLockRow> lockDailyPriorityEntry(UUID entryId) {
        if (jdbcTemplate == null || entryId == null) {
            return Optional.empty();
        }
        // Canonical lock order: sc_products (FOR UPDATE OF sp) -> daily_priority_entries (FOR UPDATE OF dpe)
        List<DailyPriorityEntryLockRow> rows = jdbcTemplate.query(
                """
                SELECT dpe.id,
                       dpe.sc_id,
                       dpe.sc_product_id,
                       dpe.snapshot_step_id,
                       dpe.operation_id,
                       dpe.operator_id,
                       dpe.status,
                       dpe.target_quantity,
                       sh.status AS sc_status,
                       COALESCE(spm.status, 'NOT_ISSUED') AS material_status,
                       CASE
                           WHEN o.kind = 'QC' THEN 'QC'
                           WHEN EXISTS (
                               SELECT 1 FROM piece_operations po
                               WHERE po.daily_priority_entry_id = dpe.id
                                 AND po.route_type = 'VENDOR'
                           ) AND NOT EXISTS (
                               SELECT 1 FROM piece_operations po
                               WHERE po.daily_priority_entry_id = dpe.id
                                 AND (po.route_type IS DISTINCT FROM 'VENDOR')
                           ) THEN 'VENDOR'
                           ELSE 'IN_HOUSE'
                       END AS operation_kind,
                       (
                           SELECT om.machine_id
                           FROM operation_machines om
                           JOIN machines m ON m.id = om.machine_id
                           WHERE om.operation_id = dpe.operation_id
                             AND m.active = TRUE
                           ORDER BY m.code ASC, om.machine_id ASC
                           LIMIT 1
                       ) AS default_machine_id,
                       dpe.priority_date,
                       dpe.is_released
                FROM daily_priority_entries dpe
                JOIN sc_products sp ON sp.id = dpe.sc_product_id AND sp.sc_id = dpe.sc_id
                JOIN sc_headers sh ON sh.id = dpe.sc_id
                JOIN operations o ON o.id = dpe.operation_id
                LEFT JOIN sc_product_material spm ON spm.sc_product_id = dpe.sc_product_id
                WHERE dpe.id = ?
                FOR UPDATE OF sp, dpe
                """,
                (rs, rowNum) -> new DailyPriorityEntryLockRow(
                        MasterDataQuerySupport.readUuid(rs, "id"),
                        MasterDataQuerySupport.readUuid(rs, "sc_id"),
                        MasterDataQuerySupport.readUuid(rs, "sc_product_id"),
                        MasterDataQuerySupport.readUuid(rs, "snapshot_step_id"),
                        MasterDataQuerySupport.readUuid(rs, "operation_id"),
                        MasterDataQuerySupport.readUuid(rs, "operator_id"),
                        rs.getString("status"),
                        rs.getObject("target_quantity", Integer.class),
                        rs.getString("sc_status"),
                        rs.getString("material_status"),
                        rs.getString("operation_kind"),
                        MasterDataQuerySupport.readUuid(rs, "default_machine_id"),
                        rs.getDate("priority_date") != null ? rs.getDate("priority_date").toLocalDate() : null,
                        rs.getBoolean("is_released")),
                entryId);
        return rows.stream().findFirst();
    }

    @Override
    public List<PieceOperationExecutionRow> lockPieceOperationsForStart(List<UUID> pieceOperationIds) {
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
                                   pc.serial_number,
                                   po.status,
                                   pc.status AS piece_status,
                                   po.machine_id,
                                   po.started_at,
                                   po.started_by,
                                   po.version
                            FROM piece_operations po
                            JOIN pieces pc ON pc.id = po.piece_id AND pc.sc_id = po.sc_id
                            WHERE po.id = ANY(?)
                            ORDER BY po.id ASC
                            FOR UPDATE OF po
                            """);
                    Array sqlArray = con.createArrayOf("uuid", pieceOperationIds.toArray(UUID[]::new));
                    ps.setArray(1, sqlArray);
                    return ps;
                },
                (rs, rowNum) -> {
                    Timestamp startedTs = rs.getTimestamp("started_at");
                    return new PieceOperationExecutionRow(
                            MasterDataQuerySupport.readUuid(rs, "id"),
                            MasterDataQuerySupport.readUuid(rs, "sc_id"),
                            MasterDataQuerySupport.readUuid(rs, "piece_id"),
                            MasterDataQuerySupport.readUuid(rs, "sc_product_id"),
                            MasterDataQuerySupport.readUuid(rs, "snapshot_step_id"),
                            rs.getString("serial_number"),
                            rs.getString("status"),
                            rs.getString("piece_status"),
                            MasterDataQuerySupport.readUuid(rs, "machine_id"),
                            startedTs == null ? null : startedTs.toInstant(),
                            MasterDataQuerySupport.readUuid(rs, "started_by"),
                            rs.getLong("version"));
                });
    }

    @Override
    public long countStartedOrCompletedForStep(UUID scProductId, UUID snapshotStepId) {
        if (jdbcTemplate == null) {
            return 0L;
        }
        Long count = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM piece_operations po
                JOIN pieces pc ON pc.id = po.piece_id
                WHERE pc.sc_product_id = ?
                  AND po.snapshot_step_id = ?
                  AND po.status <> 'SUPERSEDED'
                  AND pc.status NOT IN ('REJECTED', 'CANCELLED')
                  AND po.status NOT IN ('PENDING', 'WAITING', 'READY', 'CANCELLED')
                """,
                Long.class,
                scProductId,
                snapshotStepId);
        return count == null ? 0L : count;
    }

    @Override
    public long countStartedOrCompletedForEntry(UUID entryId) {
        if (jdbcTemplate == null || entryId == null) {
            return 0L;
        }
        Long count = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM piece_operations po
                JOIN pieces pc ON pc.id = po.piece_id
                WHERE po.daily_priority_entry_id = ?
                  AND po.status <> 'SUPERSEDED'
                  AND pc.status NOT IN ('REJECTED', 'CANCELLED')
                  AND po.status NOT IN ('PENDING', 'WAITING', 'READY', 'CANCELLED')
                """,
                Long.class,
                entryId);
        return count == null ? 0L : count;
    }

    @Override
    public boolean isMachineAllowedForOperation(UUID operationId, UUID machineId) {
        if (jdbcTemplate == null) {
            return false;
        }
        Boolean exists = jdbcTemplate.queryForObject(
                """
                SELECT EXISTS(
                    SELECT 1
                    FROM operation_machines om
                    JOIN machines m ON m.id = om.machine_id
                    WHERE om.operation_id = ? AND om.machine_id = ? AND m.active = TRUE
                )
                """,
                Boolean.class,
                operationId,
                machineId);
        return Boolean.TRUE.equals(exists);
    }

    @Override
    public boolean operationHasMachines(UUID operationId) {
        if (jdbcTemplate == null) {
            return false;
        }
        Boolean exists = jdbcTemplate.queryForObject(
                """
                SELECT EXISTS(
                    SELECT 1
                    FROM operation_machines om
                    JOIN machines m ON m.id = om.machine_id
                    WHERE om.operation_id = ? AND m.active = TRUE
                )
                """,
                Boolean.class,
                operationId);
        return Boolean.TRUE.equals(exists);
    }

    @Override
    public int markPieceOperationsOpened(
            List<UUID> pieceOperationIds,
            UUID machineId,
            UUID actorId,
            Instant now) {
        if (jdbcTemplate == null || pieceOperationIds == null || pieceOperationIds.isEmpty()) {
            return 0;
        }
        Integer updated = jdbcTemplate.query(
                con -> {
                    PreparedStatement ps = con.prepareStatement(
                            """
                            WITH updated_ops AS (
                                UPDATE piece_operations
                                SET status = 'OPENED',
                                    machine_id = ?,
                                    started_at = ?,
                                    started_by = ?,
                                    version = version + 1
                                WHERE id = ANY(?)
                                  AND status = 'READY'
                                RETURNING piece_id, snapshot_step_id
                            ),
                            affected_steps AS (
                                SELECT DISTINCT pc.sc_product_id, uo.snapshot_step_id
                                FROM updated_ops uo
                                JOIN pieces pc ON pc.id = uo.piece_id
                            ),
                            bump_entry AS (
                                UPDATE daily_priority_entries dpe
                                SET version = dpe.version + 1
                                FROM affected_steps a
                                WHERE dpe.sc_product_id = a.sc_product_id
                                  AND dpe.snapshot_step_id = a.snapshot_step_id
                                  AND dpe.operator_id = ?
                                  AND dpe.status = 'ACTIVE'
                            )
                            SELECT COUNT(*) FROM updated_ops
                            """);
                    if (machineId != null) {
                        ps.setObject(1, machineId);
                    } else {
                        ps.setNull(1, Types.OTHER);
                    }
                    ps.setTimestamp(2, Timestamp.from(now));
                    ps.setObject(3, actorId);
                    ps.setArray(4, con.createArrayOf("uuid", pieceOperationIds.toArray(UUID[]::new)));
                    ps.setObject(5, actorId);
                    return ps;
                },
                rs -> rs.next() ? rs.getInt(1) : 0);
        return updated == null ? 0 : updated;
    }

    @Override
    public void insertPieceEvents(List<PieceOperationEventInsert> events) {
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
            PieceOperationEventInsert ev = events.get(i);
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
    public Optional<DailyPriorityEntryLockRow> findDailyPriorityEntry(UUID entryId) {
        if (jdbcTemplate == null || entryId == null) {
            return Optional.empty();
        }
        List<DailyPriorityEntryLockRow> rows = jdbcTemplate.query(
                """
                SELECT dpe.id,
                       dpe.sc_id,
                       dpe.sc_product_id,
                       dpe.snapshot_step_id,
                       dpe.operation_id,
                       dpe.operator_id,
                       dpe.status,
                       dpe.target_quantity,
                       sh.status AS sc_status,
                       COALESCE(spm.status, 'NOT_ISSUED') AS material_status,
                       CASE
                           WHEN o.kind = 'QC' THEN 'QC'
                           WHEN EXISTS (
                               SELECT 1 FROM piece_operations po
                               WHERE po.daily_priority_entry_id = dpe.id
                                 AND po.route_type = 'VENDOR'
                           ) AND NOT EXISTS (
                               SELECT 1 FROM piece_operations po
                               WHERE po.daily_priority_entry_id = dpe.id
                                 AND (po.route_type IS DISTINCT FROM 'VENDOR')
                           ) THEN 'VENDOR'
                           ELSE 'IN_HOUSE'
                       END AS operation_kind,
                       NULL::uuid AS default_machine_id,
                       dpe.priority_date,
                       dpe.is_released
                FROM daily_priority_entries dpe
                JOIN sc_headers sh ON sh.id = dpe.sc_id
                JOIN operations o ON o.id = dpe.operation_id
                LEFT JOIN sc_product_material spm ON spm.sc_product_id = dpe.sc_product_id
                WHERE dpe.id = ?
                """,
                (rs, rowNum) -> new DailyPriorityEntryLockRow(
                        MasterDataQuerySupport.readUuid(rs, "id"),
                        MasterDataQuerySupport.readUuid(rs, "sc_id"),
                        MasterDataQuerySupport.readUuid(rs, "sc_product_id"),
                        MasterDataQuerySupport.readUuid(rs, "snapshot_step_id"),
                        MasterDataQuerySupport.readUuid(rs, "operation_id"),
                        MasterDataQuerySupport.readUuid(rs, "operator_id"),
                        rs.getString("status"),
                        rs.getObject("target_quantity", Integer.class),
                        rs.getString("sc_status"),
                        rs.getString("material_status"),
                        rs.getString("operation_kind"),
                        MasterDataQuerySupport.readUuid(rs, "default_machine_id"),
                        rs.getDate("priority_date") != null ? rs.getDate("priority_date").toLocalDate() : null,
                        rs.getBoolean("is_released")),
                entryId);
        return rows.stream().findFirst();
    }

    @Override
    public List<PieceOperationExecutionRow> findOpenedPieceOperationsForEntry(
            UUID scProductId,
            UUID snapshotStepId) {
        if (jdbcTemplate == null || scProductId == null || snapshotStepId == null) {
            return List.of();
        }
        return jdbcTemplate.query(
                """
                SELECT po.id,
                       po.sc_id,
                       po.piece_id,
                       pc.sc_product_id,
                       po.snapshot_step_id,
                       pc.serial_number,
                       po.status,
                       pc.status AS piece_status,
                       po.machine_id,
                       po.started_at,
                       po.started_by,
                       po.version
                FROM piece_operations po
                JOIN pieces pc ON pc.id = po.piece_id AND pc.sc_id = po.sc_id
                WHERE pc.sc_product_id = ?
                  AND po.snapshot_step_id = ?
                  AND po.status = 'OPENED'
                ORDER BY pc.serial_number ASC, po.id ASC
                """,
                (rs, rowNum) -> {
                    Timestamp startedTs = rs.getTimestamp("started_at");
                    return new PieceOperationExecutionRow(
                            MasterDataQuerySupport.readUuid(rs, "id"),
                            MasterDataQuerySupport.readUuid(rs, "sc_id"),
                            MasterDataQuerySupport.readUuid(rs, "piece_id"),
                            MasterDataQuerySupport.readUuid(rs, "sc_product_id"),
                            MasterDataQuerySupport.readUuid(rs, "snapshot_step_id"),
                            rs.getString("serial_number"),
                            rs.getString("status"),
                            rs.getString("piece_status"),
                            MasterDataQuerySupport.readUuid(rs, "machine_id"),
                            startedTs == null ? null : startedTs.toInstant(),
                            MasterDataQuerySupport.readUuid(rs, "started_by"),
                            rs.getLong("version"));
                },
                scProductId,
                snapshotStepId);
    }

    @Override
    public List<PieceOperationExecutionRow> findOpenedPieceOperationsForDailyPriorityEntry(UUID entryId) {
        if (jdbcTemplate == null || entryId == null) {
            return List.of();
        }
        return jdbcTemplate.query(
                """
                SELECT po.id,
                       po.sc_id,
                       po.piece_id,
                       pc.sc_product_id,
                       po.snapshot_step_id,
                       pc.serial_number,
                       po.status,
                       pc.status AS piece_status,
                       po.machine_id,
                       po.started_at,
                       po.started_by,
                       po.version
                FROM piece_operations po
                JOIN pieces pc ON pc.id = po.piece_id AND pc.sc_id = po.sc_id
                WHERE po.daily_priority_entry_id = ?
                  AND po.status IN ('OPENED', 'IN_PROGRESS', 'QC_PENDING', 'QC_IN_PROGRESS', 'PASSED', 'FAILED', 'CONCESSION_ACCEPTED', 'BYPASSED')
                ORDER BY pc.serial_number ASC, po.id ASC
                """,
                (rs, rowNum) -> {
                    Timestamp startedTs = rs.getTimestamp("started_at");
                    return new PieceOperationExecutionRow(
                            MasterDataQuerySupport.readUuid(rs, "id"),
                            MasterDataQuerySupport.readUuid(rs, "sc_id"),
                            MasterDataQuerySupport.readUuid(rs, "piece_id"),
                            MasterDataQuerySupport.readUuid(rs, "sc_product_id"),
                            MasterDataQuerySupport.readUuid(rs, "snapshot_step_id"),
                            rs.getString("serial_number"),
                            rs.getString("status"),
                            rs.getString("piece_status"),
                            MasterDataQuerySupport.readUuid(rs, "machine_id"),
                            startedTs == null ? null : startedTs.toInstant(),
                            MasterDataQuerySupport.readUuid(rs, "started_by"),
                            rs.getLong("version"));
                },
                entryId);
    }

    @Override
    public List<OperatorValueRow> findOperatorValuesByPieceOperationIds(List<UUID> pieceOperationIds) {
        if (jdbcTemplate == null || pieceOperationIds == null || pieceOperationIds.isEmpty()) {
            return List.of();
        }
        return jdbcTemplate.query(
                con -> {
                    PreparedStatement ps = con.prepareStatement(
                            """
                            SELECT id,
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
                                   updated_by
                            FROM operator_values
                            WHERE piece_operation_id = ANY(?)
                            """);
                    ps.setArray(1, con.createArrayOf("uuid", pieceOperationIds.toArray(UUID[]::new)));
                    return ps;
                },
                (rs, rowNum) -> {
                    Timestamp updatedTs = rs.getTimestamp("updated_at");
                    return new OperatorValueRow(
                            MasterDataQuerySupport.readUuid(rs, "id"),
                            MasterDataQuerySupport.readUuid(rs, "piece_operation_id"),
                            MasterDataQuerySupport.readUuid(rs, "step_parameter_id"),
                            rs.getString("status"),
                            rs.getBigDecimal("val_numeric"),
                            rs.getObject("val_bool", Boolean.class),
                            rs.getString("val_text"),
                            rs.getString("val_option_code"),
                            rs.getString("val_option_label"),
                            MasterDataQuerySupport.readUuid(rs, "val_file_id"),
                            rs.getString("result"),
                            updatedTs == null ? null : updatedTs.toInstant(),
                            MasterDataQuerySupport.readUuid(rs, "updated_by"));
                });
    }

    @Override
    public List<PieceOperationGridRow> lockPieceOperationsForGrid(List<UUID> pieceOperationIds) {
        return queryPieceOperationsForGrid(pieceOperationIds, true);
    }

    @Override
    public List<PieceOperationGridRow> findPieceOperationsForGrid(List<UUID> pieceOperationIds) {
        return queryPieceOperationsForGrid(pieceOperationIds, false);
    }

    private List<PieceOperationGridRow> queryPieceOperationsForGrid(
            List<UUID> pieceOperationIds,
            boolean forUpdate) {
        if (jdbcTemplate == null || pieceOperationIds == null || pieceOperationIds.isEmpty()) {
            return List.of();
        }
        String sql = """
                SELECT po.id,
                       po.sc_id,
                       po.piece_id,
                       po.snapshot_step_id,
                       po.status,
                       po.version,
                       pc.sc_product_id,
                       po.submitted_at,
                       pc.serial_number,
                       po.daily_priority_entry_id
                FROM piece_operations po
                JOIN pieces pc ON pc.id = po.piece_id AND pc.sc_id = po.sc_id
                WHERE po.id = ANY(?)
                ORDER BY po.id ASC
                """ + (forUpdate ? "FOR UPDATE OF po" : "");
        return jdbcTemplate.query(
                con -> {
                    PreparedStatement ps = con.prepareStatement(sql);
                    ps.setArray(1, con.createArrayOf("uuid", pieceOperationIds.toArray(UUID[]::new)));
                    return ps;
                },
                (rs, rowNum) -> {
                    Timestamp submittedTs = rs.getTimestamp("submitted_at");
                    return new PieceOperationGridRow(
                            MasterDataQuerySupport.readUuid(rs, "id"),
                            MasterDataQuerySupport.readUuid(rs, "sc_id"),
                            MasterDataQuerySupport.readUuid(rs, "piece_id"),
                            MasterDataQuerySupport.readUuid(rs, "snapshot_step_id"),
                            rs.getString("status"),
                            rs.getLong("version"),
                            MasterDataQuerySupport.readUuid(rs, "sc_product_id"),
                            submittedTs == null ? null : submittedTs.toInstant(),
                            rs.getString("serial_number"),
                            MasterDataQuerySupport.readUuid(rs, "daily_priority_entry_id"));
                });
    }

    @Override
    public List<StepParameterSpecRow> findStepParameterSpecs(UUID snapshotStepId) {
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
                  AND NOT (p.kind = 'DYNAMIC' AND p.source_parameter_id IS NOT NULL)
                ORDER BY p.param_order ASC, p.id ASC
                """,
                (rs, rowNum) -> new StepParameterSpecRow(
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
    public void upsertDraftValues(List<DraftValueUpsert> values, UUID actorId, Instant now) {
        if (jdbcTemplate == null || values == null || values.isEmpty()) {
            return;
        }
        int n = values.size();
        UUID[] ids = new UUID[n];
        UUID[] scIds = new UUID[n];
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
            DraftValueUpsert v = values.get(i);
            ids[i] = v.id();
            scIds[i] = v.scId();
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
                    INSERT INTO operator_values (
                        id, sc_id, piece_id, piece_operation_id, snapshot_step_id, step_parameter_id,
                        status, val_numeric, val_bool, val_text, val_option_code, val_option_label,
                        val_file_id, judged_min, judged_max, judged_target, result, updated_by, updated_at
                    )
                    SELECT u.id, u.sc_id, u.piece_id, u.piece_operation_id, u.snapshot_step_id, u.step_parameter_id,
                           'DRAFT', u.val_numeric, u.val_bool, u.val_text, u.val_option_code, u.val_option_label,
                           u.val_file_id, u.judged_min, u.judged_max, u.judged_target, u.result, ?, ?
                    FROM UNNEST(
                        ?::uuid[], ?::uuid[], ?::uuid[], ?::uuid[], ?::uuid[], ?::uuid[],
                        ?::numeric[], ?::boolean[], ?::text[], ?::varchar[], ?::varchar[],
                        ?::uuid[], ?::numeric[], ?::numeric[], ?::numeric[], ?::varchar[]
                    ) AS u(
                        id, sc_id, piece_id, piece_operation_id, snapshot_step_id, step_parameter_id,
                        val_numeric, val_bool, val_text, val_option_code, val_option_label,
                        val_file_id, judged_min, judged_max, judged_target, result
                    )
                    ON CONFLICT (piece_operation_id, step_parameter_id) DO UPDATE SET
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
            ps.setArray(5, con.createArrayOf("uuid", pieceIds));
            ps.setArray(6, con.createArrayOf("uuid", opIds));
            ps.setArray(7, con.createArrayOf("uuid", stepIds));
            ps.setArray(8, con.createArrayOf("uuid", paramIds));
            ps.setArray(9, con.createArrayOf("numeric", valNumerics));
            ps.setArray(10, con.createArrayOf("boolean", valBools));
            ps.setArray(11, con.createArrayOf("text", valTexts));
            ps.setArray(12, con.createArrayOf("varchar", valOptionCodes));
            ps.setArray(13, con.createArrayOf("varchar", valOptionLabels));
            ps.setArray(14, con.createArrayOf("uuid", valFileIds));
            ps.setArray(15, con.createArrayOf("numeric", judgedMins));
            ps.setArray(16, con.createArrayOf("numeric", judgedMaxs));
            ps.setArray(17, con.createArrayOf("numeric", judgedTargets));
            ps.setArray(18, con.createArrayOf("varchar", results));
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
                      AND status = 'OPENED'
                    """);
            ps.setArray(1, con.createArrayOf("uuid", pieceOperationIds.toArray(UUID[]::new)));
            return ps;
        });
    }

    @Override
    public int deleteBlankOptionalDrafts(List<UUID> pieceOperationIds) {
        if (jdbcTemplate == null || pieceOperationIds == null || pieceOperationIds.isEmpty()) {
            return 0;
        }
        return jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    """
                    DELETE FROM operator_values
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
    public int markValuesSubmitted(List<SubmittedValueUpdate> updates, UUID actorId, Instant now) {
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
        for (int i = 0; i < n; i++) {
            SubmittedValueUpdate u = updates.get(i);
            opIds[i] = u.pieceOperationId();
            paramIds[i] = u.stepParameterId();
            judgedMins[i] = u.judgedMin();
            judgedMaxs[i] = u.judgedMax();
            judgedTargets[i] = u.judgedTarget();
            results[i] = u.result();
        }
        UUID[] distinctOpIds = updates.stream()
                .map(u -> u.pieceOperationId())
                .distinct()
                .toArray(UUID[]::new);
        Timestamp nowTs = Timestamp.from(now);
        return jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    """
                    UPDATE operator_values ov
                    SET status = 'SUBMITTED',
                        judged_min = u.judged_min,
                        judged_max = u.judged_max,
                        judged_target = u.judged_target,
                        result = u.result,
                        submitted_by = ?,
                        submitted_at = ?
                    FROM UNNEST(
                        ?::uuid[], ?::uuid[], ?::numeric[], ?::numeric[], ?::numeric[], ?::varchar[]
                    ) AS u(
                        piece_operation_id, step_parameter_id, judged_min, judged_max, judged_target, result
                    )
                    WHERE ov.piece_operation_id = ANY(?)
                      AND ov.piece_operation_id = u.piece_operation_id
                      AND ov.step_parameter_id = u.step_parameter_id
                      AND ov.status = 'DRAFT'
                    """);
            ps.setObject(1, actorId);
            ps.setTimestamp(2, nowTs);
            ps.setArray(3, con.createArrayOf("uuid", opIds));
            ps.setArray(4, con.createArrayOf("uuid", paramIds));
            ps.setArray(5, con.createArrayOf("numeric", judgedMins));
            ps.setArray(6, con.createArrayOf("numeric", judgedMaxs));
            ps.setArray(7, con.createArrayOf("numeric", judgedTargets));
            ps.setArray(8, con.createArrayOf("varchar", results));
            ps.setArray(9, con.createArrayOf("uuid", distinctOpIds));
            return ps;
        });
    }

    @Override
    public int markPieceOperationsSubmitted(List<UUID> pieceOperationIds, UUID actorId, Instant now) {
        if (jdbcTemplate == null || pieceOperationIds == null || pieceOperationIds.isEmpty()) {
            return 0;
        }
        Timestamp nowTs = Timestamp.from(now);
        return jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    """
                    UPDATE piece_operations
                    SET status = 'QC_PENDING',
                        submitted_at = ?,
                        submitted_by = ?,
                        version = version + 1
                    WHERE id = ANY(?)
                      AND status = 'OPENED'
                    """);
            ps.setTimestamp(1, nowTs);
            ps.setObject(2, actorId);
            ps.setArray(3, con.createArrayOf("uuid", pieceOperationIds.toArray(UUID[]::new)));
            return ps;
        });
    }

    @Override
    public boolean areAllPieceOperationsQcCompleted(UUID scProductId, UUID snapshotStepId) {
        if (jdbcTemplate == null || scProductId == null || snapshotStepId == null) {
            return false;
        }
        Boolean completed = jdbcTemplate.queryForObject(
                """
                SELECT EXISTS(
                    SELECT 1
                    FROM piece_operations po
                    JOIN pieces pc ON pc.id = po.piece_id AND pc.sc_id = po.sc_id
                    WHERE pc.sc_product_id = ?
                      AND po.snapshot_step_id = ?
                      AND po.status <> 'SUPERSEDED'
                      AND pc.status NOT IN ('REJECTED', 'CANCELLED')
                ) AND NOT EXISTS(
                    SELECT 1
                    FROM piece_operations po
                    JOIN pieces pc ON pc.id = po.piece_id AND pc.sc_id = po.sc_id
                    WHERE pc.sc_product_id = ?
                      AND po.snapshot_step_id = ?
                      AND po.status <> 'SUPERSEDED'
                      AND pc.status NOT IN ('REJECTED', 'CANCELLED')
                      AND po.status NOT IN ('PASSED', 'CONCESSION_ACCEPTED', 'BYPASSED', 'RESOLVED_BY_EXTRA', 'RESOLVED_BY_RETURN')
                )
                """,
                Boolean.class,
                scProductId,
                snapshotStepId,
                scProductId,
                snapshotStepId);
        return Boolean.TRUE.equals(completed);
    }

    @Override
    public int markDailyPriorityEntriesDone(
            UUID scProductId, UUID snapshotStepId, UUID actorId, Instant now) {
        if (jdbcTemplate == null || scProductId == null || snapshotStepId == null) {
            return 0;
        }
        return jdbcTemplate.update(
                """
                UPDATE daily_priority_entries
                SET status = 'DONE',
                    updated_by = ?,
                    version = version + 1
                WHERE sc_product_id = ?
                  AND snapshot_step_id = ?
                  AND status = 'ACTIVE'
                """,
                actorId,
                scProductId,
                snapshotStepId);
    }

    @Override
    public int markDailyPriorityEntriesDoneBatch(
            java.util.Collection<com.velan.production.execution.api.DailyPriorityEntryCompletionPort.ProductStepKey> pairs,
            UUID actorId,
            Instant now) {
        if (jdbcTemplate == null || pairs == null || pairs.isEmpty()) {
            return 0;
        }
        List<com.velan.production.execution.api.DailyPriorityEntryCompletionPort.ProductStepKey> distinct =
                pairs.stream().filter(p -> p != null && p.scProductId() != null && p.snapshotStepId() != null)
                        .distinct()
                        .toList();
        if (distinct.isEmpty()) {
            return 0;
        }
        UUID[] prodIds = distinct.stream().map(p -> p.scProductId()).toArray(UUID[]::new);
        UUID[] stepIds = distinct.stream().map(p -> p.snapshotStepId()).toArray(UUID[]::new);
        return jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    """
                    UPDATE daily_priority_entries d
                    SET status = 'DONE',
                        updated_by = ?,
                        version = d.version + 1
                    FROM unnest(?::uuid[], ?::uuid[]) AS p(sc_product_id, snapshot_step_id)
                    WHERE d.sc_product_id = p.sc_product_id
                      AND d.snapshot_step_id = p.snapshot_step_id
                      AND d.status = 'ACTIVE'
                      AND EXISTS (
                          SELECT 1
                          FROM piece_operations po
                          JOIN pieces pc ON pc.id = po.piece_id AND pc.sc_id = po.sc_id
                          WHERE pc.sc_product_id = p.sc_product_id
                            AND po.snapshot_step_id = p.snapshot_step_id
                            AND po.status <> 'SUPERSEDED'
                            AND pc.status NOT IN ('REJECTED', 'CANCELLED')
                      )
                      AND NOT EXISTS (
                          SELECT 1
                          FROM piece_operations po
                          JOIN pieces pc ON pc.id = po.piece_id AND pc.sc_id = po.sc_id
                          WHERE pc.sc_product_id = p.sc_product_id
                            AND po.snapshot_step_id = p.snapshot_step_id
                            AND po.status <> 'SUPERSEDED'
                            AND pc.status NOT IN ('REJECTED', 'CANCELLED')
                            AND po.status NOT IN ('PASSED', 'CONCESSION_ACCEPTED', 'BYPASSED', 'RESOLVED_BY_EXTRA', 'RESOLVED_BY_RETURN')
                      )
                    """);
            ps.setObject(1, actorId);
            ps.setArray(2, con.createArrayOf("uuid", prodIds));
            ps.setArray(3, con.createArrayOf("uuid", stepIds));
            return ps;
        });
    }
}
