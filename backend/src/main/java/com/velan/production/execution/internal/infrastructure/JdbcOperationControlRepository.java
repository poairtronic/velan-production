package com.velan.production.execution.internal.infrastructure;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import com.velan.production.execution.internal.domain.operationcontrol.AddOperationCommand;
import com.velan.production.execution.internal.domain.operationcontrol.BypassCommand;
import com.velan.production.execution.internal.domain.operationcontrol.OperationControlRepository;
import com.velan.production.execution.internal.domain.operationcontrol.OperationControlResult;
import com.velan.production.execution.internal.domain.operationcontrol.OperationControlType;
import com.velan.production.execution.internal.domain.operationcontrol.OperationControlValidator;
import com.velan.production.execution.internal.domain.operationcontrol.ReopenCommand;
import com.velan.production.execution.internal.domain.operationcontrol.ResequenceCommand;
import com.velan.production.quality.api.PieceOperationProgressionPort;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ErrorCode;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.persistence.MasterDataQuerySupport;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcOperationControlRepository implements OperationControlRepository {

    private static final Set<String> BLOCKED_PIECE_STATUSES = Set.of(
            "COMPLETED",
            "SCRAPPED",
            "CANCELLED",
            "REJECTED",
            "AWAITING_REPLACEMENT_RELEASE",
            "ON_HOLD_QC_FAILED"
    );

    private static final Set<String> BYPASSABLE_OP_STATUSES = Set.of("PENDING", "READY");
    private static final Set<String> REOPENABLE_OP_STATUSES = Set.of("PASSED", "CONCESSION_ACCEPTED", "BYPASSED");

    private final JdbcTemplate jdbcTemplate;
    private final PieceOperationProgressionPort progressionPort;
    private final ObjectMapper objectMapper;

    public JdbcOperationControlRepository(
            JdbcTemplate jdbcTemplate,
            PieceOperationProgressionPort progressionPort,
            ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.progressionPort = Objects.requireNonNull(progressionPort, "progressionPort must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    @Override
    public OperationControlOutcome bypassWithContext(BypassCommand command, UUID actorId, Instant executedAt) {
        JdbcTemplate jdbc = requireJdbc();
        String trimmedReason = OperationControlValidator.requireValidReason(command.reason());

        // SQL 1: Lock pieces + sc_headers + target piece_operations
        List<LockedOperationRow> rows = command.pieceOperationIds() != null && !command.pieceOperationIds().isEmpty()
                ? lockByPieceOperationIds(jdbc, command.pieceOperationIds(), false)
                : lockByProductStep(jdbc, command.scProductId(), command.snapshotStepId(), false);

        validateTargetRowsFound(rows, command.pieceOperationIds());

        for (LockedOperationRow row : rows) {
            validateCommonGuards(row);
            if (row.extraProcess()) {
                throw new BusinessRuleException("Extra-process steps cannot be bypassed");
            }
            if (!"IN_HOUSE".equals(row.operationKind()) && !"VENDOR".equals(row.operationKind())) {
                throw new BusinessRuleException(
                        "Only IN_HOUSE or VENDOR operations can be bypassed (was " + row.operationKind() + ")");
            }
            if (!BYPASSABLE_OP_STATUSES.contains(row.opStatus())) {
                throw new ConflictException(
                        ErrorCode.ERR_CONFLICT,
                        "Operation " + row.pieceOperationId() + " must be PENDING or READY to bypass (was "
                                + row.opStatus() + ")");
            }
        }

        List<UUID> targetOpIds = rows.stream().map(LockedOperationRow::pieceOperationId).toList();
        List<UUID> readyBypassedPieceIds = new ArrayList<>();
        List<UUID> allPieceIds = new ArrayList<>(rows.size());
        Set<ProductStepContext> stepContexts = new LinkedHashSet<>();

        for (LockedOperationRow row : rows) {
            allPieceIds.add(row.pieceId());
            stepContexts.add(new ProductStepContext(row.scId(), row.scProductId(), row.snapshotStepId()));
            if ("READY".equals(row.opStatus())) {
                readyBypassedPieceIds.add(row.pieceId());
            }
        }

        // SQL 2: Transition target piece_operations -> BYPASSED
        int updated = jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    """
                    UPDATE piece_operations
                    SET status = 'BYPASSED',
                        completed_at = ?,
                        completed_by = ?,
                        version = version + 1
                    WHERE id = ANY(?)
                      AND status IN ('PENDING', 'READY')
                    """);
            ps.setTimestamp(1, Timestamp.from(executedAt));
            ps.setObject(2, actorId);
            ps.setArray(3, con.createArrayOf("uuid", targetOpIds.toArray(UUID[]::new)));
            return ps;
        });
        if (updated != targetOpIds.size()) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Concurrent modification while bypassing piece operations");
        }

        // SQL 3 & 4: If bypassed row was READY, ready next PENDING step (IN_HOUSE/QC -> READY, VENDOR stays PENDING)
        if (!readyBypassedPieceIds.isEmpty()) {
            List<PieceOperationProgressionPort.NextOperationCandidate> candidates =
                    progressionPort.findNextPendingOperationsForPieces(readyBypassedPieceIds);
            List<UUID> nextReadyOpIds = candidates.stream()
                    .filter(c -> !"VENDOR".equals(c.nextOperationKind()))
                    .map(PieceOperationProgressionPort.NextOperationCandidate::nextPieceOperationId)
                    .toList();
            if (!nextReadyOpIds.isEmpty()) {
                progressionPort.markPieceOperationsReady(nextReadyOpIds);
            }
        }

        // SQL 5: Check which pieces now have no unresolved operations
        List<UUID> piecesWithRemaining = progressionPort.findPiecesWithUnresolvedOperations(allPieceIds, List.of());
        Set<UUID> remainingSet = Set.copyOf(piecesWithRemaining);
        List<UUID> completedPieceIds = allPieceIds.stream()
                .filter(id -> !remainingSet.contains(id))
                .distinct()
                .toList();

        // SQL 6: Mark completed pieces COMPLETED
        if (!completedPieceIds.isEmpty()) {
            jdbc.update(con -> {
                PreparedStatement ps = con.prepareStatement(
                        """
                        UPDATE pieces
                        SET status = 'COMPLETED',
                            updated_at = ?
                        WHERE id = ANY(?)
                        """);
                ps.setTimestamp(1, Timestamp.from(executedAt));
                ps.setArray(2, con.createArrayOf("uuid", completedPieceIds.toArray(UUID[]::new)));
                return ps;
            });
        }

        // SQL 7: Set-based INSERT piece_events (OPERATION_BYPASSED + optional PIECE_COMPLETED)
        Set<UUID> completedSet = Set.copyOf(completedPieceIds);
        List<PieceEventRow> eventRows = new ArrayList<>(rows.size() + completedPieceIds.size());
        for (LockedOperationRow row : rows) {
            String note = toJson(Map.of(
                    "reason", trimmedReason,
                    "snapshotStepId", row.snapshotStepId().toString(),
                    "previousStatus", row.opStatus()));
            eventRows.add(new PieceEventRow(
                    UUID.randomUUID(),
                    row.scId(),
                    row.pieceId(),
                    row.pieceOperationId(),
                    "OPERATION_BYPASSED",
                    row.opStatus(),
                    "BYPASSED",
                    actorId,
                    executedAt,
                    note));
            if (completedSet.contains(row.pieceId())) {
                eventRows.add(new PieceEventRow(
                        UUID.randomUUID(),
                        row.scId(),
                        row.pieceId(),
                        null,
                        "PIECE_COMPLETED",
                        row.pieceStatus(),
                        "COMPLETED",
                        actorId,
                        executedAt,
                        toJson(Map.of("reason", trimmedReason, "trigger", "OPERATION_BYPASSED"))));
            }
        }
        insertPieceEventsSetBased(jdbc, eventRows);

        return new OperationControlOutcome(
                new OperationControlResult(
                        OperationControlType.BYPASS,
                        List.copyOf(allPieceIds),
                        List.copyOf(targetOpIds),
                        List.of(),
                        completedPieceIds),
                List.copyOf(stepContexts));
    }

    @Override
    public OperationControlOutcome reopenWithContext(ReopenCommand command, UUID actorId, Instant executedAt) {
        JdbcTemplate jdbc = requireJdbc();
        String trimmedReason = OperationControlValidator.requireValidReason(command.reason());

        // SQL 1: Lock pieces + sc_headers + target piece_operations + check latest resolved step
        List<LockedOperationRow> rows = command.pieceOperationIds() != null && !command.pieceOperationIds().isEmpty()
                ? lockByPieceOperationIds(jdbc, command.pieceOperationIds(), true)
                : lockByProductStep(jdbc, command.scProductId(), command.snapshotStepId(), true);

        validateTargetRowsFound(rows, command.pieceOperationIds());

        for (LockedOperationRow row : rows) {
            validateCommonGuards(row);
            if (row.extraProcess()) {
                throw new BusinessRuleException("Extra-process steps cannot be reopened");
            }
            if ("VENDOR".equals(row.operationKind())) {
                throw new BusinessRuleException("VENDOR operations cannot be reopened in v1");
            }
            if (!REOPENABLE_OP_STATUSES.contains(row.opStatus())) {
                throw new ConflictException(
                        ErrorCode.ERR_CONFLICT,
                        "Operation " + row.pieceOperationId()
                                + " must be PASSED, CONCESSION_ACCEPTED, or BYPASSED to reopen (was "
                                + row.opStatus() + ")");
            }
            if (row.hasLaterActiveOrResolved()) {
                throw new ConflictException(
                        ErrorCode.ERR_CONFLICT,
                        "Piece " + row.pieceId()
                                + " has a later operation in progress or resolved; use RETURN");
            }
        }

        List<UUID> oldOpIds = new ArrayList<>(rows.size());
        List<UUID> newOpIds = new ArrayList<>(rows.size());
        List<UUID> allPieceIds = new ArrayList<>(rows.size());
        List<UUID> newScIds = new ArrayList<>(rows.size());
        List<UUID> newStepIds = new ArrayList<>(rows.size());
        List<Integer> newAttemptNos = new ArrayList<>(rows.size());
        Set<ProductStepContext> stepContexts = new LinkedHashSet<>();

        for (LockedOperationRow row : rows) {
            oldOpIds.add(row.pieceOperationId());
            newOpIds.add(UUID.randomUUID());
            allPieceIds.add(row.pieceId());
            newScIds.add(row.scId());
            newStepIds.add(row.snapshotStepId());
            newAttemptNos.add(row.attemptNo() + 1);
            stepContexts.add(new ProductStepContext(row.scId(), row.scProductId(), row.snapshotStepId()));
        }

        // SQL 2: Mark old rows SUPERSEDED
        int superseded = jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    """
                    UPDATE piece_operations
                    SET status = 'SUPERSEDED',
                        version = version + 1
                    WHERE id = ANY(?)
                      AND status IN ('PASSED', 'CONCESSION_ACCEPTED', 'BYPASSED')
                    """);
            ps.setArray(1, con.createArrayOf("uuid", oldOpIds.toArray(UUID[]::new)));
            return ps;
        });
        if (superseded != oldOpIds.size()) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Concurrent modification while superseding reopened piece operations");
        }

        // SQL 3: Insert new READY rows with attempt_no + 1
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    """
                    INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status)
                    SELECT u.id, u.sc_id, u.piece_id, u.snapshot_step_id, u.attempt_no, 'READY'
                    FROM unnest(?::uuid[], ?::uuid[], ?::uuid[], ?::uuid[], ?::int[])
                        AS u(id, sc_id, piece_id, snapshot_step_id, attempt_no)
                    """);
            ps.setArray(1, con.createArrayOf("uuid", newOpIds.toArray(UUID[]::new)));
            ps.setArray(2, con.createArrayOf("uuid", newScIds.toArray(UUID[]::new)));
            ps.setArray(3, con.createArrayOf("uuid", allPieceIds.toArray(UUID[]::new)));
            ps.setArray(4, con.createArrayOf("uuid", newStepIds.toArray(UUID[]::new)));
            ps.setArray(5, con.createArrayOf("int4", newAttemptNos.toArray(Integer[]::new)));
            return ps;
        });

        // SQL 4: Revert any READY next step (excluding newly inserted rows and VENDOR steps) back to PENDING
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    """
                    UPDATE piece_operations next_po
                    SET status = 'PENDING',
                        version = next_po.version + 1
                    FROM sc_product_template_steps next_spts,
                         operations next_op
                    WHERE next_po.snapshot_step_id = next_spts.id
                      AND next_po.sc_id = next_spts.sc_id
                      AND next_op.id = next_spts.operation_id
                      AND next_po.piece_id = ANY(?)
                      AND next_po.status = 'READY'
                      AND next_op.kind <> 'VENDOR'
                      AND NOT (next_po.id = ANY(?))
                    """);
            ps.setArray(1, con.createArrayOf("uuid", allPieceIds.toArray(UUID[]::new)));
            ps.setArray(2, con.createArrayOf("uuid", newOpIds.toArray(UUID[]::new)));
            return ps;
        });

        // SQL 5: Set-based INSERT piece_events OPERATION_REOPENED
        List<PieceEventRow> eventRows = new ArrayList<>(rows.size());
        for (int i = 0; i < rows.size(); i++) {
            LockedOperationRow row = rows.get(i);
            UUID newOpId = newOpIds.get(i);
            String note = toJson(Map.of(
                    "reason", trimmedReason,
                    "oldPieceOperationId", row.pieceOperationId().toString(),
                    "newPieceOperationId", newOpId.toString(),
                    "previousStatus", row.opStatus()));
            eventRows.add(new PieceEventRow(
                    UUID.randomUUID(),
                    row.scId(),
                    row.pieceId(),
                    newOpId,
                    "OPERATION_REOPENED",
                    row.opStatus(),
                    "READY",
                    actorId,
                    executedAt,
                    note));
        }
        insertPieceEventsSetBased(jdbc, eventRows);

        return new OperationControlOutcome(
                new OperationControlResult(
                        OperationControlType.REOPEN,
                        List.copyOf(allPieceIds),
                        List.copyOf(newOpIds),
                        List.of(),
                        List.of()),
                List.copyOf(stepContexts));
    }

    @Override
    public OperationControlResult addOperation(AddOperationCommand command, UUID actorId, Instant executedAt) {
        throw new UnsupportedOperationException("OperationAdd will be implemented in Phase 33.4");
    }

    @Override
    public OperationControlResult resequence(ResequenceCommand command, UUID actorId, Instant executedAt) {
        throw new UnsupportedOperationException("OperationResequence will be implemented in Phase 33.4");
    }

    private List<LockedOperationRow> lockByPieceOperationIds(
            JdbcTemplate jdbc,
            List<UUID> pieceOpIds,
            boolean includeLaterCheck) {
        String laterSelect = includeLaterCheck
                ? """
                  , EXISTS (
                      SELECT 1
                      FROM piece_operations later_po
                      JOIN sc_product_template_steps later_spts
                        ON later_spts.id = later_po.snapshot_step_id AND later_spts.sc_id = later_po.sc_id
                      WHERE later_po.piece_id = po.piece_id
                        AND later_po.status <> 'SUPERSEDED'
                        AND later_spts.is_extra_process = FALSE
                        AND later_spts.step_order > spts.step_order
                        AND later_po.status NOT IN ('PENDING', 'READY', 'CANCELLED')
                  ) AS has_later_active_or_resolved
                  """
                : ", FALSE AS has_later_active_or_resolved";

        return jdbc.query(
                con -> {
                    PreparedStatement ps = con.prepareStatement(
                            """
                            SELECT po.id AS piece_operation_id,
                                   po.sc_id,
                                   po.piece_id,
                                   po.snapshot_step_id,
                                   po.attempt_no,
                                   po.status AS op_status,
                                   pc.sc_product_id,
                                   pc.status AS piece_status,
                                   sh.status AS sc_status,
                                   spts.step_order,
                                   spts.is_extra_process,
                                   op.kind AS operation_kind
                            """ + laterSelect + """
                            FROM piece_operations po
                            JOIN pieces pc ON pc.id = po.piece_id AND pc.sc_id = po.sc_id
                            JOIN sc_headers sh ON sh.id = po.sc_id
                            JOIN sc_product_template_steps spts ON spts.id = po.snapshot_step_id AND spts.sc_id = po.sc_id
                            JOIN operations op ON op.id = spts.operation_id
                            WHERE po.id = ANY(?)
                              AND po.status <> 'SUPERSEDED'
                              AND (spts.scoped_piece_id IS NULL OR spts.scoped_piece_id = po.piece_id)
                              AND NOT EXISTS (
                                  SELECT 1
                                  FROM piece_operations newer_po
                                  WHERE newer_po.piece_id = po.piece_id
                                    AND newer_po.snapshot_step_id = po.snapshot_step_id
                                    AND newer_po.status <> 'SUPERSEDED'
                                    AND newer_po.attempt_no > po.attempt_no
                              )
                            ORDER BY pc.id ASC, po.id ASC
                            FOR UPDATE OF pc, sh, po
                            """);
                    ps.setArray(1, con.createArrayOf("uuid", pieceOpIds.toArray(UUID[]::new)));
                    return ps;
                },
                (rs, rowNum) -> mapLockedRow(rs));
    }

    private List<LockedOperationRow> lockByProductStep(
            JdbcTemplate jdbc,
            UUID scProductId,
            UUID snapshotStepId,
            boolean includeLaterCheck) {
        String laterSelect = includeLaterCheck
                ? """
                  , EXISTS (
                      SELECT 1
                      FROM piece_operations later_po
                      JOIN sc_product_template_steps later_spts
                        ON later_spts.id = later_po.snapshot_step_id AND later_spts.sc_id = later_po.sc_id
                      WHERE later_po.piece_id = po.piece_id
                        AND later_po.status <> 'SUPERSEDED'
                        AND later_spts.is_extra_process = FALSE
                        AND later_spts.step_order > spts.step_order
                        AND later_po.status NOT IN ('PENDING', 'READY', 'CANCELLED')
                  ) AS has_later_active_or_resolved
                  """
                : ", FALSE AS has_later_active_or_resolved";

        List<LockedOperationRow> rows = jdbc.query(
                """
                SELECT po.id AS piece_operation_id,
                       po.sc_id,
                       po.piece_id,
                       po.snapshot_step_id,
                       po.attempt_no,
                       po.status AS op_status,
                       pc.sc_product_id,
                       pc.status AS piece_status,
                       sh.status AS sc_status,
                       spts.step_order,
                       spts.is_extra_process,
                       op.kind AS operation_kind
                """ + laterSelect + """
                FROM piece_operations po
                JOIN pieces pc ON pc.id = po.piece_id AND pc.sc_id = po.sc_id
                JOIN sc_headers sh ON sh.id = po.sc_id
                JOIN sc_product_template_steps spts ON spts.id = po.snapshot_step_id AND spts.sc_id = po.sc_id
                JOIN operations op ON op.id = spts.operation_id
                WHERE pc.sc_product_id = ?
                  AND po.snapshot_step_id = ?
                  AND po.status <> 'SUPERSEDED'
                  AND (spts.scoped_piece_id IS NULL OR spts.scoped_piece_id = po.piece_id)
                  AND pc.status NOT IN ('COMPLETED', 'SCRAPPED', 'CANCELLED', 'REJECTED')
                  AND NOT EXISTS (
                      SELECT 1
                      FROM piece_operations newer_po
                      WHERE newer_po.piece_id = po.piece_id
                        AND newer_po.snapshot_step_id = po.snapshot_step_id
                        AND newer_po.status <> 'SUPERSEDED'
                        AND newer_po.attempt_no > po.attempt_no
                  )
                ORDER BY pc.id ASC, po.id ASC
                FOR UPDATE OF pc, sh, po
                """,
                (rs, rowNum) -> mapLockedRow(rs),
                scProductId,
                snapshotStepId);

        if (rows.size() > OperationControlValidator.MAX_BULK_ITEMS) {
            throw new BusinessRuleException(
                    "Product-line operation control exceeds maximum bulk limit of "
                            + OperationControlValidator.MAX_BULK_ITEMS + " pieces");
        }
        return rows;
    }

    private static LockedOperationRow mapLockedRow(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new LockedOperationRow(
                MasterDataQuerySupport.readUuid(rs, "piece_operation_id"),
                MasterDataQuerySupport.readUuid(rs, "sc_id"),
                MasterDataQuerySupport.readUuid(rs, "piece_id"),
                MasterDataQuerySupport.readUuid(rs, "snapshot_step_id"),
                rs.getInt("attempt_no"),
                rs.getString("op_status"),
                MasterDataQuerySupport.readUuid(rs, "sc_product_id"),
                rs.getString("piece_status"),
                rs.getString("sc_status"),
                rs.getInt("step_order"),
                rs.getBoolean("is_extra_process"),
                rs.getString("operation_kind"),
                rs.getBoolean("has_later_active_or_resolved"));
    }

    private static void validateTargetRowsFound(List<LockedOperationRow> rows, List<UUID> requestedOpIds) {
        if (rows.isEmpty()) {
            throw new NotFoundException("No eligible piece operations found");
        }
        if (requestedOpIds != null && !requestedOpIds.isEmpty() && rows.size() != requestedOpIds.size()) {
            Map<UUID, LockedOperationRow> byId = new LinkedHashMap<>();
            for (LockedOperationRow row : rows) {
                byId.put(row.pieceOperationId(), row);
            }
            for (UUID id : requestedOpIds) {
                if (!byId.containsKey(id)) {
                    throw new NotFoundException("Piece operation not found or superseded: " + id);
                }
            }
        }
    }

    private static void validateCommonGuards(LockedOperationRow row) {
        if (!"ACTIVE".equals(row.scStatus())) {
            throw new BusinessRuleException("Size Card must be ACTIVE (was " + row.scStatus() + ")");
        }
        if (BLOCKED_PIECE_STATUSES.contains(row.pieceStatus())) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Piece " + row.pieceId() + " is in blocked status " + row.pieceStatus());
        }
    }

    private void insertPieceEventsSetBased(JdbcTemplate jdbc, List<PieceEventRow> events) {
        if (events.isEmpty()) {
            return;
        }
        UUID[] ids = new UUID[events.size()];
        UUID[] scIds = new UUID[events.size()];
        UUID[] pieceIds = new UUID[events.size()];
        UUID[] opIds = new UUID[events.size()];
        String[] eventTypes = new String[events.size()];
        String[] fromStatuses = new String[events.size()];
        String[] toStatuses = new String[events.size()];
        UUID[] actorIds = new UUID[events.size()];
        Timestamp[] occurredAts = new Timestamp[events.size()];
        String[] notes = new String[events.size()];

        for (int i = 0; i < events.size(); i++) {
            PieceEventRow e = events.get(i);
            ids[i] = e.id();
            scIds[i] = e.scId();
            pieceIds[i] = e.pieceId();
            opIds[i] = e.pieceOperationId();
            eventTypes[i] = e.eventType();
            fromStatuses[i] = e.fromStatus();
            toStatuses[i] = e.toStatus();
            actorIds[i] = e.actorId();
            occurredAts[i] = Timestamp.from(e.occurredAt());
            notes[i] = e.note();
        }

        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    """
                    INSERT INTO piece_events (
                        id, sc_id, piece_id, piece_operation_id,
                        event_type, from_status, to_status,
                        actor_id, occurred_at, note
                    )
                    SELECT u.id, u.sc_id, u.piece_id, u.piece_operation_id,
                           u.event_type, u.from_status, u.to_status,
                           u.actor_id, u.occurred_at, u.note
                    FROM unnest(
                        ?::uuid[], ?::uuid[], ?::uuid[], ?::uuid[],
                        ?::varchar[], ?::varchar[], ?::varchar[],
                        ?::uuid[], ?::timestamptz[], ?::text[]
                    ) AS u(
                        id, sc_id, piece_id, piece_operation_id,
                        event_type, from_status, to_status,
                        actor_id, occurred_at, note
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

    private String toJson(Map<String, Object> payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JacksonException e) {
            throw new IllegalStateException("Failed to serialize piece_events note", e);
        }
    }

    private JdbcTemplate requireJdbc() {
        if (jdbcTemplate == null) {
            throw new IllegalStateException("JdbcTemplate is required");
        }
        return jdbcTemplate;
    }

    private record LockedOperationRow(
            UUID pieceOperationId,
            UUID scId,
            UUID pieceId,
            UUID snapshotStepId,
            int attemptNo,
            String opStatus,
            UUID scProductId,
            String pieceStatus,
            String scStatus,
            int stepOrder,
            boolean extraProcess,
            String operationKind,
            boolean hasLaterActiveOrResolved
    ) {
    }

    private record PieceEventRow(
            UUID id,
            UUID scId,
            UUID pieceId,
            UUID pieceOperationId,
            String eventType,
            String fromStatus,
            String toStatus,
            UUID actorId,
            Instant occurredAt,
            String note
    ) {
    }
}
