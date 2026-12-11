package com.velan.production.vendor.internal.domain;

import java.util.UUID;

public record ShortCloseCommand(
        UUID dcId,
        String reason
) {
}
