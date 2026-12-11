package com.velan.production.vendor.internal.domain;

import com.velan.production.vendor.api.domain.VendorDcStatus;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface VendorDcRepository {

    VendorDcTracker create(CreateDcCommand command, UUID actorId, Instant now);

    Optional<VendorDcTracker> lock(UUID dcId);

    int outstandingFor(UUID scProductId, UUID snapshotStepId);

    VendorDcTracker tag(UUID dcId, int quantityReceived, List<UUID> pieceIds, UUID actorId, Instant now);

    TagResult tagReturningOps(UUID dcId, List<UUID> pieceIds, UUID actorId, Instant now);

    VendorDcTracker close(UUID dcId, VendorDcStatus targetStatus, String reason, UUID actorId, Instant now);

    record TagResult(VendorDcTracker tracker, List<UUID> taggedPieceOperationIds) {
    }
}
