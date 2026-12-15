package com.velan.production.report;

import com.velan.production.report.domain.DailyReportRunStatus;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcDailyReportRunRepository implements DailyReportRunRepository {

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcDailyReportRunRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Autowired
    public JdbcDailyReportRunRepository(ObjectProvider<NamedParameterJdbcTemplate> jdbcProvider) {
        this(jdbcProvider != null ? jdbcProvider.getIfAvailable() : null);
    }

    @Override
    public Optional<DailyReportRun> findByReportDate(LocalDate reportDate) {
        if (jdbc == null) {
            return Optional.empty();
        }
        String sql = """
                SELECT id, report_date, status, attempt_count, last_error, storage_key,
                       generated_at, file_deleted_at, created_at, updated_at
                FROM daily_report_runs
                WHERE report_date = :reportDate
                """;
        List<DailyReportRun> rows = jdbc.query(sql, new MapSqlParameterSource("reportDate", reportDate), this::mapRow);
        return rows.stream().findFirst();
    }

    @Override
    public List<DailyReportRun> findRecentGenerated(int limit, int offset) {
        String sql = """
                SELECT id, report_date, status, attempt_count, last_error, storage_key,
                       generated_at, file_deleted_at, created_at, updated_at
                FROM daily_report_runs
                WHERE status = 'GENERATED' AND file_deleted_at IS NULL
                ORDER BY report_date DESC
                LIMIT :limit OFFSET :offset
                """;
        return jdbc.query(sql, new MapSqlParameterSource()
                .addValue("limit", limit)
                .addValue("offset", offset), this::mapRow);
    }

    @Override
    public DailyReportRun createOrResetForRetry(LocalDate reportDate) {
        if (jdbc == null) {
            return null;
        }
        String sql = """
                INSERT INTO daily_report_runs (id, report_date, status, attempt_count)
                VALUES (:id, :reportDate, 'PENDING', 1)
                ON CONFLICT (report_date) DO UPDATE
                SET status = CASE
                        WHEN daily_report_runs.status = 'FAILED' THEN 'PENDING'
                        ELSE daily_report_runs.status
                    END,
                    attempt_count = CASE
                        WHEN daily_report_runs.status = 'FAILED' THEN daily_report_runs.attempt_count + 1
                        ELSE daily_report_runs.attempt_count
                    END,
                    updated_at = NOW()
                RETURNING id, report_date, status, attempt_count, last_error, storage_key,
                          generated_at, file_deleted_at, created_at, updated_at
                """;
        return jdbc.queryForObject(sql, new MapSqlParameterSource()
                .addValue("id", UUID.randomUUID())
                .addValue("reportDate", reportDate), this::mapRow);
    }

    @Override
    public void markGenerated(LocalDate reportDate, String storageKey, Instant generatedAt) {
        String sql = """
                UPDATE daily_report_runs
                SET status = 'GENERATED',
                    storage_key = :storageKey,
                    generated_at = :generatedAt,
                    last_error = NULL,
                    updated_at = NOW()
                WHERE report_date = :reportDate
                """;
        jdbc.update(sql, new MapSqlParameterSource()
                .addValue("reportDate", reportDate)
                .addValue("storageKey", storageKey)
                .addValue("generatedAt", Timestamp.from(generatedAt)));
    }

    @Override
    public void markFailed(LocalDate reportDate, String lastError) {
        String sql = """
                UPDATE daily_report_runs
                SET status = 'FAILED',
                    last_error = :lastError,
                    updated_at = NOW()
                WHERE report_date = :reportDate
                """;
        jdbc.update(sql, new MapSqlParameterSource()
                .addValue("reportDate", reportDate)
                .addValue("lastError", lastError));
    }

    @Override
    public List<DailyReportRun> findExpiredFiles(Instant cutoff) {
        return jdbc.query("""
                SELECT * FROM daily_report_runs
                WHERE status = 'GENERATED'
                  AND storage_key IS NOT NULL
                  AND file_deleted_at IS NULL
                  AND generated_at < :cutoff
                ORDER BY report_date ASC
                """, new MapSqlParameterSource("cutoff", Timestamp.from(cutoff)), this::mapRow);
    }

    @Override
    public void markFileDeleted(LocalDate reportDate, Instant deletedAt) {
        jdbc.update("""
                UPDATE daily_report_runs
                SET file_deleted_at = :deletedAt, updated_at = :deletedAt
                WHERE report_date = :reportDate
                """, new MapSqlParameterSource()
                .addValue("reportDate", reportDate)
                .addValue("deletedAt", Timestamp.from(deletedAt)));
    }

    private DailyReportRun mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new DailyReportRun(
                rs.getObject("id", UUID.class),
                rs.getObject("report_date", LocalDate.class),
                DailyReportRunStatus.valueOf(rs.getString("status")),
                rs.getInt("attempt_count"),
                rs.getString("last_error"),
                rs.getString("storage_key"),
                toInstant(rs.getTimestamp("generated_at")),
                toInstant(rs.getTimestamp("file_deleted_at")),
                toInstant(rs.getTimestamp("created_at")),
                toInstant(rs.getTimestamp("updated_at")));
    }

    private static Instant toInstant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }
}
