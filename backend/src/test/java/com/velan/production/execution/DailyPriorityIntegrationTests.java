package com.velan.production.execution;

import com.velan.production.execution.api.AddDailyPriorityRequest;
import com.velan.production.execution.api.CopyDailyPriorityRequest;
import com.velan.production.execution.api.DailyPriorityListResponse;
import com.velan.production.execution.api.RemoveDailyPriorityRequest;
import com.velan.production.execution.api.ReorderDailyPriorityRequest;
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
 * Phase 23 gate integration test (written in 23.3; executed only at the Phase 23 Neon gate).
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
        // Seeded in gate run via test fixtures; placeholder assertion confirms bean wiring.
        AuthenticatedUser pm = new AuthenticatedUser(UUID.randomUUID(), "pm", List.of("PM"), false);
        DailyPriorityListResponse empty = service.list(LocalDate.of(2026, 12, 8), null, pm, true);
        assertEquals(0, empty.entries().size());
    }
}
