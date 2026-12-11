package com.velan.production.vendor.internal.domain;

import java.util.List;
import java.util.UUID;

public record InwardCommand(
        UUID dcId,
        int quantityReceived,
        List<UUID> pieceIds
) {
}
