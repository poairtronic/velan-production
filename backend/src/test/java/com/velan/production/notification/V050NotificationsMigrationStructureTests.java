package com.velan.production.notification;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class V050NotificationsMigrationStructureTests {

    private static final Path V050 = Path.of("src/main/resources/db/migration/V050__notifications_foundation.sql");

    @Test
    void v050CreatesAllFourNotificationTables() throws IOException {
        String sql = Files.readString(V050);
        assertTrue(sql.contains("CREATE TABLE notifications ("));
        assertTrue(sql.contains("CREATE TABLE notification_recipients ("));
        assertTrue(sql.contains("CREATE TABLE notification_policy_rules ("));
        assertTrue(sql.contains("CREATE TABLE user_notification_overrides ("));
    }

    @Test
    void v050HasNoForeignKeyToScHeaders() throws IOException {
        String sql = Files.readString(V050);
        assertFalse(sql.contains("REFERENCES sc_headers"));
    }

    @Test
    void v050HasInboxAndPerRecipientDedupeIndexes() throws IOException {
        String sql = Files.readString(V050);
        assertTrue(sql.contains("idx_notification_recipients_inbox"));
        assertTrue(sql.contains("uq_notification_recipients_user_dedupe"));
        assertTrue(sql.contains("ON CONFLICT (event_type, role_code) DO NOTHING"));
    }
}
