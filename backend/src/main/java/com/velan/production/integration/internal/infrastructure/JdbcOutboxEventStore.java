package com.velan.production.integration.internal.infrastructure;

import com.velan.production.integration.internal.domain.EcrOutboxStore;
import com.velan.production.integration.internal.domain.OutboxEvent;
import com.velan.production.integration.internal.domain.OutboxEventStatus;
import com.velan.production.integration.internal.domain.OutboxEventStore;
import com.velan.production.integration.internal.domain.OutboxEventType;
import com.velan.production.shared.persistence.PageQuery;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * JDBC implementation of {@link OutboxEventStore} and {@link EcrOutboxStore} targeting {@code outbox_events}.
 */
@Repository
class JdbcOutboxEventStore implements OutboxEventStore, EcrOutboxStore {

    private static final String ECR_EVENT_TYPE = OutboxEventType.ECR_EXCEPTION_RAISED.name();

    private static final String BASE_COLUMNS = """
            id, aggregate_type, aggregate_id, event_type, payload::text AS payload_text,
            status, attempts, next_retry_at, created_at, sent_at, sc_id,
            last_error, last_http_status, attempt_started_at, ecr_report_number, ecr_report_id
            """;

    private static final RowMapper<OutboxEvent> ROW_MAPPER = JdbcOutboxEventStore::mapRow;

    private final JdbcTemplate jdbcTemplate;

    JdbcOutboxEventStore(ObjectProvider<JdbcTemplate> jdbcTemplateProvider) {
        this.jdbcTemplate = jdbcTemplateProvider.getIfAvailable();
    }

    @Override
    public void insert(
            UUID id,
            String aggregateType,
            String aggregateId,
            String eventType,
            String payloadJson,
            OutboxEventStatus status,
            Instant now,
            UUID scId) {
        JdbcTemplate jdbc = requireJdbc();
        Timestamp ts = Timestamp.from(now);
        jdbc.update("""
                INSERT INTO outbox_events
                    (id, aggregate_type, aggregate_id, event_type, payload, status, attempts, next_retry_at, created_at, sc_id)
                VALUES (?, ?, ?, ?, ?::jsonb, ?, 0, ?, ?, ?)
                """,
                id,
                aggregateType,
                aggregateId,
                eventType,
                payloadJson,
                status.name(),
                ts,
                ts,
                scId);
    }

    @Override
    public List<OutboxEvent> claimBatch(int batchSize, Instant now) {
        if (batchSize <= 0) {
            return List.of();
        }
        Objects.requireNonNull(now, "now must not be null");
        JdbcTemplate jdbc = requireJdbc();
        Timestamp ts = Timestamp.from(now);
        List<OutboxEvent> claimed = jdbc.query("""
                WITH claimed AS (
                    SELECT id
                    FROM outbox_events
                    WHERE event_type = ?
                      AND status IN ('PENDING', 'RETRY_SCHEDULED')
                      AND next_retry_at <= ?
                    ORDER BY created_at ASC
                    LIMIT ?
                    FOR UPDATE SKIP LOCKED
                )
                UPDATE outbox_events o
                SET status = 'IN_FLIGHT',
                    attempt_started_at = ?
                FROM claimed
                WHERE o.id = claimed.id
                RETURNING o.id, o.aggregate_type, o.aggregate_id, o.event_type, o.payload::text AS payload_text,
                          o.status, o.attempts, o.next_retry_at, o.created_at, o.sent_at, o.sc_id,
                          o.last_error, o.last_http_status, o.attempt_started_at, o.ecr_report_number, o.ecr_report_id
                """,
                ROW_MAPPER,
                ECR_EVENT_TYPE,
                ts,
                batchSize,
                ts);
        claimed.sort(Comparator.comparing(e -> e.createdAt()));
        return List.copyOf(claimed);
    }

    @Override
    public void update(OutboxEvent event) {
        updateInternal(event, false);
    }

    @Override
    public void updateManualResolve(OutboxEvent event) {
        updateInternal(event, true);
    }

    private void updateInternal(OutboxEvent event, boolean manualResolve) {
        Objects.requireNonNull(event, "event must not be null");
        JdbcTemplate jdbc = requireJdbc();
        jdbc.update("""
                UPDATE outbox_events
                SET status = ?,
                    attempts = ?,
                    next_retry_at = ?,
                    sent_at = ?,
                    last_error = ?,
                    last_http_status = ?,
                    attempt_started_at = ?,
                    ecr_report_number = ?,
                    ecr_report_id = ?
                WHERE id = ?
                """,
                event.status().name(),
                event.attempts(),
                Timestamp.from(event.nextRetryAt()),
                toTimestamp(event.sentAt()),
                event.lastError(),
                event.lastHttpStatus(),
                toTimestamp(event.attemptStartedAt()),
                event.ecrReportNumber(),
                event.ecrReportId(),
                event.id());

        if (ECR_EVENT_TYPE.equals(event.eventType())) {
            mirrorExceptionStatus(jdbc, event, manualResolve);
        }
    }

    private static void mirrorExceptionStatus(JdbcTemplate jdbc, OutboxEvent event, boolean manualResolve) {
        switch (event.status()) {
            case PENDING, IN_FLIGHT, RETRY_SCHEDULED -> jdbc.update("""
                    UPDATE qc_exceptions
                    SET ecr_status = 'PENDING'
                    WHERE ecr_outbox_event_id = ?
                    """,
                    event.id());
            case PUBLISHED -> jdbc.update("""
                    UPDATE qc_exceptions
                    SET ecr_status = ?,
                        ecr_report_number = ?,
                        ecr_report_id = ?,
                        ecr_sent_at = ?
                    WHERE ecr_outbox_event_id = ?
                    """,
                    manualResolve ? "RESOLVED_MANUALLY" : "SENT",
                    event.ecrReportNumber(),
                    event.ecrReportId(),
                    toTimestamp(event.sentAt()),
                    event.id());
            case DEAD_LETTER, AMBIGUOUS_TIMEOUT -> jdbc.update("""
                    UPDATE qc_exceptions
                    SET ecr_status = ?
                    WHERE ecr_outbox_event_id = ?
                    """,
                    event.status().name(),
                    event.id());
        }
    }

    @Override
    public int recoverStaleInFlight(Instant staleBefore, String errorMessage) {
        Objects.requireNonNull(staleBefore, "staleBefore must not be null");
        JdbcTemplate jdbc = requireJdbc();
        List<UUID> recoveredIds = jdbc.queryForList("""
                WITH stale AS (
                    SELECT id
                    FROM outbox_events
                    WHERE event_type = ?
                      AND status = 'IN_FLIGHT'
                      AND attempt_started_at IS NOT NULL
                      AND attempt_started_at < ?
                    ORDER BY attempt_started_at ASC
                    FOR UPDATE SKIP LOCKED
                )
                UPDATE outbox_events o
                SET status = 'AMBIGUOUS_TIMEOUT',
                    attempts = o.attempts + 1,
                    last_error = ?
                FROM stale
                WHERE o.id = stale.id
                RETURNING o.id
                """,
                UUID.class,
                ECR_EVENT_TYPE,
                Timestamp.from(staleBefore),
                errorMessage);

        if (!recoveredIds.isEmpty()) {
            UUID[] idArray = recoveredIds.toArray(UUID[]::new);
            jdbc.update(con -> {
                var ps = con.prepareStatement("""
                        UPDATE qc_exceptions
                        SET ecr_status = 'AMBIGUOUS_TIMEOUT'
                        WHERE ecr_outbox_event_id = ANY(?)
                        """);
                ps.setArray(1, con.createArrayOf("uuid", idArray));
                return ps;
            });
        }
        return recoveredIds.size();
    }

    @Override
    public Optional<OutboxEvent> findById(UUID id) {
        Objects.requireNonNull(id, "id must not be null");
        JdbcTemplate jdbc = requireJdbc();
        List<OutboxEvent> rows = jdbc.query(
                "SELECT " + BASE_COLUMNS + """
                FROM outbox_events
                WHERE id = ? AND event_type = ?
                """,
                ROW_MAPPER,
                id,
                ECR_EVENT_TYPE);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    @Override
    public boolean existsByEcrReportNumberAndIdNot(String reportNumber, UUID excludeId) {
        Objects.requireNonNull(reportNumber, "reportNumber must not be null");
        Objects.requireNonNull(excludeId, "excludeId must not be null");
        JdbcTemplate jdbc = requireJdbc();
        Boolean exists = jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1
                    FROM outbox_events
                    WHERE event_type = ?
                      AND ecr_report_number = ?
                      AND id <> ?
                )
                """,
                Boolean.class,
                ECR_EVENT_TYPE,
                reportNumber.trim(),
                excludeId);
        return Boolean.TRUE.equals(exists);
    }

    @Override
    public StatusMetrics getStatusMetrics() {
        JdbcTemplate jdbc = requireJdbc();
        Map<OutboxEventStatus, Long> counts = new EnumMap<>(OutboxEventStatus.class);
        for (OutboxEventStatus s : OutboxEventStatus.values()) {
            counts.put(s, 0L);
        }
        final Instant[] oldestPending = {null};
        final Instant[] lastPublished = {null};
        jdbc.query("""
                SELECT status,
                       COUNT(*) AS cnt,
                       MIN(created_at) AS min_created_at,
                       MAX(sent_at) AS max_sent_at
                FROM outbox_events
                WHERE event_type = ?
                GROUP BY status
                """,
                rs -> {
                    OutboxEventStatus s = OutboxEventStatus.valueOf(rs.getString("status"));
                    counts.put(s, rs.getLong("cnt"));
                    if (s == OutboxEventStatus.PENDING || s == OutboxEventStatus.RETRY_SCHEDULED) {
                        Instant minCreated = toInstant(rs.getTimestamp("min_created_at"));
                        if (minCreated != null && (oldestPending[0] == null || minCreated.isBefore(oldestPending[0]))) {
                            oldestPending[0] = minCreated;
                        }
                    }
                    if (s == OutboxEventStatus.PUBLISHED) {
                        Instant maxSent = toInstant(rs.getTimestamp("max_sent_at"));
                        if (maxSent != null && (lastPublished[0] == null || maxSent.isAfter(lastPublished[0]))) {
                            lastPublished[0] = maxSent;
                        }
                    }
                },
                ECR_EVENT_TYPE);
        return new StatusMetrics(Map.copyOf(counts), oldestPending[0], lastPublished[0]);
    }

    @Override
    public Map<OutboxEventStatus, Long> summarizeByStatus() {
        JdbcTemplate jdbc = requireJdbc();
        Map<OutboxEventStatus, Long> counts = new EnumMap<>(OutboxEventStatus.class);
        for (OutboxEventStatus s : OutboxEventStatus.values()) {
            counts.put(s, 0L);
        }
        jdbc.query("""
                SELECT status, COUNT(*) AS cnt
                FROM outbox_events
                WHERE event_type = ?
                GROUP BY status
                """,
                rs -> {
                    OutboxEventStatus s = OutboxEventStatus.valueOf(rs.getString("status"));
                    counts.put(s, rs.getLong("cnt"));
                },
                ECR_EVENT_TYPE);
        return Map.copyOf(counts);
    }

    @Override
    public PageQuery.PageResult<OutboxEvent> findPage(OutboxEventStatus status, UUID scId, int page, int size) {
        JdbcTemplate jdbc = requireJdbc();
        StringBuilder where = new StringBuilder("WHERE event_type = ?");
        List<Object> params = new ArrayList<>();
        params.add(ECR_EVENT_TYPE);
        if (status != null) {
            where.append(" AND status = ?");
            params.add(status.name());
        }
        if (scId != null) {
            where.append(" AND sc_id = ?");
            params.add(scId);
        }

        Long totalObj = jdbc.queryForObject(
                "SELECT COUNT(*) FROM outbox_events " + where,
                Long.class,
                params.toArray());
        long total = totalObj == null ? 0L : totalObj;
        int totalPages = size <= 0 ? 0 : (int) ((total + size - 1) / size);

        List<Object> pageParams = new ArrayList<>(params);
        pageParams.add(size);
        pageParams.add((long) page * size);
        List<OutboxEvent> items = jdbc.query(
                "SELECT " + BASE_COLUMNS + " FROM outbox_events " + where
                        + " ORDER BY created_at DESC LIMIT ? OFFSET ?",
                ROW_MAPPER,
                pageParams.toArray());
        return new PageQuery.PageResult<>(List.copyOf(items), page, size, total, totalPages);
    }

    @Override
    public PageQuery.PageResult<OutboxEvent> findPageFiltered(
            OutboxEventStatus status,
            String aggregateId,
            Instant from,
            Instant to,
            String reportNumberSearch,
            int page,
            int size) {
        JdbcTemplate jdbc = requireJdbc();
        StringBuilder where = new StringBuilder("WHERE event_type = ?");
        List<Object> params = new ArrayList<>();
        params.add(ECR_EVENT_TYPE);
        if (status != null) {
            where.append(" AND status = ?");
            params.add(status.name());
        }
        if (aggregateId != null && !aggregateId.isBlank()) {
            where.append(" AND aggregate_id = ?");
            params.add(aggregateId.trim());
        }
        if (from != null) {
            where.append(" AND created_at >= ?");
            params.add(Timestamp.from(from));
        }
        if (to != null) {
            where.append(" AND created_at <= ?");
            params.add(Timestamp.from(to));
        }
        if (reportNumberSearch != null && !reportNumberSearch.isBlank()) {
            where.append(" AND ecr_report_number ILIKE ?");
            params.add("%" + reportNumberSearch.trim() + "%");
        }

        Long totalObj = jdbc.queryForObject(
                "SELECT COUNT(*) FROM outbox_events " + where,
                Long.class,
                params.toArray());
        long total = totalObj == null ? 0L : totalObj;
        int totalPages = size <= 0 ? 0 : (int) ((total + size - 1) / size);

        List<Object> pageParams = new ArrayList<>(params);
        pageParams.add(size);
        pageParams.add((long) page * size);
        List<OutboxEvent> items = jdbc.query("""
                SELECT id, aggregate_type, aggregate_id, event_type, '{}'::text AS payload_text,
                       status, attempts, next_retry_at, created_at, sent_at, sc_id,
                       last_error, last_http_status, attempt_started_at, ecr_report_number, ecr_report_id
                FROM outbox_events""" + " " + where + " ORDER BY created_at DESC LIMIT ? OFFSET ?",
                ROW_MAPPER,
                pageParams.toArray());
        return new PageQuery.PageResult<>(List.copyOf(items), page, size, total, totalPages);
    }

    private JdbcTemplate requireJdbc() {
        if (jdbcTemplate == null) {
            throw new IllegalStateException("JdbcTemplate is not available");
        }
        return jdbcTemplate;
    }

    private static Timestamp toTimestamp(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    private static OutboxEvent mapRow(ResultSet rs, int rowNum) throws SQLException {
        Integer httpStatus = rs.getObject("last_http_status") == null
                ? null
                : rs.getInt("last_http_status");
        return new OutboxEvent(
                rs.getObject("id", UUID.class),
                rs.getString("aggregate_type"),
                rs.getString("aggregate_id"),
                rs.getString("event_type"),
                rs.getString("payload_text"),
                OutboxEventStatus.valueOf(rs.getString("status")),
                rs.getInt("attempts"),
                rs.getTimestamp("next_retry_at").toInstant(),
                rs.getTimestamp("created_at").toInstant(),
                toInstant(rs.getTimestamp("sent_at")),
                rs.getObject("sc_id", UUID.class),
                rs.getString("last_error"),
                httpStatus,
                toInstant(rs.getTimestamp("attempt_started_at")),
                rs.getString("ecr_report_number"),
                rs.getString("ecr_report_id"));
    }

    private static Instant toInstant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }
}
