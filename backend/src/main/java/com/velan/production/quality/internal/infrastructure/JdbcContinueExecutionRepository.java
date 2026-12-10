package com.velan.production.quality.internal.infrastructure;

import com.velan.production.quality.api.ExceptionExecutionCommand;
import com.velan.production.quality.api.ExceptionExecutionResult;
import com.velan.production.quality.api.domain.ExecutionType;
import com.velan.production.quality.api.domain.QcExceptionStatus;
import com.velan.production.quality.internal.domain.ContinueExecutionPort;
import com.velan.production.quality.internal.domain.QcExecutionRepository;
import com.velan.production.quality.internal.domain.QcExecutionRepository.NextOperationCandidateRow;
import com.velan.production.quality.internal.domain.QcExecutionRepository.QcPieceStatusUpdate;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.NotFoundException;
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
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Set-based repository for executing 1 to 150 {@code CONTINUE} (concession) dispositions
 * in a constant {@code <= 8} SQL statements, reusing {@link QcExecutionRepository} next-step
 * readiness and completion checks (no ECR outbox row).
 */
@Repository
public class JdbcContinueExecutionRepository implements ContinueExecutionPort {

    private static final int MIN_REASON_LENGTH_EXCLUSIVE = 10;

    private record LockedContinueRow(
            UUID exceptionId,
            UUID scId,
            UUID pieceId,
            UUID pieceOperationId,
            UUID scProductId,
            UUID snapshotStepId,
            String exceptionStatus,
            long exceptionVersion,
            String pieceStatus,
            String pieceOperationStatus,
            String scStatus,
            String disposition,
            String dispositionReason) {
    }

    private final ObjectProvider<JdbcTemplate> jdbcProvider;
    private final QcExecutionRepository qcExecutionRepository;

    public JdbcContinueExecutionRepository(
            ObjectProvider<JdbcTemplate> jdbcProvider,
            QcExecutionRepository qcExecutionRepository) {
        this.jdbcProvider = Objects.requireNonNull(jdbcProvider, "jdbcProvider must not be null");
        this.qcExecutionRepository = Objects.requireNonNull(
                qcExecutionRepository, "qcExecutionRepository must not be null");
    }

    @Override
    public List<ExceptionExecutionResult> executeContinueBulk(
            List<ExceptionExecutionCommand> commands,
            UUID actorId,
            Instant now) {
        return executeContinueBulkWithContext(commands, actorId, now).stream()
                .map(ContinueOutcome::result)
                .toList();
    }

    @Override
    public List<ContinueOutcome> executeContinueBulkWithContext(
            List<ExceptionExecutionCommand> commands,
            UUID actorId,
            Instant now) {
        if (commands == null || commands.isEmpty()) {
            return List.of();
        }
        Objects.requireNonNull(actorId, "actorId must not be null");
        Objects.requireNonNull(now, "now must not be null");

        JdbcTemplate jdbc = jdbcProvider.getIfAvailable();
        if (jdbc == null) {
            throw new IllegalStateException("JdbcTemplate is not available");
        }

        UUID[] exIds = commands.stream().map(ExceptionExecutionCommand::exceptionId).toArray(UUID[]::new);
        Timestamp nowTs = Timestamp.from(now);

        // SQL 1: Lock qc_exceptions, pieces, piece_operations, and sc_headers ordered by exception id
        List<LockedContinueRow> locked = jdbc.query(
                con -> {
                    PreparedStatement ps = con.prepareStatement("""
                            SELECT qe.id AS exception_id,
                                   qe.sc_id,
                                   qe.piece_id,
                                   qe.piece_operation_id,
                                   p.sc_product_id,
                                   po.snapshot_step_id,
                                   qe.status AS exception_status,
                                   qe.version AS exception_version,
                                   p.status AS piece_status,
                                   po.status AS piece_operation_status,
                                   sh.status AS sc_status,
                                   pd.disposition,
                                   pd.reason AS disposition_reason
                            FROM qc_exceptions qe
                            JOIN pieces p ON p.id = qe.piece_id AND p.sc_id = qe.sc_id
                            JOIN piece_operations po ON po.id = qe.piece_operation_id AND po.piece_id = qe.piece_id
                            JOIN sc_headers sh ON sh.id = qe.sc_id
                            LEFT JOIN LATERAL (
                                SELECT d.disposition, d.reason
                                FROM pm_dispositions d
                                WHERE d.qc_exception_id = qe.id
                                ORDER BY d.decided_at DESC, d.id DESC
                                LIMIT 1
                            ) pd ON TRUE
                            WHERE qe.id = ANY(?)
                            ORDER BY qe.id ASC
                            FOR UPDATE OF qe, p, po, sh
                            """);
                    ps.setArray(1, con.createArrayOf("uuid", exIds));
                    return ps;
                },
                (rs, rowNum) -> new LockedContinueRow(
                        rs.getObject("exception_id", UUID.class),
                        rs.getObject("sc_id", UUID.class),
                        rs.getObject("piece_id", UUID.class),
                        rs.getObject("piece_operation_id", UUID.class),
                        rs.getObject("sc_product_id", UUID.class),
                        rs.getObject("snapshot_step_id", UUID.class),
                        rs.getString("exception_status"),
                        rs.getLong("exception_version"),
                        rs.getString("piece_status"),
                        rs.getString("piece_operation_status"),
                        rs.getString("sc_status"),
                        rs.getString("disposition"),
                        rs.getString("disposition_reason")));

        Map<UUID, LockedContinueRow> byId = new LinkedHashMap<>(locked.size());
        for (LockedContinueRow row : locked) {
            byId.put(row.exceptionId(), row);
        }

        for (ExceptionExecutionCommand cmd : commands) {
            LockedContinueRow row = byId.get(cmd.exceptionId());
            if (row == null) {
                throw new NotFoundException("QC exception not found: " + cmd.exceptionId());
            }
            if (!"DECIDED".equals(row.exceptionStatus())) {
                throw new ConflictException(
                        "QC exception must be in DECIDED status, was " + row.exceptionStatus());
            }
            if (cmd.expectedVersion() != null && !cmd.expectedVersion().equals(row.exceptionVersion())) {
                throw new ConflictException(
                        "QC exception version mismatch: expected " + cmd.expectedVersion()
                                + " but was " + row.exceptionVersion());
            }
            if (!"ON_HOLD_QC_FAILED".equals(row.pieceStatus())) {
                throw new ConflictException(
                        "Piece must be in ON_HOLD_QC_FAILED status, was " + row.pieceStatus());
            }
            if (!"FAILED".equals(row.pieceOperationStatus())) {
                throw new ConflictException(
                        "Failed piece_operation must be in FAILED status, was " + row.pieceOperationStatus());
            }
            if (!"ACTIVE".equals(row.scStatus())) {
                throw new BusinessRuleException(
                        "CONTINUE execution requires Size Card status ACTIVE, was " + row.scStatus());
            }
            if (!"CONTINUE".equals(row.disposition())) {
                throw new BusinessRuleException(
                        "QC exception disposition must be CONTINUE, was " + row.disposition());
            }
            if (row.dispositionReason() == null || row.dispositionReason().trim().length() <= MIN_REASON_LENGTH_EXCLUSIVE) {
                throw new BusinessRuleException(
                        "Concession reason is required and must be over " + MIN_REASON_LENGTH_EXCLUSIVE + " characters");
            }
        }

        UUID[] failedOpIds = commands.stream()
                .map(c -> byId.get(c.exceptionId()).pieceOperationId())
                .toArray(UUID[]::new);

        // SQL 2: Transition failed piece_operations FAILED -> CONCESSION_ACCEPTED
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement("""
                    UPDATE piece_operations
                    SET status = 'CONCESSION_ACCEPTED',
                        version = version + 1
                    WHERE id = ANY(?)
                      AND status = 'FAILED'
                    """);
            ps.setArray(1, con.createArrayOf("uuid", failedOpIds));
            return ps;
        });

        // SQL 3: Find next PENDING operations using the 29.5 / QC resume query
        List<UUID> pieceIds = commands.stream()
                .map(c -> byId.get(c.exceptionId()).pieceId())
                .distinct()
                .toList();
        Map<UUID, NextOperationCandidateRow> nextByPieceId = new LinkedHashMap<>();
        for (NextOperationCandidateRow next : qcExecutionRepository.findNextPendingOperationsForPieces(pieceIds)) {
            nextByPieceId.putIfAbsent(next.pieceId(), next);
        }

        List<UUID> noNextPieceIds = new ArrayList<>();
        List<UUID> noNextOpIds = new ArrayList<>();
        for (ExceptionExecutionCommand cmd : commands) {
            LockedContinueRow row = byId.get(cmd.exceptionId());
            if (!nextByPieceId.containsKey(row.pieceId())) {
                noNextPieceIds.add(row.pieceId());
                noNextOpIds.add(row.pieceOperationId());
            }
        }

        // SQL 4 (conditional): Check unresolved operations for pieces with no next pending step
        Set<UUID> unresolvedPieceIds = noNextPieceIds.isEmpty()
                ? Set.of()
                : new LinkedHashSet<>(qcExecutionRepository.findPiecesWithUnresolvedOperations(noNextPieceIds, noNextOpIds));

        List<UUID> nextReadyOpIds = new ArrayList<>();
        List<QcPieceStatusUpdate> pieceUpdates = new ArrayList<>(commands.size());
        List<UUID> completedPieceEventScIds = new ArrayList<>();
        List<UUID> completedPieceEventPieceIds = new ArrayList<>();
        List<UUID> completedPieceEventOpIds = new ArrayList<>();

        for (ExceptionExecutionCommand cmd : commands) {
            LockedContinueRow row = byId.get(cmd.exceptionId());
            NextOperationCandidateRow next = nextByPieceId.get(row.pieceId());
            if (next != null) {
                pieceUpdates.add(new QcPieceStatusUpdate(row.pieceId(), "IN_PRODUCTION"));
                if ("IN_HOUSE".equals(next.nextOperationKind()) || "QC".equals(next.nextOperationKind())) {
                    nextReadyOpIds.add(next.nextPieceOperationId());
                }
            } else if (!unresolvedPieceIds.contains(row.pieceId())) {
                pieceUpdates.add(new QcPieceStatusUpdate(row.pieceId(), "COMPLETED"));
                completedPieceEventScIds.add(row.scId());
                completedPieceEventPieceIds.add(row.pieceId());
                completedPieceEventOpIds.add(row.pieceOperationId());
            } else {
                pieceUpdates.add(new QcPieceStatusUpdate(row.pieceId(), "IN_PRODUCTION"));
            }
        }

        // SQL 5 (conditional): Ready next IN_HOUSE/QC operations (VENDOR stays PENDING)
        if (!nextReadyOpIds.isEmpty()) {
            qcExecutionRepository.markPieceOperationsReady(nextReadyOpIds);
        }

        // SQL 6: Update pieces ON_HOLD_QC_FAILED -> IN_PRODUCTION or COMPLETED
        qcExecutionRepository.updatePiecesStatus(pieceUpdates, now);

        // SQL 7: Update qc_exceptions DECIDED -> RESOLVED with executed_at/executed_by
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement("""
                    UPDATE qc_exceptions
                    SET status = 'RESOLVED',
                        executed_at = ?,
                        executed_by = ?,
                        version = version + 1
                    WHERE id = ANY(?)
                      AND status = 'DECIDED'
                    """);
            ps.setTimestamp(1, nowTs);
            ps.setObject(2, actorId);
            ps.setArray(3, con.createArrayOf("uuid", exIds));
            return ps;
        });

        // SQL 8: Set-based INSERT piece_events (CONCESSION_ACCEPTED + optional PIECE_COMPLETED)
        UUID[] scIdArr = commands.stream().map(c -> byId.get(c.exceptionId()).scId()).toArray(UUID[]::new);
        UUID[] pieceIdArr = commands.stream().map(c -> byId.get(c.exceptionId()).pieceId()).toArray(UUID[]::new);
        String[] reasons = commands.stream().map(c -> byId.get(c.exceptionId()).dispositionReason()).toArray(String[]::new);

        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement("""
                    INSERT INTO piece_events (
                        id, sc_id, piece_id, piece_operation_id, event_type,
                        from_status, to_status, actor_id, occurred_at, note
                    )
                    SELECT gen_random_uuid(), u.sc_id, u.piece_id, u.op_id,
                           'CONCESSION_ACCEPTED', 'FAILED', 'CONCESSION_ACCEPTED',
                           ?::uuid, ?::timestamptz, u.note
                    FROM unnest(?::uuid[], ?::uuid[], ?::uuid[], ?::text[])
                         AS u(sc_id, piece_id, op_id, note)
                    UNION ALL
                    SELECT gen_random_uuid(), c.sc_id, c.piece_id, c.op_id,
                           'PIECE_COMPLETED', 'ON_HOLD_QC_FAILED', 'COMPLETED',
                           ?::uuid, ?::timestamptz, NULL
                    FROM unnest(?::uuid[], ?::uuid[], ?::uuid[])
                         AS c(sc_id, piece_id, op_id)
                    """);
            ps.setObject(1, actorId);
            ps.setTimestamp(2, nowTs);
            ps.setArray(3, con.createArrayOf("uuid", scIdArr));
            ps.setArray(4, con.createArrayOf("uuid", pieceIdArr));
            ps.setArray(5, con.createArrayOf("uuid", failedOpIds));
            ps.setArray(6, con.createArrayOf("text", reasons));
            ps.setObject(7, actorId);
            ps.setTimestamp(8, nowTs);
            ps.setArray(9, con.createArrayOf("uuid", completedPieceEventScIds.toArray(UUID[]::new)));
            ps.setArray(10, con.createArrayOf("uuid", completedPieceEventPieceIds.toArray(UUID[]::new)));
            ps.setArray(11, con.createArrayOf("uuid", completedPieceEventOpIds.toArray(UUID[]::new)));
            return ps;
        });

        List<ContinueOutcome> outcomes = new ArrayList<>(commands.size());
        for (ExceptionExecutionCommand cmd : commands) {
            LockedContinueRow row = byId.get(cmd.exceptionId());
            outcomes.add(new ContinueOutcome(
                    new ExceptionExecutionResult(
                            row.exceptionId(),
                            row.pieceId(),
                            ExecutionType.CONTINUE,
                            QcExceptionStatus.RESOLVED,
                            null,
                            null,
                            null,
                            null,
                            actorId,
                            now,
                            row.exceptionVersion() + 1),
                    row.scProductId(),
                    row.snapshotStepId()));
        }
        return List.copyOf(outcomes);
    }
}
