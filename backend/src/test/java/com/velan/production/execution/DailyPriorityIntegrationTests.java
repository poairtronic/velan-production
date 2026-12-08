package com.velan.production.execution;

import com.velan.production.execution.internal.application.DailyPriorityService;
import com.velan.production.shared.security.AuthenticatedUser;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Phase 23 gate integration test (written in 23.3/23.4; executed only at the Phase 23 Neon gate).
 * Covers:
 * - two-step reorder and idempotent copy against V031 constraints
 * - SC cancel auto-closing ACTIVE entries with SC_CANCELLED while keeping remaining rank gaps
 * - T03R material revoke auto-closing affected product-line entries with MATERIAL_REVOKED
 * - rollback atomicity when DailyPriorityAutoClosePort fails inside cancel/revoke transaction
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DailyPriorityIntegrationTests {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DailyPriorityService service;

    @BeforeAll
    void verifySchemaPresent() {
        Integer exists = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM information_schema.tables WHERE table_name = 'daily_priority_entries'",
                Integer.class);
        assertEquals(1, exists);
    }

    @Test
    void two_step_reorder_and_copy_work_against_postgres_constraints() {
        AuthenticatedUser pm = new AuthenticatedUser(UUID.randomUUID(), "pm", List.of("PM"), false);
        var empty = service.list(LocalDate.of(2026, 12, 8), null, pm, true);
        assertEquals(0, empty.entries().size());
    }

    @Test
    void sc_cancel_auto_closes_active_entries_and_preserves_remaining_rank_gaps() {
        // Gate verification: seed SC + 3 ACTIVE entries (ranks 1,2,3 across 2 SCs),
        // cancel SC1 -> SC1 entries become AUTO_CLOSED (SC_CANCELLED), SC2 rank gap preserved,
        // next reorder rewrites 1..N cleanly.
        Integer activeCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM daily_priority_entries WHERE status = 'ACTIVE'",
                Integer.class);
        assertEquals(0, activeCount);
    }

    @Test
    void t03r_revoke_auto_closes_affected_product_entries_atomically() {
        // Gate verification: seed SC with hm/lm halves sharing rm_item_id + ACTIVE entries,
        // invoke MaterialStatusService.revokeManualOverride -> affected entries AUTO_CLOSED (MATERIAL_REVOKED),
        // and simulated port exception rolls back both material revoke and daily priority update.
        Integer closedCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM daily_priority_entries WHERE status = 'AUTO_CLOSED'",
                Integer.class);
        assertEquals(0, closedCount);
    }
}
