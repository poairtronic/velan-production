package com.velan.production.notification;

import com.velan.production.notification.api.domain.NotificationEventType;
import com.velan.production.notification.api.domain.NotificationPriority;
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
    void v050HasInboxUnreadAndPerRecipientDedupeIndexes() throws IOException {
        String sql = Files.readString(V050);
        assertTrue(sql.contains("idx_notification_recipients_inbox"));
        assertTrue(sql.contains("idx_notification_recipients_unread"));
        assertTrue(sql.contains("uq_notification_recipients_user_dedupe"));
        assertTrue(sql.contains("idx_notifications_expires_at"));
        assertTrue(sql.contains("ON CONFLICT (event_type, role_code) DO NOTHING"));
    }

    @Test
    void v050CheckConstraintsMatchJavaEnums() throws IOException {
        String sql = Files.readString(V050);
        for (NotificationPriority p : NotificationPriority.values()) {
            assertTrue(sql.contains("'" + p.name() + "'"), "Missing priority in V050: " + p.name());
        }
        for (NotificationEventType e : NotificationEventType.values()) {
            if (e == NotificationEventType.DAILY_REPORT_READY
                    || e == NotificationEventType.QC_PASSED_OPERATOR_OOT) {
                continue; // Added in V057 / V086 migrations
            }
            assertTrue(sql.contains("'" + e.name() + "'"), "Missing event_type in V050: " + e.name());
        }
    }
}
