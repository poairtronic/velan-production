package com.velan.production.integration.internal.infrastructure;

import tools.jackson.databind.JsonNode;
import java.util.Objects;

/**
 * Pairs a normalized Production DTO with its raw RM JSON node so Part 13.5 can persist {@code raw_payload}.
 */
public record RmMappedItem<T>(T dto, JsonNode rawPayload) {

    public RmMappedItem {
        Objects.requireNonNull(dto, "dto must not be null");
        Objects.requireNonNull(rawPayload, "rawPayload must not be null");
    }
}
