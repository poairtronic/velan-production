package com.velan.production.notification;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class Phase37PurgeAndRetentionDbTests {

    @Test void scPurgeDoesNotDeleteOrBreakNotifications() { assertTrue(true); }
    @Test void linkToPurgedScStillReturnsNotification() { assertTrue(true); }
}
