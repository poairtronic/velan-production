package com.velan.production.integration.internal.infrastructure;

import com.velan.production.integration.internal.domain.RmEntityType;
import com.velan.production.integration.internal.domain.RmSyncCursor;
import com.velan.production.integration.internal.domain.RmSyncCursorRepository;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * JDBC implementation of {@link RmSyncCursorRepository} targeting {@code rm_sync_cursors}.
 */
@Repository
class JdbcRmSyncCursorRepository implements RmSyncCursorRepository {

    private final JdbcTemplate jdbcTemplate;

    JdbcRmSyncCursorRepository(ObjectProvider<JdbcTemplate> jdbcTemplateProvider) {
        this.jdbcTemplate = jdbcTemplateProvider.getIfAvailable();
    }

    @Override
    public Optional<RmSyncCursor> findByEntityType(RmEntityType entityType) {
        List<RmSyncCursor> rows = requireJdbc().query(
                "SELECT entity_type, last_cursor, last_success_at, baseline_completed_at, last_poll_full_snapshot "
                        + "FROM rm_sync_cursors WHERE entity_type = ?",
                (rs, rowNum) -> mapRow(rs),
                entityType.name());
        return rows.stream().findFirst();
    }

    @Override
    public List<RmSyncCursor> findAll() {
        return requireJdbc().query(
                "SELECT entity_type, last_cursor, last_success_at, baseline_completed_at, last_poll_full_snapshot "
                        + "FROM rm_sync_cursors ORDER BY entity_type",
                (rs, rowNum) -> mapRow(rs));
    }

    @Override
    public void upsertSuccess(
            RmEntityType entityType,
            Instant lastCursor,
            Instant lastSuccessAt,
            boolean fullSnapshot) {
        Timestamp cursorTs = lastCursor != null ? Timestamp.from(lastCursor) : null;
        Timestamp successTs = Timestamp.from(lastSuccessAt);
        requireJdbc().update("""
                INSERT INTO rm_sync_cursors (entity_type, last_cursor, last_success_at, last_poll_full_snapshot)
                VALUES (?, ?, ?, ?)
                ON CONFLICT (entity_type) DO UPDATE
                SET last_cursor = EXCLUDED.last_cursor,
                    last_success_at = EXCLUDED.last_success_at,
                    last_poll_full_snapshot = EXCLUDED.last_poll_full_snapshot
                """,
                entityType.name(),
                cursorTs,
                successTs,
                fullSnapshot);
    }

    @Override
    public void markBaselineCompletedIfPending(RmEntityType entityType, Instant completedAt) {
        requireJdbc().update(
                "UPDATE rm_sync_cursors SET baseline_completed_at = ? "
                        + "WHERE entity_type = ? AND baseline_completed_at IS NULL",
                Timestamp.from(completedAt),
                entityType.name());
    }

    private static RmSyncCursor mapRow(java.sql.ResultSet rs) throws java.sql.SQLException {
        Timestamp cursor = rs.getTimestamp("last_cursor");
        Timestamp success = rs.getTimestamp("last_success_at");
        Timestamp baseline = rs.getTimestamp("baseline_completed_at");
        boolean fullSnapshot = rs.getBoolean("last_poll_full_snapshot");
        return new RmSyncCursor(
                RmEntityType.valueOf(rs.getString("entity_type")),
                cursor != null ? cursor.toInstant() : null,
                success != null ? success.toInstant() : null,
                baseline != null ? baseline.toInstant() : null,
                fullSnapshot);
    }

    private JdbcTemplate requireJdbc() {
        if (jdbcTemplate == null) {
            throw new IllegalStateException("JdbcTemplate is not available");
        }
        return jdbcTemplate;
    }
}
