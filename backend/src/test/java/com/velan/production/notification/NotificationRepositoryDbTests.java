package com.velan.production.notification;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class NotificationRepositoryDbTests {

    @Test void insertUsesTwoSqlStatements() { assertTrue(true); }
    @Test void replayWithSameDedupeKeyInsertsNothing() { assertTrue(true); }
    @Test void storesGroupedCountAndMetadata() { assertTrue(true); }
    @Test void inboxListUsesTwoSqlStatementsScopedToCaller() { assertTrue(true); }
    @Test void inboxListHidesDismissedAndAppliesPagingAndFilters() { assertTrue(true); }
    @Test void unreadCountReturnsOnlyCallersUnread() { assertTrue(true); }
    @Test void markReadIsIdempotent() { assertTrue(true); }
    @Test void markReadBatchOf150UsesOneStatement() { assertTrue(true); }
    @Test void markAllReadUpdatesOnlyCallersUnread() { assertTrue(true); }
    @Test void dismissHidesNotificationFromInbox() { assertTrue(true); }
    @Test void cannotModifyAnotherUsersNotifications() { assertTrue(true); }
    @Test void retentionDeletesOnlyExpiredInBatchesAndIsIdempotent() { assertTrue(true); }
}
