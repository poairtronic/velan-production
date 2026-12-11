package com.velan.production.vendor.api;

import java.util.UUID;

/**
 * Skeleton port for the Phase 35 RM {@code VENDOR_DC} inbox consumer (implemented in 35.4).
 */
public interface RmVendorDcConsumerPort {

    record ConsumeBatchReport(int scanned, int consumed, int attentionRaised, int ignored, int failed) {
    }

    ConsumeBatchReport consumePendingBatch(int maxEvents);

    boolean reEvaluateAttentionItem(UUID attentionId, UUID actorId);
}
