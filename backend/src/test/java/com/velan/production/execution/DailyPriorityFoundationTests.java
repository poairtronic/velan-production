package com.velan.production.execution;

import com.velan.production.execution.internal.domain.DailyPriorityEntry;
import com.velan.production.execution.internal.domain.DailyPriorityStatus;
import com.velan.production.shared.security.PermissionCatalog;
import com.velan.production.shared.security.domain.AppModule;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DailyPriorityFoundationTests {

    private static final Path V031_PATH = Path.of("src/main/resources/db/migration/V031__daily_priority_foundation.sql");

    @Test
    void v031_status_constraint_matches_daily_priority_status_enum() throws IOException {
        String sql = Files.readString(V031_PATH);
        Matcher m = Pattern.compile("chk_dpe_status\\s+CHECK\\s*\\(\\s*status\\s+IN\\s*\\(([^)]+)\\)")
                .matcher(sql);
        assertTrue(m.find(), "chk_dpe_status CHECK constraint must exist in V031");

        Set<String> sqlStatuses = Arrays.stream(m.group(1).split(","))
                .map(s -> s.trim().replace("'", ""))
                .collect(Collectors.toSet());

        Set<String> enumStatuses = Arrays.stream(DailyPriorityStatus.values())
                .map(s -> s.name())
                .collect(Collectors.toSet());

        assertEquals(enumStatuses, sqlStatuses, "DailyPriorityStatus enum must match V031 chk_dpe_status");
    }

    @Test
    void v031_contains_required_constraints_indexes_and_purge_sc() throws IOException {
        String sql = Files.readString(V031_PATH);
        assertTrue(sql.contains("CREATE TABLE daily_priority_entries"), "table must be created");
        assertTrue(sql.contains("VARCHAR(200)"), "pm_note must be max 200");
        assertTrue(sql.contains("char_length(btrim(removal_reason)) > 10"), "removal_reason > 10 check");
        assertTrue(sql.contains("uq_dpe_active_date_operator_rank"), "active unique rank index");
        assertTrue(sql.contains("uq_dpe_active_date_operator_step"), "active unique step index");
        assertTrue(sql.contains("idx_dpe_date_operator_status"), "date+operator lookup index");
        assertTrue(sql.contains("idx_dpe_sc_product_status"), "sc_product lookup index");
        assertTrue(sql.contains("DELETE FROM daily_priority_entries WHERE sc_id = p_sc_id"),
                "purge_sc must delete daily_priority_entries");
    }

    @Test
    void domain_validates_rank_target_note_and_reason_rules() {
        Instant now = Instant.now();
        UUID id = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID prodId = UUID.randomUUID();
        UUID stepId = UUID.randomUUID();
        UUID opId = UUID.randomUUID();
        UUID operatorId = UUID.randomUUID();
        UUID pmId = UUID.randomUUID();
        LocalDate date = LocalDate.of(2026, 12, 8);

        DailyPriorityEntry valid = new DailyPriorityEntry(
                id, scId, prodId, stepId, opId, operatorId,
                date, 1, 10, "Urgent batch", DailyPriorityStatus.ACTIVE,
                null, null, null, null, null, pmId, null, 0L, now, now);
        assertEquals(DailyPriorityStatus.ACTIVE, valid.status());

        assertThrows(IllegalArgumentException.class, () -> DailyPriorityEntry.validateRank(0));
        assertThrows(IllegalArgumentException.class, () -> DailyPriorityEntry.validateTargetQuantity(0));
        assertThrows(IllegalArgumentException.class, () -> DailyPriorityEntry.validatePmNote("x".repeat(201)));
        assertThrows(IllegalArgumentException.class, () -> DailyPriorityEntry.validateRemovalReason("  short  "));
        assertThrows(IllegalArgumentException.class, () -> DailyPriorityEntry.validateClosedReason("   "));
    }

    @Test
    void planning_permissions_exist_under_planning_module() {
        var manage = PermissionCatalog.findPermission("PLANNING_MANAGE").orElseThrow();
        var view = PermissionCatalog.findPermission("PLANNING_VIEW").orElseThrow();
        assertEquals(AppModule.PLANNING, manage.module());
        assertEquals(AppModule.PLANNING, view.module());
    }
}
