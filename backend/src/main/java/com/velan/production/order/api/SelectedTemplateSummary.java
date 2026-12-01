package com.velan.production.order.api;

import java.util.UUID;

public record SelectedTemplateSummary(
        UUID templateId,
        String templateCode,
        String templateName,
        long stepCount) {
}
