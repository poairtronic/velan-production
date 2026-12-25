package com.velan.production.quality.internal.infrastructure;

import com.velan.production.quality.api.ReleaseReplacementCommand;
import com.velan.production.quality.api.ReleaseReplacementResult;
import com.velan.production.quality.internal.domain.ReplacementReleasePort;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Set-based repository for releasing 1 to 150 replacement pieces in a constant 4 SQL statements.
 * Reuses the exact first-operation selection criteria of {@code JdbcMaterialGateRepository.readyFirstPendingOperations}.
 */
@Repository
public class JdbcReplacementReleaseRepository implements ReplacementReleasePort {

    private record LockedPieceRow(
            UUID id,
            UUID scId,
            String serialNumber,
            String status,
            boolean isReplacement,
            long version,
            String scStatus) {
    }

    private final ObjectProvider<JdbcTemplate> jdbcProvider;

    public JdbcReplacementReleaseRepository(ObjectProvider<JdbcTemplate> jdbcProvider) {
        this.jdbcProvider = Objects.requireNonNull(jdbcProvider, "jdbcProvider must not be null");
    }

    @Override
    public List<ReleaseReplacementResult> releaseBulk(
            ReleaseReplacementCommand command,
            UUID actorId,
            Instant now) {
        Objects.requireNonNull(command, "command must not be null");
        Objects.requireNonNull(actorId, "actorId must not be null");
        Objects.requireNonNull(now, "now must not be null");

        JdbcTemplate jdbc = jdbcProvider.getIfAvailable();
        if (jdbc == null) {
            throw new IllegalStateException("JdbcTemplate is not available");
        }

        UUID[] pieceIdArray = command.pieceIds().toArray(UUID[]::new);
        Timestamp nowTs = Timestamp.from(now);

        // SQL 1: Lock pieces and parent sc_headers in ascending piece id order
        List<LockedPieceRow> locked = jdbc.query(
                con -> {
                    PreparedStatement ps = con.prepareStatement("""
                            SELECT p.id,
                                   p.sc_id,
                                   p.serial_number,
                                   p.status,
                                   p.is_replacement,
                                   p.version,
                                   sh.status AS sc_status
                            FROM pieces p
                            JOIN sc_headers sh ON sh.id = p.sc_id
                            WHERE p.id = ANY(?)
                            ORDER BY p.id ASC
                            FOR UPDATE OF p, sh
                            """);
                    ps.setArray(1, con.createArrayOf("uuid", pieceIdArray));
                    return ps;
                },
                (rs, rowNum) -> new LockedPieceRow(
                        rs.getObject("id", UUID.class),
                        rs.getObject("sc_id", UUID.class),
                        rs.getString("serial_number"),
                        rs.getString("status"),
                        rs.getBoolean("is_replacement"),
                        rs.getLong("version"),
                        rs.getString("sc_status")));

        Map<UUID, LockedPieceRow> byId = new LinkedHashMap<>(locked.size());
        for (LockedPieceRow row : locked) {
            byId.put(row.id(), row);
        }

        List<UUID> invalidStateIds = new ArrayList<>();
        List<UUID> nonActiveScIds = new ArrayList<>();

        for (UUID requestedId : command.pieceIds()) {
            LockedPieceRow row = byId.get(requestedId);
            if (row == null || !row.isReplacement() || !"AWAITING_REPLACEMENT_RELEASE".equals(row.status())) {
                invalidStateIds.add(requestedId);
            } else if (!"ACTIVE".equals(row.scStatus())) {
                nonActiveScIds.add(requestedId);
            }
        }

        if (!invalidStateIds.isEmpty()) {
            throw new ConflictException(
                    "Pieces must exist, be replacements, and be in AWAITING_REPLACEMENT_RELEASE: " + invalidStateIds);
        }
        if (!nonActiveScIds.isEmpty()) {
            throw new BusinessRuleException(
                    "Replacement release requires Size Card status ACTIVE for pieceIds: " + nonActiveScIds);
        }

        // SQL 2: Transition pieces AWAITING_REPLACEMENT_RELEASE -> IN_PRODUCTION
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement("""
                    UPDATE pieces
                    SET status = 'IN_PRODUCTION',
                        version = version + 1,
                        updated_at = ?
                    WHERE id = ANY(?)
                      AND is_replacement = TRUE
                      AND status = 'AWAITING_REPLACEMENT_RELEASE'
                    """);
            ps.setTimestamp(1, nowTs);
            ps.setArray(2, con.createArrayOf("uuid", pieceIdArray));
            return ps;
        });

        // SQL 3: Ready first PENDING operation per piece (identical WHERE/ORDER BY to readyFirstPendingOperations)
        record ReadiedOp(UUID pieceOperationId, String operationName) {}
        Map<UUID, ReadiedOp> readiedOpByPiece = new LinkedHashMap<>();
        jdbc.query(
                con -> {
                    PreparedStatement ps = con.prepareStatement("""
                            WITH first_ops AS (
                                SELECT DISTINCT ON (po.piece_id) po.id, po.piece_id, po.attempt_no, o.name AS operation_name
                                FROM piece_operations po
                                JOIN sc_product_template_steps s ON s.id = po.snapshot_step_id
                                JOIN operations o ON o.id = s.operation_id
                                WHERE po.piece_id = ANY(?)
                                  AND po.status = 'PENDING'
                                  AND s.node_type IN ('OPERATION', 'QC')
                                  AND s.is_extra_process = FALSE
                                  AND (s.scoped_piece_id IS NULL OR s.scoped_piece_id = po.piece_id)
                                ORDER BY po.piece_id ASC, s.step_order ASC, po.attempt_no DESC
                            )
                            UPDATE piece_operations po
                            SET status = 'WAITING',
                                version = po.version + 1
                            FROM first_ops f
                            WHERE po.id = f.id
                              AND f.attempt_no = 1
                            RETURNING po.piece_id, po.id AS piece_operation_id, f.operation_name
                            """);
                    ps.setArray(1, con.createArrayOf("uuid", pieceIdArray));
                    return ps;
                },
                rs -> {
                    readiedOpByPiece.put(
                            rs.getObject("piece_id", UUID.class),
                            new ReadiedOp(
                                    rs.getObject("piece_operation_id", UUID.class),
                                    rs.getString("operation_name")));
                });

        if (readiedOpByPiece.size() != command.pieceIds().size()) {
            List<UUID> missingOpPieces = command.pieceIds().stream()
                    .filter(id -> !readiedOpByPiece.containsKey(id))
                    .toList();
            throw new ConflictException("Replacement pieces have no eligible PENDING first operation: " + missingOpPieces);
        }

        UUID[] opIds = command.pieceIds().stream()
                .map(id -> readiedOpByPiece.get(id).pieceOperationId())
                .toArray(UUID[]::new);

        // SQL 4: Set-based INSERT piece_events (REPLACEMENT_RELEASED)
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement("""
                    INSERT INTO piece_events (
                        id, sc_id, piece_id, piece_operation_id, event_type,
                        from_status, to_status, actor_id, occurred_at, note
                    )
                    SELECT gen_random_uuid(),
                           p.sc_id,
                           p.id,
                           u.op_id,
                           'REPLACEMENT_RELEASED',
                           'AWAITING_REPLACEMENT_RELEASE',
                           'IN_PRODUCTION',
                           ?,
                           ?,
                           ?
                    FROM unnest(?::uuid[], ?::uuid[]) AS u(piece_id, op_id)
                    JOIN pieces p ON p.id = u.piece_id
                    """);
            ps.setObject(1, actorId);
            ps.setTimestamp(2, nowTs);
            ps.setString(3, command.note());
            ps.setArray(4, con.createArrayOf("uuid", pieceIdArray));
            ps.setArray(5, con.createArrayOf("uuid", opIds));
            return ps;
        });

        List<ReleaseReplacementResult> results = new ArrayList<>(command.pieceIds().size());
        for (UUID pieceId : command.pieceIds()) {
            LockedPieceRow row = byId.get(pieceId);
            ReadiedOp readiedOp = readiedOpByPiece.get(pieceId);
            if (readiedOp == null) {
                throw new ConflictException("Replacement piece has no eligible PENDING first operation: " + pieceId);
            }
            results.add(new ReleaseReplacementResult(
                    row.id(),
                    row.scId(),
                    row.serialNumber(),
                    readiedOp.pieceOperationId(),
                    readiedOp.operationName(),
                    actorId,
                    now,
                    row.version() + 1));
        }
        return List.copyOf(results);
    }
}
