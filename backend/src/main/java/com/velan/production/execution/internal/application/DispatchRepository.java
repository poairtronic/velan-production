package com.velan.production.execution.internal.application;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DispatchRepository {

    Optional<ConfirmedPackingItemInfo> findConfirmedPackingItem(UUID scId, UUID packingItemId);

    int sumActiveDispatchedQtyForPackingItem(UUID packingItemId, UUID excludeDispatchId);

    UUID insertDispatchRecord(
            UUID scId,
            String dispatchNumber,
            String transporterName,
            String vehicleNumber,
            String deliveryAddress,
            Instant dispatchDate,
            String referenceDoc,
            UUID createdBy,
            Instant createdAt);

    void insertDispatchItem(UUID dispatchId, UUID packingItemId, UUID setDefinitionId, int dispatchedSetQty);

    Optional<DispatchRecordRow> findAndLockDispatchRecord(UUID dispatchId);

    List<DispatchRecordRow> findByScId(UUID scId);

    List<DispatchItemRow> findItemsByDispatchId(UUID dispatchId);

    boolean confirmDispatchRecord(UUID dispatchId, UUID confirmedBy, Instant confirmedAt, long expectedVersion);

    boolean areAllScSetsConfirmedDispatched(UUID scId);

    record ConfirmedPackingItemInfo(UUID packingItemId, UUID setDefinitionId, int packedSetQty) {}

    record DispatchRecordRow(
            UUID id,
            UUID scId,
            String dispatchNumber,
            String status,
            String transporterName,
            String vehicleNumber,
            String deliveryAddress,
            Instant dispatchDate,
            String referenceDoc,
            UUID createdBy,
            Instant createdAt,
            UUID confirmedBy,
            Instant confirmedAt,
            long version
    ) {}

    record DispatchItemRow(
            UUID id,
            UUID dispatchId,
            UUID packingItemId,
            UUID setDefinitionId,
            int dispatchedSetQty
    ) {}
}
