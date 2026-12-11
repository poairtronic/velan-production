package com.velan.production.integration.api;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Port exposing pending {@code VENDOR_DC} inbox events, feature-flag state, and cutover timestamp
 * from {@code integration} to {@code vendor} (Phase 35.4).
 */
public interface RmVendorDcInboxPort {

    record PendingVendorDcEvent(
            UUID id,
            String externalId,
            String externalRef,
            String payloadHash,
            String normalizedPayloadJson,
            int retryCount,
            Instant firstSeenAt) {
    }

    record CutoverState(Instant cutoverAt, boolean initializedNow) {
    }

    boolean isVendorDcLive();

    CutoverState getOrInitVendorDcCutoverAt(Instant now);

    List<PendingVendorDcEvent> loadPendingVendorDcEvents(int limit);

    Optional<VendorReturnNotice> parseVendorReturnNotice(String normalizedPayloadJson);

    void markConsumedBatch(List<UUID> eventIds, Instant consumedAt);

    void markIgnored(UUID eventId, String reason, Instant ignoredAt);

    void markFailedOrRetry(UUID eventId, int currentRetryCount, String errorMessage, int maxRetries, Instant failedAt);
}
