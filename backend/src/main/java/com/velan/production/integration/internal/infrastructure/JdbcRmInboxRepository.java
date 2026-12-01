package com.velan.production.integration.internal.infrastructure;

import com.velan.production.integration.internal.domain.RmEntityType;
import com.velan.production.integration.internal.domain.RmInboxEvent;
import com.velan.production.integration.internal.domain.RmInboxEventStatus;
import com.velan.production.integration.internal.domain.RmInboxRepository;
import com.velan.production.shared.persistence.PageQuery;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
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

    @Override
    public List<InboxSummaryRow> summarizeCounts() {
        return requireJdbc().query(
                "SELECT entity_type, status, COUNT(*) AS cnt FROM rm_inbox_events GROUP BY entity_type, status",
                (rs, rowNum) -> new InboxSummaryRow(
                        RmEntityType.valueOf(rs.getString("entity_type")),
                        RmInboxEventStatus.valueOf(rs.getString("status")),
                        rs.getLong("cnt")));
    }

    @Override
    public Optional<Instant> findOldestPendingFirstSeenAt() {
        List<Instant> rows = requireJdbc().query(
                "SELECT MIN(first_seen_at) AS oldest FROM rm_inbox_events WHERE status = 'PENDING'",
                (rs, rowNum) -> {
                    Timestamp ts = rs.getTimestamp("oldest");
                    return ts != null ? ts.toInstant() : null;
                });
        return rows.stream().filter(java.util.Objects::nonNull).findFirst();
    }

    @Override
    public PageQuery.PageResult<RmInboxEvent> findPage(
            RmEntityType entityType,
            RmInboxEventStatus status,
            String externalRefSearch,
            PageQuery pageQuery) {
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> params = new ArrayList<>();
        if (entityType != null) {
            where.append(" AND entity_type = ?");
            params.add(entityType.name());
        }
        if (status != null) {
            where.append(" AND status = ?");
            params.add(status.name());
        }
        if (externalRefSearch != null && !externalRefSearch.isBlank()) {
            where.append(" AND external_ref ILIKE ?");
            params.add("%" + externalRefSearch.trim() + "%");
        }

        Long totalObj = requireJdbc().queryForObject(
                "SELECT COUNT(*) FROM rm_inbox_events" + where,
                Long.class,
                params.toArray());
        long total = totalObj == null ? 0L : totalObj;

        List<Object> dataParams = new ArrayList<>(params);
        dataParams.add(pageQuery.size());
        dataParams.add((long) pageQuery.page() * pageQuery.size());

        // Omit raw_payload in list query
        List<RmInboxEvent> items = requireJdbc().query(
                "SELECT id, entity_type, external_id, external_ref, payload_hash, "
                        + "normalized_payload::text AS normalized_payload, NULL::text AS raw_payload, "
                        + "status, first_seen_at, last_seen_at, consumed_at, error_message "
                        + "FROM rm_inbox_events" + where
                        + " ORDER BY last_seen_at DESC, id DESC LIMIT ? OFFSET ?",
                (rs, rowNum) -> mapRow(rs),
                dataParams.toArray());

        int totalPages = pageQuery.size() == 0 ? 0 : (int) Math.ceil((double) total / pageQuery.size());
        return new PageQuery.PageResult<>(items, pageQuery.page(), pageQuery.size(), total, totalPages);
    }

    @Override
    public Optional<RmInboxEvent> findById(UUID id) {
        List<RmInboxEvent> rows = requireJdbc().query(
                "SELECT id, entity_type, external_id, external_ref, payload_hash, "
                        + "normalized_payload::text AS normalized_payload, raw_payload::text AS raw_payload, "
                        + "status, first_seen_at, last_seen_at, consumed_at, error_message "
                        + "FROM rm_inbox_events WHERE id = ?",
                (rs, rowNum) -> mapRow(rs),
                id);
        return rows.stream().findFirst();
    }

    private static RmInboxEvent mapRow(ResultSet rs) throws SQLException {
        Timestamp firstSeen = rs.getTimestamp("first_seen_at");
        Timestamp lastSeen = rs.getTimestamp("last_seen_at");
        Timestamp consumed = rs.getTimestamp("consumed_at");
        return new RmInboxEvent(
                UUID.fromString(rs.getString("id")),
                RmEntityType.valueOf(rs.getString("entity_type")),
                rs.getString("external_id"),
                rs.getString("external_ref"),
                rs.getString("payload_hash"),
                rs.getString("normalized_payload"),
                rs.getString("raw_payload"),
                RmInboxEventStatus.valueOf(rs.getString("status")),
                firstSeen.toInstant(),
                lastSeen.toInstant(),
                consumed != null ? consumed.toInstant() : null,
                rs.getString("error_message"));
    }

    private JdbcTemplate requireJdbc() {
        if (jdbcTemplate == null) {
            throw new IllegalStateException("JdbcTemplate is not available");
        }
        return jdbcTemplate;
    }
}
