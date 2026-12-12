package com.velan.production.integration.api;

import java.util.UUID;

public record EcrDeliveryFailedEvent(
        UUID outboxEventId,
        String targetStatus,
        UUID scId
) {
}
