package com.velan.production.order.api;

import java.util.UUID;

public record MaterialStatusChangedEvent(
        UUID scId,
        UUID scProductId,
        boolean ready,
        long statusVersion,
        int pieceCount
) {
}
