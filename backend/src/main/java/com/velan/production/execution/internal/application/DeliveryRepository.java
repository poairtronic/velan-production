package com.velan.production.execution.internal.application;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DeliveryRepository {

    Optional<ConfirmedDispatchItemInfo> findConfirmedDispatchItem(UUID scId, UUID dispatchItemId);

    int sumActiveDeliveredQtyForDispatchItem(UUID dispatchItemId, UUID excludeDeliveryId);

    UUID insertDeliveryRecord(
            UUID scId,
            String deliveryNumber,
            String receiverName,
            Instant receivedAt,
            String deliveryReference,
            String remarks,
            UUID createdBy,
            Instant createdAt);

    void insertDeliveryItem(UUID deliveryId, UUID dispatchItemId, UUID setDefinitionId, int deliveredSetQty);

    Optional<DeliveryRecordRow> findAndLockDeliveryRecord(UUID deliveryId);

    List<DeliveryRecordRow> findByScId(UUID scId);

    List<DeliveryItemRow> findItemsByDeliveryId(UUID deliveryId);

    boolean confirmDeliveryRecord(UUID deliveryId, UUID confirmedBy, Instant confirmedAt, long expectedVersion);

    boolean cancelDeliveryRecord(UUID deliveryId, long expectedVersion);

    boolean areAllScSetsConfirmedDelivered(UUID scId);

    record ConfirmedDispatchItemInfo(UUID dispatchItemId, UUID setDefinitionId, int dispatchedSetQty) {}

    record DeliveryRecordRow(
            UUID id,
            UUID scId,
            String deliveryNumber,
            String status,
            String receiverName,
            Instant receivedAt,
            String deliveryReference,
            String remarks,
            UUID createdBy,
            Instant createdAt,
            UUID confirmedBy,
            Instant confirmedAt,
            long version
    ) {}

    record DeliveryItemRow(
            UUID id,
            UUID deliveryId,
            UUID dispatchItemId,
            UUID setDefinitionId,
            int deliveredSetQty
    ) {}
}
