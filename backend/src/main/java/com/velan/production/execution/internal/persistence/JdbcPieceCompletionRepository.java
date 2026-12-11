package com.velan.production.execution.internal.persistence;

import com.velan.production.execution.internal.application.PieceCompletionRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

@Repository
public class JdbcPieceCompletionRepository implements PieceCompletionRepository {

    private final JdbcTemplate jdbcTemplate;

    @Autowired
    public JdbcPieceCompletionRepository(ObjectProvider<JdbcTemplate> jdbcTemplateProvider) {
        this(jdbcTemplateProvider != null ? jdbcTemplateProvider.getIfAvailable() : null);
    }

    public JdbcPieceCompletionRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public Optional<PieceSnapshot> findAndLockPiece(UUID pieceId) {
        var rows = jdbcTemplate.query(
                """
                SELECT id, sc_id, status, version
                FROM pieces
                WHERE id = ?
                FOR UPDATE
                """,
                (rs, rowNum) -> new PieceSnapshot(
                        rs.getObject("id", UUID.class),
                        rs.getObject("sc_id", UUID.class),
                        rs.getString("status"),
                        rs.getLong("version")
                ),
                pieceId
        );
        return rows.stream().findFirst();
    }

    @Override
    public OperationSummary summarizeOperations(UUID pieceId) {
        return jdbcTemplate.queryForObject(
                """
                SELECT
                    COUNT(*) FILTER (WHERE status <> 'CANCELLED') AS total_required,
                    COUNT(*) FILTER (WHERE status IN ('PASSED', 'CONCESSION_ACCEPTED', 'BYPASSED')) AS accepted_terminal
                FROM piece_operations
                WHERE piece_id = ?
                """,
                (rs, rowNum) -> new OperationSummary(
                        rs.getLong("total_required"),
                        rs.getLong("accepted_terminal")
                ),
                pieceId
        );
    }

    @Override
    public boolean hasOpenQcExceptions(UUID pieceId) {
        Integer count = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM qc_exceptions
                WHERE piece_id = ?
                  AND status IN ('OPEN', 'DECIDED')
                """,
                Integer.class,
                pieceId
        );
        return count != null && count > 0;
    }

    @Override
    public boolean hasOpenVendorTrackers(UUID pieceId) {
        Integer count = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM vendor_dc_trackers v
                JOIN pieces p ON p.sc_product_id = v.sc_product_id
                WHERE p.id = ?
                  AND (
                      (v.source = 'MANUAL' AND v.status IN ('NOT_RECEIVED', 'OPEN', 'PARTIAL'))
                      OR (v.source = 'RM' AND (v.rm_return_status IS NULL OR v.rm_return_status <> 'RECEIVED'))
                  )
                """,
                Integer.class,
                pieceId
        );
        return count != null && count > 0;
    }

    @Override
    public boolean markPieceCompleted(UUID pieceId, long expectedVersion) {
        int updated = jdbcTemplate.update(
                """
                UPDATE pieces
                SET status = 'COMPLETED',
                    version = version + 1,
                    updated_at = NOW()
                WHERE id = ?
                  AND version = ?
                  AND status NOT IN ('COMPLETED', 'SCRAPPED', 'REJECTED', 'CANCELLED', 'AWAITING_REPLACEMENT_RELEASE')
                """,
                pieceId,
                expectedVersion
        );
        return updated == 1;
    }

    @Override
    public void recordCompletionEvent(UUID scId, UUID pieceId, String fromStatus, UUID actorId, String note) {
        jdbcTemplate.update(
                """
                INSERT INTO piece_events (
                    id, sc_id, piece_id, piece_operation_id, event_type,
                    from_status, to_status, actor_id, occurred_at, note
                ) VALUES (?, ?, ?, NULL, 'PIECE_COMPLETED', ?, 'COMPLETED', ?, NOW(), ?)
                """,
                UUID.randomUUID(),
                scId,
                pieceId,
                fromStatus,
                actorId,
                note
        );
    }
}
