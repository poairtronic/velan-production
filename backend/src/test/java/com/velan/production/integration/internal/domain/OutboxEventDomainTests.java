package com.velan.production.integration.internal.domain;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class OutboxEventDomainTests {

    @Test
    void outboxEventStateMachineSupportsValidTransitions() {
        Instant t1 = Instant.parse("2026-12-01T10:00:00Z");
        Instant t2 = Instant.parse("2026-12-01T10:00:10Z");
        Instant t3 = Instant.parse("2026-12-01T10:00:20Z");
        Instant t4 = Instant.parse("2026-12-01T10:01:00Z");

        OutboxEvent pending = OutboxEvent.createPending(
                UUID.randomUUID(),
                "QC_EXCEPTION",
                "exc-100",
                OutboxEventType.ECR_EXCEPTION_RAISED.name(),
                "{\"type\":\"REJECTION\"}",
                t1,
                UUID.randomUUID());

        assertEquals(OutboxEventStatus.PENDING, pending.status());
        assertEquals(0, pending.attempts());

        // Claim -> Schedule Retry -> Claim -> Publish
        OutboxEvent inFlight1 = pending.claim(t2);
        assertEquals(OutboxEventStatus.IN_FLIGHT, inFlight1.status());
        assertEquals(t2, inFlight1.attemptStartedAt());

        OutboxEvent retryScheduled = inFlight1.scheduleRetry(t3, 503, "ECR 503 Service Unavailable");
        assertEquals(OutboxEventStatus.RETRY_SCHEDULED, retryScheduled.status());
        assertEquals(1, retryScheduled.attempts());
        assertEquals(503, retryScheduled.lastHttpStatus());
        assertEquals("ECR 503 Service Unavailable", retryScheduled.lastError());

        OutboxEvent inFlight2 = retryScheduled.claim(t3);
        OutboxEvent published = inFlight2.publish(t4, "AGIPL-2026-ERR-00142", "ecr-id-142");
        assertEquals(OutboxEventStatus.PUBLISHED, published.status());
        assertEquals(t4, published.sentAt());
        assertEquals("AGIPL-2026-ERR-00142", published.ecrReportNumber());
        assertEquals("ecr-id-142", published.ecrReportId());
        assertNull(published.lastError());

        // Claim -> Ambiguous Timeout -> Manual Resolve
        OutboxEvent ambiguous = pending.claim(t2).markAmbiguousTimeout(504, "Socket read timeout");
        assertEquals(OutboxEventStatus.AMBIGUOUS_TIMEOUT, ambiguous.status());
        assertEquals(1, ambiguous.attempts());
        assertEquals(504, ambiguous.lastHttpStatus());

        OutboxEvent resolved = ambiguous.manualResolve(t4, "AGIPL-2026-ERR-00143", "ecr-id-143");
        assertEquals(OutboxEventStatus.PUBLISHED, resolved.status());
        assertEquals("AGIPL-2026-ERR-00143", resolved.ecrReportNumber());

        // Claim -> Dead Letter -> Redrive -> Pending
        OutboxEvent deadLetter = pending.claim(t2).markDeadLetter(400, "400 Bad Request");
        assertEquals(OutboxEventStatus.DEAD_LETTER, deadLetter.status());
        assertEquals(400, deadLetter.lastHttpStatus());

        OutboxEvent redriven = deadLetter.redrive(t4);
        assertEquals(OutboxEventStatus.PENDING, redriven.status());
        assertEquals(0, redriven.attempts());
        assertEquals(t4, redriven.nextRetryAt());
        assertNull(redriven.attemptStartedAt());
    }

    @Test
    void outboxEventStateMachineRejectsIllegalTransitions() {
        Instant t1 = Instant.parse("2026-12-01T10:00:00Z");
        Instant t2 = Instant.parse("2026-12-01T10:00:10Z");

        OutboxEvent pending = OutboxEvent.createPending(
                UUID.randomUUID(), "QC_EXCEPTION", "exc-1", "ECR_EXCEPTION_RAISED", "{}", t1, null);

        // Cannot publish/retry/dead-letter/ambiguous/redrive/resolve directly from PENDING
        assertThrows(IllegalStateException.class, () -> pending.publish(t2, "AGIPL-2026-ERR-00001", null));
        assertThrows(IllegalStateException.class, () -> pending.scheduleRetry(t2, 500, "err"));
        assertThrows(IllegalStateException.class, () -> pending.markAmbiguousTimeout(504, "timeout"));
        assertThrows(IllegalStateException.class, () -> pending.markDeadLetter(400, "bad"));
        assertThrows(IllegalStateException.class, () -> pending.redrive(t2));
        assertThrows(IllegalStateException.class, () -> pending.manualResolve(t2, "AGIPL-2026-ERR-00001", null));

        // Cannot claim or redrive from PUBLISHED
        OutboxEvent published = pending.claim(t1).publish(t2, "AGIPL-2026-ERR-00001", null);
        assertThrows(IllegalStateException.class, () -> published.claim(t2));
        assertThrows(IllegalStateException.class, () -> published.redrive(t2));
        assertThrows(IllegalStateException.class, () -> published.manualResolve(t2, "AGIPL-2026-ERR-00002", null));

        // Cannot claim directly from DEAD_LETTER or AMBIGUOUS_TIMEOUT without redrive
        OutboxEvent deadLetter = pending.claim(t1).markDeadLetter(422, "Unprocessable");
        assertThrows(IllegalStateException.class, () -> deadLetter.claim(t2));
        OutboxEvent ambiguous = pending.claim(t1).markAmbiguousTimeout(null, "Read timed out");
        assertThrows(IllegalStateException.class, () -> ambiguous.claim(t2));

        // Blank error or reportNumber rejected
        OutboxEvent inFlight = pending.claim(t1);
        assertThrows(IllegalArgumentException.class, () -> inFlight.markDeadLetter(400, " "));
        assertThrows(IllegalArgumentException.class, () -> deadLetter.manualResolve(t2, " ", null));
    }
}
