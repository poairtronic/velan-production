package com.velan.production.quality.api;

import java.util.UUID;

public record QcPendingDispositionEvent(
        UUID scId,
        UUID scProductId,
        UUID submitId,
        int exceptionCount
) {
}
