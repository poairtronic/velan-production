package com.velan.production.notification.internal.infrastructure;

import com.velan.production.notification.api.EmailOutboxStorePort;
import com.velan.production.notification.api.domain.EmailOutboxStatus;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Repository
public class JdbcEmailOutboxStore implements EmailOutboxStorePort {

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcEmailOutboxStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Autowired
    public JdbcEmailOutboxStore(ObjectProvider<NamedParameterJdbcTemplate> jdbcProvider) {
        this(jdbcProvider != null ? jdbcProvider.getIfAvailable() : null);
    }

    @Override
    public int recoverStaleInFlight(Instant staleBefore, String errorMessage, Instant now) {
        return jdbc.update("""
                UPDATE email_outbox
                SET status = 'AMBIGUOUS',
                    last_error = :errorMessage,
                    updated_at = :now
                WHERE status = 'IN_FLIGHT'
                  AND updated_at < :staleBefore
                """, new MapSqlParameterSource()
                .addValue("staleBefore", Timestamp.from(staleBefore))
                .addValue("errorMessage", errorMessage)
                .addValue("now", Timestamp.from(now)));
    }

    @Override
    public List<EmailOutboxRow> claimBatch(int batchSize, Instant now) {
        return jdbc.query("""
                WITH claimed AS (
                    SELECT id
                    FROM email_outbox
                    WHERE status IN ('PENDING', 'RETRYABLE_FAILURE')
                      AND next_attempt_at <= :now
                    ORDER BY next_attempt_at ASC, created_at ASC
                    LIMIT :batchSize
                    FOR UPDATE SKIP LOCKED
                )
                UPDATE email_outbox e
                SET status = 'IN_FLIGHT',
                    attempts = e.attempts + 1,
                    updated_at = :now
                FROM claimed
                WHERE e.id = claimed.id
                RETURNING e.id, e.notification_id, e.recipient_user_id, e.to_email, e.subject, e.body,
                          e.status, e.attempts, e.next_attempt_at, e.last_error, e.sent_at, e.created_at, e.updated_at
                """, new MapSqlParameterSource()
                .addValue("batchSize", batchSize)
                .addValue("now", Timestamp.from(now)),
                (rs, i) -> new EmailOutboxRow(
                        rs.getObject("id", UUID.class),
                        rs.getObject("notification_id", UUID.class),
                        rs.getObject("recipient_user_id", UUID.class),
                        rs.getString("to_email"),
                        rs.getString("subject"),
                        rs.getString("body"),
                        EmailOutboxStatus.valueOf(rs.getString("status")),
                        rs.getInt("attempts"),
                        rs.getTimestamp("next_attempt_at").toInstant(),
                        rs.getString("last_error"),
                        rs.getTimestamp("sent_at") != null ? rs.getTimestamp("sent_at").toInstant() : null,
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("updated_at").toInstant()
                ));
    }

    @Override
    public void markSent(UUID id, Instant sentAt) {
        jdbc.update("""
                UPDATE email_outbox
                SET status = 'SENT',
                    sent_at = :sentAt,
                    last_error = NULL,
                    updated_at = :sentAt
                WHERE id = :id
                """, new MapSqlParameterSource()
                .addValue("id", id)
                .addValue("sentAt", Timestamp.from(sentAt)));
    }

    @Override
    public void scheduleRetry(UUID id, int attempts, Instant nextAttemptAt, String errorMessage, Instant now) {
        jdbc.update("""
                UPDATE email_outbox
                SET status = 'RETRYABLE_FAILURE',
                    attempts = :attempts,
                    next_attempt_at = :nextAttemptAt,
                    last_error = :errorMessage,
                    updated_at = :now
                WHERE id = :id
                """, new MapSqlParameterSource()
                .addValue("id", id)
                .addValue("attempts", attempts)
                .addValue("nextAttemptAt", Timestamp.from(nextAttemptAt))
                .addValue("errorMessage", errorMessage)
                .addValue("now", Timestamp.from(now)));
    }

    @Override
    public void markDeadLetter(UUID id, int attempts, String errorMessage, Instant now) {
        jdbc.update("""
                UPDATE email_outbox
                SET status = 'DEAD_LETTER',
                    attempts = :attempts,
                    last_error = :errorMessage,
                    updated_at = :now
                WHERE id = :id
                """, new MapSqlParameterSource()
                .addValue("id", id)
                .addValue("attempts", attempts)
                .addValue("errorMessage", errorMessage)
                .addValue("now", Timestamp.from(now)));
    }

    @Override
    public void markAmbiguous(UUID id, int attempts, String errorMessage, Instant now) {
        jdbc.update("""
                UPDATE email_outbox
                SET status = 'AMBIGUOUS',
                    attempts = :attempts,
                    last_error = :errorMessage,
                    updated_at = :now
                WHERE id = :id
                """, new MapSqlParameterSource()
                .addValue("id", id)
                .addValue("attempts", attempts)
                .addValue("errorMessage", errorMessage)
                .addValue("now", Timestamp.from(now)));
    }

    @Override
    public int deleteOlderThan(Instant cutoff) {
        return jdbc.update("""
                DELETE FROM email_outbox
                WHERE created_at < :cutoff
                """, new MapSqlParameterSource("cutoff", Timestamp.from(cutoff)));
    }
}
