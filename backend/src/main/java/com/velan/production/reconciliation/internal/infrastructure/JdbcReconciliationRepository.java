package com.velan.production.reconciliation.internal.infrastructure;

import com.velan.production.reconciliation.internal.application.ReconciliationFinding;
import com.velan.production.reconciliation.internal.application.ReconciliationRepository;
import com.velan.production.reconciliation.internal.domain.ReconciliationRunStatus;
import com.velan.production.reconciliation.internal.domain.ReconciliationTriggerType;
import com.velan.production.shared.persistence.PageQuery;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;

@Repository
public class JdbcReconciliationRepository implements ReconciliationRepository {

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    @Autowired
    public JdbcReconciliationRepository(ObjectProvider<NamedParameterJdbcTemplate> jdbcProvider, ObjectMapper objectMapper) {
        this.jdbc = jdbcProvider.getIfAvailable();
        this.objectMapper = objectMapper;
    }

    public JdbcReconciliationRepository(NamedParameterJdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    public UUID insertRun(ReconciliationTriggerType triggerType, Instant startedAt, UUID triggeredBy) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO reconciliation_runs (id, trigger_type, status, started_at, triggered_by)
                VALUES (:id, :triggerType, 'RUNNING', :startedAt, :triggeredBy)
                """, new MapSqlParameterSource()
                .addValue("id", id)
                .addValue("triggerType", triggerType.name())
                .addValue("startedAt", Timestamp.from(startedAt))
                .addValue("triggeredBy", triggeredBy));
        return id;
    }

    public void markRunCompleted(UUID runId, Instant completedAt, int total, int high, int medium, int low) {
        jdbc.update("""
                UPDATE reconciliation_runs
                SET status = 'COMPLETED',
                    completed_at = :completedAt,
                    total_items = :total,
                    high_count = :high,
                    medium_count = :medium,
                    low_count = :low
                WHERE id = :id
                """, new MapSqlParameterSource()
                .addValue("id", runId)
                .addValue("completedAt", Timestamp.from(completedAt))
                .addValue("total", total)
                .addValue("high", high)
                .addValue("medium", medium)
                .addValue("low", low));
    }

    public void markRunFailed(UUID runId, Instant completedAt, String errorMessage) {
        jdbc.update("""
                UPDATE reconciliation_runs
                SET status = 'FAILED',
                    completed_at = :completedAt,
                    error_message = :errorMessage
                WHERE id = :id
                """, new MapSqlParameterSource()
                .addValue("id", runId)
                .addValue("completedAt", Timestamp.from(completedAt))
                .addValue("errorMessage", errorMessage));
    }

    public Set<String> findFingerprintsInEarlierCompletedRuns(UUID excludeRunId) {
        return new HashSet<>(jdbc.queryForList("""
                SELECT DISTINCT ri.fingerprint
                FROM reconciliation_items ri
                JOIN reconciliation_runs rr ON rr.id = ri.run_id
                WHERE rr.status = 'COMPLETED' AND rr.id <> :excludeRunId
                """, new MapSqlParameterSource("excludeRunId", excludeRunId), String.class));
    }

    public Map<String, AckState> findAcknowledgementsByFingerprints(Set<String> fingerprints) {
        if (fingerprints.isEmpty()) {
            return Map.of();
        }
        Map<String, AckState> result = new HashMap<>();
        jdbc.query("""
                SELECT fingerprint, value_hash, status
                FROM reconciliation_acknowledgements
                WHERE fingerprint IN (:fps)
                """, new MapSqlParameterSource("fps", fingerprints), rs -> {
            result.put(rs.getString("fingerprint"),
                    new AckState(rs.getString("value_hash"), rs.getString("status")));
        });
        return result;
    }

    public void reopenAcknowledgement(String fingerprint, Instant now) {
        jdbc.update("""
                UPDATE reconciliation_acknowledgements
                SET status = 'REOPENED', reopened_at = :now, updated_at = :now
                WHERE fingerprint = :fp AND status = 'ACKNOWLEDGED'
                """, new MapSqlParameterSource().addValue("fp", fingerprint).addValue("now", Timestamp.from(now)));
    }

    public void insertItemsBatch(UUID runId, List<ItemInsert> items) {
        if (items.isEmpty()) {
            return;
        }
        MapSqlParameterSource[] batch = items.stream()
                .map(it -> new MapSqlParameterSource()
                        .addValue("id", UUID.randomUUID())
                        .addValue("runId", runId)
                        .addValue("mismatchType", it.finding().mismatchType().name())
                        .addValue("severity", it.finding().severity().name())
                        .addValue("fingerprint", it.finding().fingerprint())
                        .addValue("valueHash", it.finding().valueHash())
                        .addValue("entityRef", it.finding().entityRef())
                        .addValue("summary", it.finding().summary())
                        .addValue("detailJson", toJson(it.finding().detail()))
                        .addValue("isNewHigh", it.isNewHigh()))
                .toArray(MapSqlParameterSource[]::new);

        jdbc.batchUpdate("""
                INSERT INTO reconciliation_items (
                    id, run_id, mismatch_type, severity, fingerprint, value_hash,
                    entity_ref, summary, detail_json, is_new_high
                ) VALUES (
                    :id, :runId, :mismatchType, :severity, :fingerprint, :valueHash,
                    :entityRef, :summary, CAST(:detailJson AS jsonb), :isNewHigh
                )
                """, batch);
    }

    public int deleteRunsOlderThan(Instant cutoff) {
        return jdbc.update("""
                DELETE FROM reconciliation_runs
                WHERE started_at < :cutoff
                """, new MapSqlParameterSource("cutoff", Timestamp.from(cutoff)));
    }

    public void upsertAcknowledgement(String fingerprint, String valueHash, String note, UUID actorId, Instant now) {
        jdbc.update("""
                INSERT INTO reconciliation_acknowledgements (
                    id, fingerprint, value_hash, status, note, acknowledged_by, acknowledged_at, updated_at
                ) VALUES (
                    :id, :fp, :vh, 'ACKNOWLEDGED', :note, :actorId, :now, :now
                )
                ON CONFLICT (fingerprint) DO UPDATE SET
                    value_hash = EXCLUDED.value_hash,
                    status = 'ACKNOWLEDGED',
                    note = EXCLUDED.note,
                    acknowledged_by = EXCLUDED.acknowledged_by,
                    acknowledged_at = EXCLUDED.acknowledged_at,
                    reopened_at = NULL,
                    updated_at = EXCLUDED.updated_at
                """, new MapSqlParameterSource()
                .addValue("id", UUID.randomUUID())
                .addValue("fp", fingerprint)
                .addValue("vh", valueHash)
                .addValue("note", note)
                .addValue("actorId", actorId)
                .addValue("now", Timestamp.from(now)));
    }

    public Optional<String> findLatestValueHashForFingerprint(String fingerprint) {
        List<String> rows = jdbc.queryForList("""
                SELECT value_hash
                FROM reconciliation_items
                WHERE fingerprint = :fp
                ORDER BY created_at DESC
                LIMIT 1
                """, new MapSqlParameterSource("fp", fingerprint), String.class);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    public PageQuery.PageResult<RunSummary> listRuns(int page, int size) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(100, Math.max(1, size));
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM reconciliation_runs", new MapSqlParameterSource(), Long.class);
        long totalCount = total != null ? total : 0L;
        List<RunSummary> content = jdbc.query("""
                SELECT id, trigger_type, status, started_at, completed_at, total_items, high_count, medium_count, low_count, error_message
                FROM reconciliation_runs
                ORDER BY started_at DESC
                LIMIT :limit OFFSET :offset
                """, new MapSqlParameterSource()
                .addValue("limit", safeSize)
                .addValue("offset", (long) safePage * safeSize), (rs, i) -> new RunSummary(
                rs.getObject("id", UUID.class),
                ReconciliationTriggerType.valueOf(rs.getString("trigger_type")),
                ReconciliationRunStatus.valueOf(rs.getString("status")),
                rs.getTimestamp("started_at").toInstant(),
                rs.getTimestamp("completed_at") != null ? rs.getTimestamp("completed_at").toInstant() : null,
                rs.getInt("total_items"),
                rs.getInt("high_count"),
                rs.getInt("medium_count"),
                rs.getInt("low_count"),
                rs.getString("error_message")));
        int totalPages = (int) Math.ceil((double) totalCount / safeSize);
        return new PageQuery.PageResult<>(content, safePage, safeSize, totalCount, totalPages);
    }

    public DashboardCounts getLastCompletedDashboardCounts() {
        List<DashboardCounts> rows = jdbc.query("""
                SELECT
                    COUNT(*) FILTER (WHERE ri.severity = 'HIGH') AS high_cnt,
                    COUNT(*) FILTER (WHERE ri.severity = 'MEDIUM') AS medium_cnt,
                    COUNT(*) FILTER (WHERE ri.severity = 'LOW') AS low_cnt
                FROM reconciliation_items ri
                LEFT JOIN reconciliation_acknowledgements ra ON ra.fingerprint = ri.fingerprint
                WHERE ri.run_id = (
                    SELECT id FROM reconciliation_runs
                    WHERE status = 'COMPLETED'
                    ORDER BY completed_at DESC NULLS LAST, started_at DESC
                    LIMIT 1
                )
                  AND (ra.status IS NULL OR ra.status <> 'ACKNOWLEDGED')
                """, new MapSqlParameterSource(), (rs, i) -> new DashboardCounts(
                rs.getInt("high_cnt"),
                rs.getInt("medium_cnt"),
                rs.getInt("low_cnt")));
        return rows.isEmpty() ? new DashboardCounts(0, 0, 0) : rows.getFirst();
    }

    private String toJson(Map<String, Object> detail) {
        if (detail == null || detail.isEmpty()) {
            return "{}";
        }
        try {
            return objectMapper.writeValueAsString(detail);
        } catch (Exception ex) {
            return "{}";
        }
    }
}
