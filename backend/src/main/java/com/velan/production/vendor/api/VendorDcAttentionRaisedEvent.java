package com.velan.production.vendor.api;

import java.util.UUID;

public record VendorDcAttentionRaisedEvent(
        UUID scId,
        UUID runId,
        int attentionCount
) {
}
