package com.velan.production.integration.internal.infrastructure;

import com.velan.production.integration.api.StorageDeleteOutboxPort;
import java.sql.Array;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;

@Repository
public class JdbcStorageDeleteOutboxStore implements StorageDeleteOutboxPort {

    private static final String EVENT_TYPE = "STORAGE_DELETE";

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    public JdbcStorageDeleteOutboxStore(
            ObjectProvider<JdbcTemplate> jdbcTemplateProvider,
            ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplateProvider.getIfAvailable();
        this.objectMapper = objectMapper;
    }

    @Override
    public void enqueueStorageDeletes(UUID scId, List<StorageDeleteItem> items) {
        if (items == null || items.isEmpty()) {
            return;
        }
        jdbcTemplate.batchUpdate("""
                INSERT INTO outbox_events (id, aggregate_type, aggregate_id, event_type, payload, status, sc_id)
                VALUES (?, 'FILE', ?, 'STORAGE_DELETE', ?::jsonb, 'PENDING', ?)
                """,
                new BatchPreparedStatementSetter() {
                    @Override
                    public void setValues(PreparedStatement ps, int i) throws SQLException {
                        StorageDeleteItem item = items.get(i);
                        Map<String, Object> payload = new LinkedHashMap<>();
                        payload.put("file_id", item.fileId().toString());
                        payload.put("storage_key", item.storageKey());
                        ps.setObject(1, UUID.randomUUID());
                        ps.setString(2, item.fileId().toString());
                        ps.setString(3, objectMapper.writeValueAsString(payload));
                        ps.setObject(4, scId);
                    }

                    @Override
                    public int getBatchSize() {
                        return items.size();
                    }
                });
    }

    @Override
    public int recoverStaleInFlight(Instant staleBefore, Instant now, String reason) {
        return jdbcTemplate.update("""
                UPDATE outbox_events
                SET status = 'PENDING',
                    attempt_started_at = NULL,
                    next_retry_at = ?,
                    last_error = ?
                WHERE event_type = ?
                  AND status = 'IN_FLIGHT'
                  AND attempt_started_at < ?
                """,
                Timestamp.from(now),
                reason,
                EVENT_TYPE,
                Timestamp.from(staleBefore));
    }

    @Override
    public List<StorageDeleteOutboxEvent> claimBatch(int batchSize, Instant now) {
        return jdbcTemplate.query("""
                WITH claimed AS (
                    SELECT id
                    FROM outbox_events
                    WHERE event_type = ?
                      AND status IN ('PENDING', 'RETRY_SCHEDULED')
                      AND next_retry_at <= ?
                    ORDER BY next_retry_at ASC, created_at ASC
                    LIMIT ?
                    FOR UPDATE SKIP LOCKED
                )
                UPDATE outbox_events o
                SET status = 'IN_FLIGHT',
                    attempt_started_at = ?
                FROM claimed
                WHERE o.id = claimed.id
                RETURNING o.id, o.aggregate_id, o.payload::text AS payload_text, o.status,
                          o.attempts, o.next_retry_at, o.attempt_started_at, o.created_at,
                          o.sent_at, o.last_error, o.sc_id
                """,
                (rs, rowNum) -> mapRow(rs),
                EVENT_TYPE,
                Timestamp.from(now),
                batchSize,
                Timestamp.from(now));
    }

    @Override
    public void releaseUnprocessed(List<UUID> ids, Instant now) {
        if (ids == null || ids.isEmpty()) {
            return;
        }
        UUID[] idArray = ids.toArray(UUID[]::new);
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement("""
                    UPDATE outbox_events
                    SET status = 'PENDING',
                        attempt_started_at = NULL,
                        next_retry_at = ?
                    WHERE id = ANY(?)
                      AND event_type = ?
                      AND status = 'IN_FLIGHT'
                    """);
            ps.setTimestamp(1, Timestamp.from(now));
            Array arr = con.createArrayOf("uuid", idArray);
            ps.setArray(2, arr);
            ps.setString(3, EVENT_TYPE);
            return ps;
        });
    }

    @Override
    public void markPublished(UUID id, Instant sentAt) {
        jdbcTemplate.update("""
                UPDATE outbox_events
                SET status = 'PUBLISHED',
                    sent_at = ?,
                    attempt_started_at = NULL,
                    last_error = NULL
                WHERE id = ?
                  AND event_type = ?
                """,
                Timestamp.from(sentAt),
                id,
                EVENT_TYPE);
    }

    @Override
    public void scheduleRetry(UUID id, int newAttempts, Instant nextRetryAt, String error) {
        jdbcTemplate.update("""
                UPDATE outbox_events
                SET status = 'RETRY_SCHEDULED',
                    attempts = ?,
                    next_retry_at = ?,
                    attempt_started_at = NULL,
                    last_error = ?
                WHERE id = ?
                  AND event_type = ?
                """,
                newAttempts,
                Timestamp.from(nextRetryAt),
                error,
                id,
                EVENT_TYPE);
    }

    @Override
    public void markDeadLetter(UUID id, int newAttempts, String error) {
        jdbcTemplate.update("""
                UPDATE outbox_events
                SET status = 'DEAD_LETTER',
                    attempts = ?,
                    attempt_started_at = NULL,
                    last_error = ?
                WHERE id = ?
                  AND event_type = ?
                """,
                newAttempts,
                error,
                id,
                EVENT_TYPE);
    }

    @Override
    public Map<String, Long> countByStatus() {
        Map<String, Long> counts = new LinkedHashMap<>();
        jdbcTemplate.query("""
                SELECT status, COUNT(*) AS cnt
                FROM outbox_events
                WHERE event_type = ?
                GROUP BY status
                """,
                rs -> {
                    counts.put(rs.getString("status"), rs.getLong("cnt"));
                },
                EVENT_TYPE);
        return counts;
    }

    @Override
    public Optional<Instant> findOldestPendingCreatedAt() {
        Timestamp ts = jdbcTemplate.queryForObject("""
                SELECT MIN(created_at)
                FROM outbox_events
                WHERE event_type = ?
                  AND status IN ('PENDING', 'RETRY_SCHEDULED')
                """,
                Timestamp.class,
                EVENT_TYPE);
        return Optional.ofNullable(ts).map(t -> t.toInstant());
    }

    @Override
    public List<StorageDeleteOutboxEvent> listDeadLetters(int offset, int limit) {
        return jdbcTemplate.query("""
                SELECT id, aggregate_id, payload::text AS payload_text, status,
                       attempts, next_retry_at, attempt_started_at, created_at,
                       sent_at, last_error, sc_id
                FROM outbox_events
                WHERE event_type = ?
                  AND status = 'DEAD_LETTER'
                ORDER BY created_at DESC, id DESC
                LIMIT ? OFFSET ?
                """,
                (rs, rowNum) -> mapRow(rs),
                EVENT_TYPE,
                limit,
                offset);
    }

    @Override
    public long countDeadLetters() {
        Long cnt = jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM outbox_events
                WHERE event_type = ?
                  AND status = 'DEAD_LETTER'
                """,
                Long.class,
                EVENT_TYPE);
        return cnt != null ? cnt : 0L;
    }

    @Override
    public Optional<StorageDeleteOutboxEvent> findById(UUID id) {
        return jdbcTemplate.query("""
                SELECT id, aggregate_id, payload::text AS payload_text, status,
                       attempts, next_retry_at, attempt_started_at, created_at,
                       sent_at, last_error, sc_id
                FROM outbox_events
                WHERE id = ?
                  AND event_type = ?
                """,
                (rs, rowNum) -> mapRow(rs),
                id,
                EVENT_TYPE).stream().findFirst();
    }

    @Override
    public void resetDeadLetterForRetry(UUID id, Instant now) {
        jdbcTemplate.update("""
                UPDATE outbox_events
                SET status = 'PENDING',
                    attempts = 0,
                    next_retry_at = ?,
                    attempt_started_at = NULL,
                    last_error = NULL
                WHERE id = ?
                  AND event_type = ?
                  AND status = 'DEAD_LETTER'
                """,
                Timestamp.from(now),
                id,
                EVENT_TYPE);
    }

    private static StorageDeleteOutboxEvent mapRow(ResultSet rs) throws SQLException {
        Timestamp nextRetryTs = rs.getTimestamp("next_retry_at");
        Timestamp attemptStartedTs = rs.getTimestamp("attempt_started_at");
        Timestamp createdTs = rs.getTimestamp("created_at");
        Timestamp sentTs = rs.getTimestamp("sent_at");
        return new StorageDeleteOutboxEvent(
                rs.getObject("id", UUID.class),
                rs.getString("aggregate_id"),
                rs.getString("payload_text"),
                rs.getString("status"),
                rs.getInt("attempts"),
                nextRetryTs != null ? nextRetryTs.toInstant() : null,
                attemptStartedTs != null ? attemptStartedTs.toInstant() : null,
                createdTs != null ? createdTs.toInstant() : null,
                sentTs != null ? sentTs.toInstant() : null,
                rs.getString("last_error"),
                rs.getObject("sc_id", UUID.class));
    }
}
