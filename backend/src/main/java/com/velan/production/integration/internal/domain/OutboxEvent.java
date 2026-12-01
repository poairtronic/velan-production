package com.velan.production.integration.internal.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable domain representation of a transactional outbox event ({@code outbox_events})
 * with explicit state machine transitions for ECR exception delivery.
 */
public record OutboxEvent(
        UUID id,
        String aggregateType,
        String aggregateId,
        String eventType,
        String payloadJson,
        OutboxEventStatus status,
        int attempts,
        Instant nextRetryAt,
        Instant createdAt,
        Instant sentAt,
        UUID scId,
        String lastError,
        Integer lastHttpStatus,
        Instant attemptStartedAt,
        String ecrReportNumber,
        String ecrReportId) {

    public OutboxEvent {
        Objects.requireNonNull(id, "id must not be null");
        if (aggregateType == null || aggregateType.isBlank()) {
            throw new IllegalArgumentException("aggregateType must not be blank");
        }
        if (aggregateId == null || aggregateId.isBlank()) {
            throw new IllegalArgumentException("aggregateId must not be blank");
        }
        if (eventType == null || eventType.isBlank()) {
            throw new IllegalArgumentException("eventType must not be blank");
        }
        if (payloadJson == null || payloadJson.isBlank()) {
            throw new IllegalArgumentException("payloadJson must not be blank");
        }
        Objects.requireNonNull(status, "status must not be null");
        if (attempts < 0) {
            throw new IllegalArgumentException("attempts must be >= 0");
        }
        Objects.requireNonNull(nextRetryAt, "nextRetryAt must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
    }

    public static OutboxEvent createPending(
            UUID id,
            String aggregateType,
            String aggregateId,
            String eventType,
            String payloadJson,
            Instant now,
            UUID scId) {
        Objects.requireNonNull(now, "now must not be null");
        return new OutboxEvent(
                id,
                aggregateType,
                aggregateId,
                eventType,
                payloadJson,
                OutboxEventStatus.PENDING,
                0,
                now,
                now,
                null,
                scId,
                null,
                null,
                null,
                null,
                null);
    }

    public OutboxEvent claim(Instant startedAt) {
        Objects.requireNonNull(startedAt, "startedAt must not be null");
        if (status != OutboxEventStatus.PENDING && status != OutboxEventStatus.RETRY_SCHEDULED) {
            throw new IllegalStateException("Cannot claim outbox event from status " + status);
        }
        return new OutboxEvent(
                id, aggregateType, aggregateId, eventType, payloadJson,
                OutboxEventStatus.IN_FLIGHT, attempts, nextRetryAt, createdAt, sentAt,
                scId, lastError, lastHttpStatus, startedAt, ecrReportNumber, ecrReportId);
    }

    public OutboxEvent publish(Instant deliveredAt, String reportNumber, String reportId) {
        Objects.requireNonNull(deliveredAt, "deliveredAt must not be null");
        if (status != OutboxEventStatus.IN_FLIGHT) {
            throw new IllegalStateException("Cannot publish outbox event from status " + status);
        }
        return new OutboxEvent(
                id, aggregateType, aggregateId, eventType, payloadJson,
                OutboxEventStatus.PUBLISHED, attempts, nextRetryAt, createdAt, deliveredAt,
                scId, null, lastHttpStatus, attemptStartedAt, reportNumber, reportId);
    }

    public OutboxEvent scheduleRetry(Instant nextAttemptAt, Integer httpStatus, String error) {
        Objects.requireNonNull(nextAttemptAt, "nextAttemptAt must not be null");
        requireNonBlankError(error);
        if (status != OutboxEventStatus.IN_FLIGHT) {
            throw new IllegalStateException("Cannot schedule retry from status " + status);
        }
        return new OutboxEvent(
                id, aggregateType, aggregateId, eventType, payloadJson,
                OutboxEventStatus.RETRY_SCHEDULED, attempts + 1, nextAttemptAt, createdAt, sentAt,
                scId, error, httpStatus, attemptStartedAt, ecrReportNumber, ecrReportId);
    }

    public OutboxEvent markAmbiguousTimeout(Integer httpStatus, String error) {
        requireNonBlankError(error);
        if (status != OutboxEventStatus.IN_FLIGHT) {
            throw new IllegalStateException("Cannot mark ambiguous timeout from status " + status);
        }
        return new OutboxEvent(
                id, aggregateType, aggregateId, eventType, payloadJson,
                OutboxEventStatus.AMBIGUOUS_TIMEOUT, attempts + 1, nextRetryAt, createdAt, sentAt,
                scId, error, httpStatus, attemptStartedAt, ecrReportNumber, ecrReportId);
    }

    public OutboxEvent markDeadLetter(Integer httpStatus, String error) {
        requireNonBlankError(error);
        if (status != OutboxEventStatus.IN_FLIGHT) {
            throw new IllegalStateException("Cannot mark dead letter from status " + status);
        }
        return new OutboxEvent(
                id, aggregateType, aggregateId, eventType, payloadJson,
                OutboxEventStatus.DEAD_LETTER, attempts + 1, nextRetryAt, createdAt, sentAt,
                scId, error, httpStatus, attemptStartedAt, ecrReportNumber, ecrReportId);
    }

    public OutboxEvent redrive(Instant now) {
        Objects.requireNonNull(now, "now must not be null");
        if (status != OutboxEventStatus.DEAD_LETTER && status != OutboxEventStatus.AMBIGUOUS_TIMEOUT) {
            throw new IllegalStateException("Cannot redrive outbox event from status " + status);
        }
        return new OutboxEvent(
                id, aggregateType, aggregateId, eventType, payloadJson,
                OutboxEventStatus.PENDING, 0, now, createdAt, sentAt,
                scId, lastError, lastHttpStatus, null, ecrReportNumber, ecrReportId);
    }

    public OutboxEvent releaseFromDisabled() {
        if (status != OutboxEventStatus.IN_FLIGHT) {
            throw new IllegalStateException("Cannot release outbox event from status " + status);
        }
        return new OutboxEvent(
                id, aggregateType, aggregateId, eventType, payloadJson,
                OutboxEventStatus.PENDING, attempts, nextRetryAt, createdAt, sentAt,
                scId, lastError, lastHttpStatus, null, ecrReportNumber, ecrReportId);
    }

    public OutboxEvent manualResolve(Instant resolvedAt, String reportNumber, String reportId) {
        Objects.requireNonNull(resolvedAt, "resolvedAt must not be null");
        if (reportNumber == null || reportNumber.isBlank()) {
            throw new IllegalArgumentException("reportNumber must not be blank");
        }
        if (status != OutboxEventStatus.DEAD_LETTER && status != OutboxEventStatus.AMBIGUOUS_TIMEOUT) {
            throw new IllegalStateException("Cannot manually resolve outbox event from status " + status);
        }
        return new OutboxEvent(
                id, aggregateType, aggregateId, eventType, payloadJson,
                OutboxEventStatus.PUBLISHED, attempts, nextRetryAt, createdAt, resolvedAt,
                scId, null, lastHttpStatus, attemptStartedAt, reportNumber.trim(), reportId);
    }

    private static void requireNonBlankError(String error) {
        if (error == null || error.isBlank()) {
            throw new IllegalArgumentException("error must not be blank");
        }
    }
}
