package com.velan.production.integration.internal.infrastructure;

import com.velan.production.integration.internal.domain.RmEntityType;
import com.velan.production.integration.internal.domain.RmInboxEvent;
import com.velan.production.integration.internal.domain.RmInboxEventStatus;
import com.velan.production.integration.internal.domain.RmInboxRepository;
import com.velan.production.shared.persistence.PageQuery;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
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
    public List<ExistingInboxRow> findExistingByExternalIds(RmEntityType entityType, List<String> externalIds) {
        if (externalIds == null || externalIds.isEmpty()) {
            return List.of();
        }
        String placeholders = String.join(",", Collections.nCopies(externalIds.size(), "?"));
        List<Object> params = new ArrayList<>(1 + externalIds.size());
        params.add(entityType.name());
        params.addAll(externalIds);
        return requireJdbc().query(
                "SELECT id, external_id, payload_hash, status FROM rm_inbox_events "
                        + "WHERE entity_type = ? AND external_id IN (" + placeholders + ")",
                (rs, rowNum) -> new ExistingInboxRow(
                        UUID.fromString(rs.getString("id")),
                        rs.getString("external_id"),
                        rs.getString("payload_hash"),
                        RmInboxEventStatus.valueOf(rs.getString("status"))),
                params.toArray());
    }

    @Override
    public void touchLastSeen(UUID id, Instant seenAt) {
        requireJdbc().update(
                "UPDATE rm_inbox_events SET last_seen_at = ? WHERE id = ?",
                Timestamp.from(seenAt),
                id);
    }

    @Override
    public int touchLastSeenBatch(List<UUID> ids, Instant seenAt) {
        if (ids == null || ids.isEmpty()) {
            return 0;
        }
        String placeholders = String.join(",", Collections.nCopies(ids.size(), "?"));
        List<Object> params = new ArrayList<>(1 + ids.size());
        params.add(Timestamp.from(seenAt));
        params.addAll(ids);
        return requireJdbc().update(
                "UPDATE rm_inbox_events SET last_seen_at = ? WHERE id IN (" + placeholders + ")",
                params.toArray());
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
    public int markPendingAsSupersededBatch(RmEntityType entityType, List<String> externalIds, String reason) {
        if (externalIds == null || externalIds.isEmpty()) {
            return 0;
        }
        String placeholders = String.join(",", Collections.nCopies(externalIds.size(), "?"));
        List<Object> params = new ArrayList<>(2 + externalIds.size());
        params.add(reason);
        params.add(entityType.name());
        params.addAll(externalIds);
        return requireJdbc().update(
                "UPDATE rm_inbox_events SET status = 'IGNORED', error_message = ? "
                        + "WHERE entity_type = ? AND status = 'PENDING' AND external_id IN (" + placeholders + ")",
                params.toArray());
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
    public int insertBatchIgnoreConflicts(List<RmInboxEvent> events) {
        if (events == null || events.isEmpty()) {
            return 0;
        }
        int[] counts = requireJdbc().batchUpdate("""
                INSERT INTO rm_inbox_events
                    (id, entity_type, external_id, external_ref, payload_hash, normalized_payload, raw_payload,
                     status, first_seen_at, last_seen_at, consumed_at, error_message)
                VALUES (?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?, ?, ?, ?, ?)
                ON CONFLICT (entity_type, external_id, payload_hash) DO NOTHING
                """,
                new BatchPreparedStatementSetter() {
                    @Override
                    public void setValues(PreparedStatement ps, int i) throws SQLException {
                        RmInboxEvent event = events.get(i);
                        ps.setObject(1, event.id());
                        ps.setString(2, event.entityType().name());
                        ps.setString(3, event.externalId());
                        ps.setString(4, event.externalRef());
                        ps.setString(5, event.payloadHash());
                        ps.setString(6, event.normalizedPayloadJson());
                        ps.setString(7, event.rawPayloadJson());
                        ps.setString(8, event.status().name());
                        ps.setTimestamp(9, Timestamp.from(event.firstSeenAt()));
                        ps.setTimestamp(10, Timestamp.from(event.lastSeenAt()));
                        ps.setTimestamp(11, event.consumedAt() != null ? Timestamp.from(event.consumedAt()) : null);
                        ps.setString(12, event.errorMessage());
                    }

                    @Override
                    public int getBatchSize() {
                        return events.size();
                    }
                });

        int inserted = 0;
        for (int c : counts) {
            if (c > 0) {
                inserted += c;
            } else if (c == Statement.SUCCESS_NO_INFO) {
                inserted += 1;
            }
        }
        return inserted;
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

    @Override
    public List<PendingScInboxRow> findPendingByEntityType(RmEntityType entityType, int limit) {
        if (limit <= 0) {
            return List.of();
        }
        return requireJdbc().query(
                "SELECT id, external_id, external_ref, payload_hash, "
                        + "normalized_payload::text AS normalized_payload, raw_payload::text AS raw_payload, "
                        + "retry_count, first_seen_at "
                        + "FROM rm_inbox_events "
                        + "WHERE entity_type = ? AND status = 'PENDING' "
                        + "ORDER BY first_seen_at ASC, id ASC "
                        + "LIMIT ?",
                (rs, rowNum) -> new PendingScInboxRow(
                        UUID.fromString(rs.getString("id")),
                        rs.getString("external_id"),
                        rs.getString("external_ref"),
                        rs.getString("payload_hash"),
                        rs.getString("normalized_payload"),
                        rs.getString("raw_payload"),
                        rs.getInt("retry_count"),
                        rs.getTimestamp("first_seen_at").toInstant()),
                entityType.name(),
                limit);
    }

    @Override
    public boolean existsPendingByEntityType(RmEntityType entityType) {
        Boolean exists = requireJdbc().queryForObject(
                "SELECT EXISTS (SELECT 1 FROM rm_inbox_events WHERE entity_type = ? AND status = 'PENDING')",
                Boolean.class,
                entityType.name());
        return Boolean.TRUE.equals(exists);
    }

    @Override
    public int markConsumedBatch(List<UUID> ids, Instant consumedAt) {
        if (ids == null || ids.isEmpty()) {
            return 0;
        }
        String placeholders = String.join(",", Collections.nCopies(ids.size(), "?"));
        List<Object> params = new ArrayList<>(1 + ids.size());
        params.add(Timestamp.from(consumedAt));
        params.addAll(ids);
        return requireJdbc().update(
                "UPDATE rm_inbox_events "
                        + "SET status = 'CONSUMED', consumed_at = ?, error_message = NULL "
                        + "WHERE status = 'PENDING' AND id IN (" + placeholders + ")",
                params.toArray());
    }

    @Override
    public void updateRetryOrFail(
            UUID id,
            int newRetryCount,
            boolean markFailed,
            String errorMessage,
            Instant errorAt) {
        String status = markFailed ? RmInboxEventStatus.FAILED.name() : RmInboxEventStatus.PENDING.name();
        requireJdbc().update(
                "UPDATE rm_inbox_events "
                        + "SET retry_count = ?, last_error_at = ?, error_message = ?, status = ? "
                        + "WHERE id = ? AND status = 'PENDING'",
                newRetryCount,
                Timestamp.from(errorAt),
                errorMessage,
                status,
                id);
    }

    @Override
    public Optional<LatestScInboxRow> lockLatestSizeCardEventForRequeue(String externalId) {
        if (externalId == null || externalId.isBlank()) {
            return Optional.empty();
        }
        List<LatestScInboxRow> rows = requireJdbc().query(
                "SELECT id, external_ref, status, normalized_payload::text AS normalized_payload, "
                        + "raw_payload::text AS raw_payload "
                        + "FROM rm_inbox_events "
                        + "WHERE entity_type = 'SC' AND external_id = ? "
                        + "ORDER BY last_seen_at DESC, first_seen_at DESC, id DESC "
                        + "LIMIT 1 FOR UPDATE",
                (rs, rowNum) -> new LatestScInboxRow(
                        UUID.fromString(rs.getString("id")),
                        rs.getString("external_ref"),
                        RmInboxEventStatus.valueOf(rs.getString("status")),
                        rs.getString("normalized_payload"),
                        rs.getString("raw_payload")),
                externalId);
        return rows.stream().findFirst();
    }

    @Override
    public Optional<LatestScFullInboxRow> findLatestSizeCardEvent(String externalId) {
        if (externalId == null || externalId.isBlank()) {
            return Optional.empty();
        }
        List<LatestScFullInboxRow> rows = requireJdbc().query(
                "SELECT id, external_id, external_ref, payload_hash, "
                        + "normalized_payload::text AS normalized_payload, "
                        + "raw_payload::text AS raw_payload, "
                        + "status, retry_count, first_seen_at "
                        + "FROM rm_inbox_events "
                        + "WHERE entity_type = 'SC' AND external_id = ? "
                        + "ORDER BY last_seen_at DESC, first_seen_at DESC, id DESC "
                        + "LIMIT 1",
                (rs, rowNum) -> new LatestScFullInboxRow(
                        UUID.fromString(rs.getString("id")),
                        rs.getString("external_id"),
                        rs.getString("external_ref"),
                        rs.getString("payload_hash"),
                        rs.getString("normalized_payload"),
                        rs.getString("raw_payload"),
                        RmInboxEventStatus.valueOf(rs.getString("status")),
                        rs.getInt("retry_count"),
                        rs.getTimestamp("first_seen_at").toInstant()),
                externalId);
        return rows.stream().findFirst();
    }

    @Override
    public int markPendingConsumedByExternalId(RmEntityType entityType, String externalId, Instant consumedAt) {
        if (externalId == null || externalId.isBlank()) {
            return 0;
        }
        return requireJdbc().update(
                "UPDATE rm_inbox_events "
                        + "SET status = 'CONSUMED', consumed_at = ?, error_message = NULL "
                        + "WHERE entity_type = ? AND external_id = ? AND status = 'PENDING'",
                Timestamp.from(consumedAt),
                entityType.name(),
                externalId);
    }

    @Override
    public int requeueEventToPending(UUID id) {
        return requireJdbc().update(
                "UPDATE rm_inbox_events "
                        + "SET status = 'PENDING', retry_count = 0, last_error_at = NULL, "
                        + "error_message = NULL, consumed_at = NULL "
                        + "WHERE id = ? AND status <> 'PENDING'",
                id);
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
