package com.velan.production.vendor.internal.domain;

import java.util.UUID;

public record CreateDcCommand(
        UUID scId,
        UUID scProductId,
        UUID snapshotStepId,
        UUID vendorId,
        String dcNumber,
        int quantitySent
) {
}
