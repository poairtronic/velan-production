package com.velan.production.integration.internal.infrastructure;

import com.velan.production.integration.internal.domain.RmEntityType;
import com.velan.production.integration.internal.domain.RmInboxEvent;
import com.velan.production.integration.internal.domain.RmInboxRepository;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * JDBC implementation of {@link RmInboxRepository} targeting {@code rm_inbox_events}.
 */
@Repository
class JdbcRmInboxRepository implements RmInboxRepository {

    private final JdbcTemplate jdbcTemplate;

    JdbcRmInboxRepository(ObjectProvider<JdbcTemplate> jdbcTemplateProvider) {
        this.jdbcTemplate = jdbcTemplateProvider.getIfAvailable();
    }

    @Override
    public Optional<UUID> findIdByEntityAndHash(RmEntityType entityType, String externalId, String payloadHash) {
        List<UUID> ids = requireJdbc().query(
                "SELECT id FROM rm_inbox_events WHERE entity_type = ? AND external_id = ? AND payload_hash = ?",
                (rs, rowNum) -> UUID.fromString(rs.getString("id")),
                entityType.name(),
                externalId,
                payloadHash);
        return ids.stream().findFirst();
    }

    @Override
    public void touchLastSeen(UUID id, Instant seenAt) {
        requireJdbc().update(
                "UPDATE rm_inbox_events SET last_seen_at = ? WHERE id = ?",
                Timestamp.from(seenAt),
                id);
    }

    @Override
    public int markPendingAsSuperseded(RmEntityType entityType, String externalId, String reason) {
        return requireJdbc().update(
                "UPDATE rm_inbox_events SET status = 'IGNORED', error_message = ? "
                        + "WHERE entity_type = ? AND external_id = ? AND status = 'PENDING'",
                reason,
                entityType.name(),
                externalId);
    }

    @Override
    public void insert(RmInboxEvent event) {
        requireJdbc().update("""
                INSERT INTO rm_inbox_events
                    (id, entity_type, external_id, external_ref, payload_hash, normalized_payload, raw_payload,
                     status, first_seen_at, last_seen_at, consumed_at, error_message)
                VALUES (?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?, ?, ?, ?, ?)
                """,
                event.id(),
                event.entityType().name(),
                event.externalId(),
                event.externalRef(),
                event.payloadHash(),
                event.normalizedPayloadJson(),
                event.rawPayloadJson(),
                event.status().name(),
                Timestamp.from(event.firstSeenAt()),
                Timestamp.from(event.lastSeenAt()),
                event.consumedAt() != null ? Timestamp.from(event.consumedAt()) : null,
                event.errorMessage());
    }

    @Override
    public int nullRawPayloadOlderThan(Instant cutoff) {
        return requireJdbc().update(
                "UPDATE rm_inbox_events SET raw_payload = NULL WHERE raw_payload IS NOT NULL AND first_seen_at < ?",
                Timestamp.from(cutoff));
    }

    private JdbcTemplate requireJdbc() {
        if (jdbcTemplate == null) {
            throw new IllegalStateException("JdbcTemplate is not available");
        }
        return jdbcTemplate;
    }
}
