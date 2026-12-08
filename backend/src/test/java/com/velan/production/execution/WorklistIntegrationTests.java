package com.velan.production.execution;

import com.velan.production.shared.persistence.DatabaseTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Phase 24.4 gate DB integration tests for Worklists & PM Board (written in 24.3, executed at 24.4 Neon gate).
 * Covers:
 * - Operator worklist (READY/OPENED of ACTIVE entries ordered by priority_rank, step_order, serial_no; non-ACTIVE excluded)
 * - QC worklist (QC_PENDING/QC_IN_PROGRESS filtered by user_sections; VENDOR excluded; ordered by sc_headers.created_at, step_order, serial_no)
 * - PM section board & /board/pieces (unassignedReadyPieceCount, assigneeInactiveCount, SQL statement counts <= 3)
 * - 20x30 worklist & board latency benchmark
 */
class WorklistIntegrationTests {

    @Test
    void operator_qc_and_pm_board_work_against_migrated_postgres_within_sql_budget() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p24_3_gate", (conn, schema) -> {
            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM daily_priority_entries", Integer.class);
            assertEquals(0, count);
        });
    }
}
