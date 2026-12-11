package com.velan.production.execution.internal.persistence;

import com.velan.production.execution.internal.application.ScCompletionRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Repository
public class JdbcScCompletionRepository implements ScCompletionRepository {

    private final JdbcTemplate jdbcTemplate;

    @Autowired
    public JdbcScCompletionRepository(ObjectProvider<JdbcTemplate> jdbcTemplateProvider) {
        this(jdbcTemplateProvider != null ? jdbcTemplateProvider.getIfAvailable() : null);
    }

    public JdbcScCompletionRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public Optional<ScSummaryRow> findAndLockSummary(UUID scId) {
        var rows = jdbcTemplate.query(
                """
                SELECT sc_id, lifecycle_stage, total_sets, completed_sets, pending_sets, production_completed_at, version
                FROM sc_completion_summaries
                WHERE sc_id = ?
                FOR UPDATE
                """,
                (rs, rowNum) -> {
                    Timestamp ts = rs.getTimestamp("production_completed_at");
                    return new ScSummaryRow(
                            rs.getObject("sc_id", UUID.class),
                            rs.getString("lifecycle_stage"),
                            rs.getInt("total_sets"),
                            rs.getInt("completed_sets"),
                            rs.getInt("pending_sets"),
                            ts == null ? null : ts.toInstant(),
                            rs.getLong("version")
                    );
                },
                scId
        );
        return rows.stream().findFirst();
    }

    @Override
    public void insertInitialSummary(
            UUID scId,
            String lifecycleStage,
            int totalSets,
            int completedSets,
            int pendingSets,
            Instant productionCompletedAt) {
        jdbcTemplate.update(
                """
                INSERT INTO sc_completion_summaries (
                    sc_id, lifecycle_stage, total_sets, completed_sets, pending_sets, production_completed_at
                ) VALUES (?, ?, ?, ?, ?, ?)
                """,
                scId,
                lifecycleStage,
                totalSets,
                completedSets,
                pendingSets,
                productionCompletedAt == null ? null : Timestamp.from(productionCompletedAt)
        );
    }

    @Override
    public boolean updateSummary(
            UUID scId,
            String lifecycleStage,
            int totalSets,
            int completedSets,
            int pendingSets,
            Instant productionCompletedAt,
            long expectedVersion) {
        int updated = jdbcTemplate.update(
                """
                UPDATE sc_completion_summaries
                SET lifecycle_stage = ?,
                    total_sets = ?,
                    completed_sets = ?,
                    pending_sets = ?,
                    production_completed_at = ?,
                    version = version + 1,
                    updated_at = NOW()
                WHERE sc_id = ?
                  AND version = ?
                """,
                lifecycleStage,
                totalSets,
                completedSets,
                pendingSets,
                productionCompletedAt == null ? null : Timestamp.from(productionCompletedAt),
                scId,
                expectedVersion
        );
        return updated == 1;
    }
}
