package com.velan.production.engineering.internal.domain;

import java.util.UUID;

public record OperationTemplateUsageRecord(
        UUID id,
        String code,
        String name,
        boolean active) {
}
