package com.velan.production.engineering.api;

import java.util.UUID;

public record OperationTemplateUsageResponse(
        UUID id,
        String code,
        String name,
        boolean active) {
}
