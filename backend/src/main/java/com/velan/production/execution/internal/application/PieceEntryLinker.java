package com.velan.production.execution.internal.application;

import com.velan.production.shared.error.BusinessRuleException;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Single shared helper for linking piece_operations to daily_priority_entries.
 * Uses FOR UPDATE SKIP LOCKED to prevent concurrent claims across requests/tabs.
 */
@Component
public class PieceEntryLinker {

    private final NamedParameterJdbcTemplate jdbc;

    public PieceEntryLinker(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Links exactly {@code requiredQty} unlinked READY/PENDING pieces to {@code entryId}
     * and sets {@code daily_priority_entries.target_quantity} to the count actually linked.
     * Rejects if fewer pieces are available.
     */
    public int linkUnlinkedPieces(
            UUID entryId,
            UUID scId,
            UUID snapshotStepId,
            UUID operatorId,
            int requiredQty) {
        if (requiredQty <= 0) {
            throw new BusinessRuleException("targetQuantity must be greater than 0");
        }
        List<UUID> ids = jdbc.queryForList("""
                SELECT po.id
                FROM piece_operations po
                JOIN pieces p ON p.id = po.piece_id
                WHERE po.sc_id = :scId
                  AND po.snapshot_step_id = :snapshotStepId
                  AND po.daily_priority_entry_id IS NULL
                  AND po.vendor_mark_id IS NULL
                  AND po.status IN ('WAITING', 'READY', 'PENDING')
                  AND p.status IN ('IN_PRODUCTION', 'IN_PRODUCTION_REWORK', 'IN_PRODUCTION_EXTRA_PROCESS')
                ORDER BY po.id ASC
                LIMIT :limit
                FOR UPDATE OF po SKIP LOCKED
                """, new MapSqlParameterSource()
                .addValue("scId", scId)
                .addValue("snapshotStepId", snapshotStepId)
                .addValue("limit", requiredQty), UUID.class);

        if (ids.size() < requiredQty) {
            throw new BusinessRuleException(
                    "Only " + ids.size() + " unlinked piece(s) available for this step; requested " + requiredQty);
        }

        int updated = jdbc.update("""
                UPDATE piece_operations
                SET daily_priority_entry_id = :entryId,
                    scheduled_operator_id = :operatorId,
                    status = 'READY',
                    scheduled_at = COALESCE(scheduled_at, NOW()),
                    version = version + 1
                WHERE id IN (:ids)
                """, new MapSqlParameterSource()
                .addValue("entryId", entryId)
                .addValue("operatorId", operatorId)
                .addValue("ids", ids));

        jdbc.update("""
                UPDATE daily_priority_entries
                SET target_quantity = :qty, updated_at = NOW()
                WHERE id = :entryId
                """, new MapSqlParameterSource()
                .addValue("qty", updated)
                .addValue("entryId", entryId));
        return updated;
    }

    /**
     * Links explicit unfinished piece operations (READY, PENDING, OPENED, IN_PROGRESS)
     * to {@code entryId}. Completed/submitted pieces stay where they are.
     * Rejects if fewer unfinished pieces are available than requested.
     */
    public int linkSpecificUnfinishedPieces(
            UUID entryId,
            List<UUID> pieceOpIds,
            UUID operatorId,
            boolean requireUnlinked) {
        return linkSpecificUnfinishedPieces(entryId, pieceOpIds, operatorId, requireUnlinked, false);
    }

    public int linkSpecificUnfinishedPieces(
            UUID entryId,
            List<UUID> pieceOpIds,
            UUID operatorId,
            boolean requireUnlinked,
            boolean addToExistingTarget) {
        if (pieceOpIds == null || pieceOpIds.isEmpty()) {
            throw new BusinessRuleException("No piece operations specified to link");
        }
        String unlinkedClause = requireUnlinked
                ? "AND po.daily_priority_entry_id IS NULL AND po.vendor_mark_id IS NULL AND po.status IN ('WAITING', 'READY', 'PENDING') AND p.status IN ('IN_PRODUCTION', 'IN_PRODUCTION_REWORK', 'IN_PRODUCTION_EXTRA_PROCESS')"
                : "AND po.status IN ('WAITING', 'READY', 'PENDING', 'OPENED', 'IN_PROGRESS')";
        List<UUID> locked = jdbc.queryForList("""
                SELECT po.id
                FROM piece_operations po
                JOIN pieces p ON p.id = po.piece_id
                WHERE po.id IN (:ids)
                """ + unlinkedClause + """
                ORDER BY po.id ASC
                FOR UPDATE OF po SKIP LOCKED
                """, new MapSqlParameterSource("ids", pieceOpIds), UUID.class);

        if (locked.size() < pieceOpIds.size()) {
            throw new BusinessRuleException(
                    "Only " + locked.size() + " unfinished/available piece(s) could be locked; requested " + pieceOpIds.size());
        }

        int updated = jdbc.update("""
                UPDATE piece_operations
                SET daily_priority_entry_id = :entryId,
                    scheduled_operator_id = :operatorId,
                    status = CASE WHEN status IN ('WAITING', 'PENDING') THEN 'READY' ELSE status END,
                    scheduled_at = COALESCE(scheduled_at, NOW()),
                    version = version + 1
                WHERE id IN (:ids)
                """, new MapSqlParameterSource()
                .addValue("entryId", entryId)
                .addValue("operatorId", operatorId)
                .addValue("ids", locked));

        String updateTargetSql = addToExistingTarget
                ? """
                    UPDATE daily_priority_entries
                    SET target_quantity = COALESCE(target_quantity, 0) + :qty, updated_at = NOW()
                    WHERE id = :entryId
                    """
                : """
                    UPDATE daily_priority_entries
                    SET target_quantity = :qty, updated_at = NOW()
                    WHERE id = :entryId
                    """;
        jdbc.update(updateTargetSql, new MapSqlParameterSource()
                .addValue("qty", updated)
                .addValue("entryId", entryId));
        return updated;
    }

    /**
     * Carries over only unfinished pieces (READY, OPENED, IN_PROGRESS) from {@code sourceEntryId}
     * to {@code targetEntryId}. Keeps piece status and entered data intact, and leaves the source
     * entry's target_quantity unchanged.
     */
    public int carryOverUnfinishedFromSource(
            UUID sourceEntryId,
            UUID targetEntryId,
            UUID targetOperatorId) {
        List<UUID> movable = jdbc.queryForList("""
                SELECT po.id
                FROM piece_operations po
                JOIN pieces p ON p.id = po.piece_id
                WHERE po.daily_priority_entry_id = :sourceEntryId
                  AND po.status IN ('WAITING', 'PENDING', 'READY', 'OPENED', 'IN_PROGRESS')
                  AND p.status IN ('IN_PRODUCTION', 'IN_PRODUCTION_REWORK', 'IN_PRODUCTION_EXTRA_PROCESS')
                ORDER BY po.id ASC
                FOR UPDATE OF po SKIP LOCKED
                """, new MapSqlParameterSource("sourceEntryId", sourceEntryId), UUID.class);

        if (movable.isEmpty()) {
            return 0;
        }

        int updated = jdbc.update("""
                UPDATE piece_operations
                SET daily_priority_entry_id = :targetEntryId,
                    scheduled_operator_id = :targetOperatorId,
                    version = version + 1
                WHERE id IN (:ids)
                """, new MapSqlParameterSource()
                .addValue("targetEntryId", targetEntryId)
                .addValue("targetOperatorId", targetOperatorId)
                .addValue("ids", movable));

        jdbc.update("""
                UPDATE daily_priority_entries
                SET target_quantity = :qty, updated_at = NOW()
                WHERE id = :targetEntryId
                """, new MapSqlParameterSource()
                .addValue("qty", updated)
                .addValue("targetEntryId", targetEntryId));
        return updated;
    }
}
