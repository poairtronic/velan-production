package com.velan.production.integration.internal.infrastructure;

import com.velan.production.integration.internal.domain.RmEntityType;
import com.velan.production.integration.internal.domain.RmSyncHistoryRepository;
import com.velan.production.integration.internal.domain.RmSyncRun;
import com.velan.production.integration.internal.domain.RmSyncStatus;
import com.velan.production.integration.internal.domain.RmSyncTriggerType;
import com.velan.production.shared.persistence.PageQuery;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * JDBC implementation of {@link RmSyncHistoryRepository} targeting {@code rm_sync_history}.
 */
@Repository
class JdbcRmSyncHistoryRepository implements RmSyncHistoryRepository {

    private final JdbcTemplate jdbcTemplate;

    JdbcRmSyncHistoryRepository(ObjectProvider<JdbcTemplate> jdbcTemplateProvider) {
        this.jdbcTemplate = jdbcTemplateProvider.getIfAvailable();
    }

    @Override
    public void insertStarted(RmSyncRun run) {
        requireJdbc().update("""
                INSERT INTO rm_sync_history
                    (id, sync_type, started_at, finished_at, status, records_read, records_written,
                     error_message, sc_id, cursor_before, cursor_after, trigger_type, triggered_by, duration_ms)
                VALUES (?, ?, ?, NULL, ?, 0, 0, NULL, ?, ?, NULL, ?, ?, NULL)
                """,
                run.id(),
                run.syncType(),
                Timestamp.from(run.startedAt()),
                run.status().name(),
                run.scId(),
                run.cursorBefore() != null ? Timestamp.from(run.cursorBefore()) : null,
                run.triggerType().name(),
                run.triggeredBy());
    }

    @Override
    public void updateFinished(RmSyncRun run) {
        requireJdbc().update("""
                UPDATE rm_sync_history
                SET finished_at = ?,
                    status = ?,
                    records_read = ?,
                    records_written = ?,
                    error_message = ?,
                    cursor_after = ?,
                    duration_ms = ?
                WHERE id = ?
                """,
                run.finishedAt() != null ? Timestamp.from(run.finishedAt()) : null,
                run.status().name(),
                run.recordsRead(),
                run.recordsWritten(),
                run.errorMessage(),
                run.cursorAfter() != null ? Timestamp.from(run.cursorAfter()) : null,
                run.durationMs(),
                run.id());
    }

    @Override
    public Optional<RmSyncRun> findLatestRun() {
        List<RmSyncRun> rows = requireJdbc().query("""
                SELECT id, sync_type, started_at, finished_at, status, records_read, records_written,
                       error_message, sc_id, cursor_before, cursor_after, trigger_type, triggered_by, duration_ms
                FROM rm_sync_history
                ORDER BY started_at DESC
                LIMIT 1
                """,
                (rs, rowNum) -> mapRow(rs));
        return rows.stream().findFirst();
    }

    @Override
    public Map<RmEntityType, Integer> countConsecutiveFailuresByEntity() {
        Map<RmEntityType, Integer> counts = new EnumMap<>(RmEntityType.class);
        for (RmEntityType entityType : RmEntityType.values()) {
            String syncType = "RM_POLL_" + entityType.name();
            List<String> statuses = requireJdbc().queryForList(
                    "SELECT status FROM rm_sync_history WHERE sync_type = ? AND status IN ('SUCCESS', 'FAILED') "
                            + "ORDER BY started_at DESC LIMIT 20",
                    String.class,
                    syncType);
            int failures = 0;
            for (String s : statuses) {
                if ("FAILED".equals(s)) {
                    failures++;
                } else {
                    break;
                }
            }
            counts.put(entityType, failures);
        }
        return Map.copyOf(counts);
    }

    @Override
    public PageQuery.PageResult<RmSyncRun> findPage(
            RmEntityType entityType,
            RmSyncStatus status,
            RmSyncTriggerType triggerType,
            Instant from,
            Instant to,
            PageQuery pageQuery) {
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> params = new ArrayList<>();
        if (entityType != null) {
            where.append(" AND sync_type = ?");
            params.add("RM_POLL_" + entityType.name());
        }
        if (status != null) {
            where.append(" AND status = ?");
            params.add(status.name());
        }
        if (triggerType != null) {
            where.append(" AND trigger_type = ?");
            params.add(triggerType.name());
        }
        if (from != null) {
            where.append(" AND started_at >= ?");
            params.add(Timestamp.from(from));
        }
        if (to != null) {
            where.append(" AND started_at <= ?");
            params.add(Timestamp.from(to));
        }

        Long totalObj = requireJdbc().queryForObject(
                "SELECT COUNT(*) FROM rm_sync_history" + where,
                Long.class,
                params.toArray());
        long total = totalObj == null ? 0L : totalObj;

        List<Object> dataParams = new ArrayList<>(params);
        dataParams.add(pageQuery.size());
        dataParams.add((long) pageQuery.page() * pageQuery.size());

        List<RmSyncRun> items = requireJdbc().query("""
                SELECT id, sync_type, started_at, finished_at, status, records_read, records_written,
                       error_message, sc_id, cursor_before, cursor_after, trigger_type, triggered_by, duration_ms
                FROM rm_sync_history""" + where + " ORDER BY started_at DESC, id DESC LIMIT ? OFFSET ?",
                (rs, rowNum) -> mapRow(rs),
                dataParams.toArray());

        int totalPages = pageQuery.size() == 0 ? 0 : (int) Math.ceil((double) total / pageQuery.size());
        return new PageQuery.PageResult<>(items, pageQuery.page(), pageQuery.size(), total, totalPages);
    }

    private static RmSyncRun mapRow(ResultSet rs) throws SQLException {
        Timestamp started = rs.getTimestamp("started_at");
        Timestamp finished = rs.getTimestamp("finished_at");
        Timestamp cursorBefore = rs.getTimestamp("cursor_before");
        Timestamp cursorAfter = rs.getTimestamp("cursor_after");
        String scIdStr = rs.getString("sc_id");
        String triggeredByStr = rs.getString("triggered_by");
        long duration = rs.getLong("duration_ms");
        Long durationObj = rs.wasNull() ? null : duration;
        return new RmSyncRun(
                UUID.fromString(rs.getString("id")),
                rs.getString("sync_type"),
                started.toInstant(),
                finished != null ? finished.toInstant() : null,
                RmSyncStatus.valueOf(rs.getString("status")),
                rs.getInt("records_read"),
                rs.getInt("records_written"),
                rs.getString("error_message"),
                scIdStr != null ? UUID.fromString(scIdStr) : null,
                cursorBefore != null ? cursorBefore.toInstant() : null,
                cursorAfter != null ? cursorAfter.toInstant() : null,
                RmSyncTriggerType.valueOf(rs.getString("trigger_type")),
                triggeredByStr != null ? UUID.fromString(triggeredByStr) : null,
                durationObj);
    }

    private JdbcTemplate requireJdbc() {
        if (jdbcTemplate == null) {
            throw new IllegalStateException("JdbcTemplate is not available");
        }
        return jdbcTemplate;
    }
}
