package com.velan.production.execution.internal.application;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PackingRepository {

    UUID insertPackingRecord(UUID scId, String packingNumber, UUID createdBy, Instant createdAt);

    void insertPackingItem(UUID packingId, UUID setDefinitionId, int packedSetQty);

    Optional<PackingRecordRow> findAndLockPackingRecord(UUID packingId);

    List<PackingRecordRow> findByScId(UUID scId);

    List<PackingItemRow> findItemsByPackingId(UUID packingId);

    int findCompletedSetQty(UUID scId, UUID setDefinitionId);

    int sumActivePackedQtyForSet(UUID setDefinitionId, UUID excludePackingId);

    boolean confirmPackingRecord(UUID packingId, UUID confirmedBy, Instant confirmedAt, long expectedVersion);

    boolean areAllScSetsConfirmedPacked(UUID scId);

    record PackingRecordRow(
            UUID id,
            UUID scId,
            String packingNumber,
            String status,
            UUID createdBy,
            Instant createdAt,
            UUID confirmedBy,
            Instant confirmedAt,
            long version
    ) {}

    record PackingItemRow(UUID id, UUID packingId, UUID setDefinitionId, int packedSetQty) {}
}
