package com.velan.production.integration.internal.domain;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class RmConnectorDomainTests {

    @Test
    void inboxEventTransitionsAndValidation() {
        Instant t1 = Instant.parse("2026-12-01T10:00:00Z");
        Instant t2 = Instant.parse("2026-12-01T10:05:00Z");
        String hash = "a".repeat(64);

        RmInboxEvent pending = RmInboxEvent.createPending(
                UUID.randomUUID(),
                RmEntityType.SC,
                "rm-sc-1",
                "SC-100",
                hash,
                "{\"scNumber\":\"SC-100\"}",
                null,
                t1);

        assertEquals(RmInboxEventStatus.PENDING, pending.status());
        assertEquals(t1, pending.firstSeenAt());
        assertEquals(t1, pending.lastSeenAt());
        assertNull(pending.consumedAt());

        RmInboxEvent seen = pending.touchSeen(t2);
        assertEquals(t2, seen.lastSeenAt());

        RmInboxEvent consumed = seen.markConsumed(t2);
        assertEquals(RmInboxEventStatus.CONSUMED, consumed.status());
        assertEquals(t2, consumed.consumedAt());

        RmInboxEvent ignored = pending.markIgnored();
        assertEquals(RmInboxEventStatus.IGNORED, ignored.status());

        RmInboxEvent failed = pending.markFailed("Mapping error");
        assertEquals(RmInboxEventStatus.FAILED, failed.status());
        assertEquals("Mapping error", failed.errorMessage());

        assertThrows(IllegalArgumentException.class, () -> pending.markFailed(" "));
        assertThrows(IllegalArgumentException.class, () -> RmInboxEvent.createPending(
                UUID.randomUUID(), RmEntityType.SC, "ext", "SC", "bad", "{}", null, t1));
    }

    @Test
    void syncCursorAndSyncRunLifecycle() {
        Instant t1 = Instant.parse("2026-12-01T10:00:00Z");
        Instant t2 = Instant.parse("2026-12-01T10:00:02Z");

        RmSyncCursor cursor = new RmSyncCursor(RmEntityType.VENDOR_DC, null, null);
        RmSyncCursor advanced = cursor.advance(t2, t2);
        assertEquals(t2, advanced.lastCursor());
        assertEquals(t2, advanced.lastSuccessAt());

        RmSyncRun started = RmSyncRun.start(
                UUID.randomUUID(), "RM_POLL", t1, null, RmSyncTriggerType.MANUAL, UUID.randomUUID(), null);
        assertEquals(RmSyncStatus.STARTED, started.status());
        assertEquals(RmSyncTriggerType.MANUAL, started.triggerType());

        RmSyncRun succeeded = started.completeSuccess(t2, 10, 4, t2, 2000L);
        assertEquals(RmSyncStatus.SUCCESS, succeeded.status());
        assertEquals(10, succeeded.recordsRead());
        assertEquals(4, succeeded.recordsWritten());
        assertEquals(2000L, succeeded.durationMs());

        RmSyncRun failed = started.completeFailed(t2, 3, 0, "RM 503", 1500L);
        assertEquals(RmSyncStatus.FAILED, failed.status());
        assertEquals("RM 503", failed.errorMessage());
        assertNull(failed.cursorAfter());
    }
}
