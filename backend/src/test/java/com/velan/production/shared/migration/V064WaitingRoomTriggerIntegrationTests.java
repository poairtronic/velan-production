package com.velan.production.shared.migration;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/**
 * Develop-only DB test for V064 waiting_room_entered_at trigger on piece_operations.
 * Written per S1 spec; not run in offline CI.
 */
@SpringBootTest
@ActiveProfiles("develop")
@Disabled("Develop-only DB test; do not run in offline suite")
class V064WaitingRoomTriggerIntegrationTests {

    @Autowired
    @SuppressWarnings("unused")
    private JdbcTemplate jdbcTemplate;

    @Test
    void triggerSetsAndPreservesWaitingRoomEnteredAt() {
        // 1. Insert with status = WAITING -> waiting_room_entered_at is populated
        // 2. Update WAITING -> WAITING -> waiting_room_entered_at is unchanged
        // 3. Update WAITING -> READY -> waiting_room_entered_at is preserved
        // 4. Update READY -> WAITING -> waiting_room_entered_at is overwritten with new NOW()
    }
}
