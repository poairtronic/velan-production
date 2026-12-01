package com.velan.production.integration.internal.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable domain representation of a deduplicated RM inbox event (`rm_inbox_events`).
 */
public record RmInboxEvent(
        UUID id,
        RmEntityType entityType,
        String externalId,
        String externalRef,
        String payloadHash,
        String normalizedPayloadJson,
        String rawPayloadJson,
        RmInboxEventStatus status,
        Instant firstSeenAt,
        Instant lastSeenAt,
        Instant consumedAt,
        String errorMessage) {

    public RmInboxEvent {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(entityType, "entityType must not be null");
        if (externalId == null || externalId.isBlank()) {
            throw new IllegalArgumentException("externalId must not be blank");
        }
        if (payloadHash == null || payloadHash.length() != 64) {
            throw new IllegalArgumentException("payloadHash must be a 64-character SHA-256 hex digest");
        }
        if (normalizedPayloadJson == null || normalizedPayloadJson.isBlank()) {
            throw new IllegalArgumentException("normalizedPayloadJson must not be blank");
        }
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(firstSeenAt, "firstSeenAt must not be null");
        Objects.requireNonNull(lastSeenAt, "lastSeenAt must not be null");
    }

    public static RmInboxEvent createPending(
            UUID id,
            RmEntityType entityType,
            String externalId,
            String externalRef,
            String payloadHash,
            String normalizedPayloadJson,
            String rawPayloadJson,
            Instant now) {
        return new RmInboxEvent(
                id,
                entityType,
                externalId,
                externalRef,
                payloadHash,
                normalizedPayloadJson,
                rawPayloadJson,
                RmInboxEventStatus.PENDING,
                now,
                now,
                null,
                null);
    }

    public RmInboxEvent touchSeen(Instant seenAt) {
        return new RmInboxEvent(
                id,
                entityType,
                externalId,
                externalRef,
                payloadHash,
                normalizedPayloadJson,
                rawPayloadJson,
                status,
                firstSeenAt,
                Objects.requireNonNull(seenAt, "seenAt must not be null"),
                consumedAt,
                errorMessage);
    }

    public RmInboxEvent markConsumed(Instant consumedAt) {
        return new RmInboxEvent(
                id,
                entityType,
                externalId,
                externalRef,
                payloadHash,
                normalizedPayloadJson,
                rawPayloadJson,
                RmInboxEventStatus.CONSUMED,
                firstSeenAt,
                lastSeenAt,
                Objects.requireNonNull(consumedAt, "consumedAt must not be null"),
                null);
    }

    public RmInboxEvent markIgnored() {
        return new RmInboxEvent(
                id,
                entityType,
                externalId,
                externalRef,
                payloadHash,
                normalizedPayloadJson,
                rawPayloadJson,
                RmInboxEventStatus.IGNORED,
                firstSeenAt,
                lastSeenAt,
                consumedAt,
                errorMessage);
    }

    public RmInboxEvent markFailed(String reason) {
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("reason must not be blank");
        }
        return new RmInboxEvent(
                id,
                entityType,
                externalId,
                externalRef,
                payloadHash,
                normalizedPayloadJson,
                rawPayloadJson,
                RmInboxEventStatus.FAILED,
                firstSeenAt,
                lastSeenAt,
                consumedAt,
                reason);
    }
}
