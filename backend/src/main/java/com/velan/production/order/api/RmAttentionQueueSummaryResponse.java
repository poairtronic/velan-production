package com.velan.production.order.api;

import java.util.Map;

public record RmAttentionQueueSummaryResponse(
        long totalOpen,
        Map<String, Long> bySeverity,
        Map<String, Long> byReasonCode) {
}
