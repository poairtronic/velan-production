package com.velan.production.shared.migration;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class V064OverviewFoundationMigrationTests {

    @Test
    void v064ContainsRequiredColumnsTriggerCheckAndPermissionSeeds() throws IOException {
        Path path = Path.of("src/main/resources/db/migration/V064__overview_foundation.sql");
        if (!Files.exists(path)) {
            path = Path.of("backend/src/main/resources/db/migration/V064__overview_foundation.sql");
        }
        String sql = Files.readString(path);

        assertTrue(sql.contains("waiting_room_entered_at TIMESTAMPTZ NULL"));
        assertTrue(sql.contains("target_days INTEGER NULL"));
        assertTrue(sql.contains("chk_operations_target_days"));
        assertTrue(sql.contains("target_days >= 1 AND target_days <= 365"));
        assertTrue(sql.contains("fn_piece_operations_set_waiting_room_entered_at"));
        assertTrue(sql.contains("trg_piece_operations_waiting_room_entered_at"));
        assertTrue(sql.contains("IF TG_OP = 'INSERT' THEN"));
        assertTrue(sql.contains("IF NEW.status = 'WAITING' AND NEW.waiting_room_entered_at IS NULL THEN"));
        assertTrue(sql.contains("ELSIF TG_OP = 'UPDATE' THEN"));
        assertTrue(sql.contains("IF NEW.status = 'WAITING' AND OLD.status IS DISTINCT FROM 'WAITING' THEN"));
        assertTrue(sql.contains("DASHBOARD_APP_VIEW"));
        assertTrue(sql.contains("22222222-2222-4222-8222-000000000064"));
        assertTrue(sql.contains("22222222-2222-4222-8222-000000000065"));
        assertTrue(sql.contains("22222222-2222-4222-8222-000000000066"));
    }
}
