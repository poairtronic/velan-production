package com.velan.production.execution.internal.application;

import com.velan.production.execution.api.ScLifecyclePort;
import com.velan.production.execution.internal.application.DeliveryRepository.DeliveryItemRow;
import com.velan.production.execution.internal.application.DeliveryRepository.DeliveryRecordRow;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Phase 36.9 Delivery Management Engine.
 */
@Service
public class DeliveryService {

    private final DeliveryRepository repository;
    private final ScLifecyclePort scLifecyclePort;
    private final AuditService auditService;

    public DeliveryService(
            DeliveryRepository repository,
            ScLifecyclePort scLifecyclePort,
            AuditService auditService) {
        this.repository = repository;
        this.scLifecyclePort = scLifecyclePort;
        this.auditService = auditService;
    }

    @Transactional
    public UUID createDelivery(
            UUID scId,
            String deliveryNumber,
            String receiverName,
            Instant receivedAt,
            String deliveryReference,
            String remarks,
            List<DeliveryItemSpec> items,
            UUID actorId) {
        if (deliveryNumber == null || deliveryNumber.isBlank()) {
            throw new IllegalArgumentException("deliveryNumber is required");
        }
        if (items == null || items.isEmpty()) {
            throw new IllegalArgumentException("At least one delivery item is required");
        }
        String stage = scLifecyclePort.findLifecycleStage(scId)
                .orElseThrow(() -> new IllegalStateException("SC completion summary not found: " + scId));
        if (!"DISPATCH_PENDING".equals(stage) && !"DISPATCH_CONFIRMED".equals(stage)) {
            throw new IllegalStateException(
                    "Delivery requires SC to be in DISPATCH_PENDING or DISPATCH_CONFIRMED, current: " + stage);
        }

        for (DeliveryItemSpec item : items) {
            if (item.deliveredSetQty() <= 0) {
                throw new IllegalArgumentException("deliveredSetQty must be > 0");
            }
            var dispatchInfo = repository.findConfirmedDispatchItem(scId, item.dispatchItemId())
                    .orElseThrow(() -> new IllegalStateException(
                            "Confirmed dispatch item not found for SC: " + item.dispatchItemId()));
            int alreadyDelivered = repository.sumActiveDeliveredQtyForDispatchItem(item.dispatchItemId(), null);
            if (alreadyDelivered + item.deliveredSetQty() > dispatchInfo.dispatchedSetQty()) {
                throw new IllegalStateException(
                        "Over-delivery prevented for dispatch item " + item.dispatchItemId()
                                + ": alreadyDelivered=" + alreadyDelivered
                                + ", requested=" + item.deliveredSetQty()
                                + ", dispatchedSetQty=" + dispatchInfo.dispatchedSetQty());
            }
        }

        Instant now = Instant.now();
        UUID deliveryId = repository.insertDeliveryRecord(
                scId, deliveryNumber.trim(), receiverName, receivedAt,
                deliveryReference, remarks, actorId, now);

        for (DeliveryItemSpec item : items) {
            var dispatchInfo = repository.findConfirmedDispatchItem(scId, item.dispatchItemId()).orElseThrow();
            repository.insertDeliveryItem(
                    deliveryId, item.dispatchItemId(), dispatchInfo.setDefinitionId(), item.deliveredSetQty());
        }
        return deliveryId;
    }

    @Transactional
    public DeliveryRecordRow confirmDelivery(UUID deliveryId, UUID actorId) {
        var record = repository.findAndLockDeliveryRecord(deliveryId)
                .orElseThrow(() -> new IllegalStateException("Delivery record not found: " + deliveryId));
        if ("CONFIRMED".equals(record.status())) {
            throw new IllegalStateException("Delivery record is already confirmed: " + deliveryId);
        }
        if (!"DRAFT".equals(record.status())) {
            throw new IllegalStateException("Only DRAFT delivery records can be confirmed, current: " + record.status());
        }

        var items = repository.findItemsByDeliveryId(deliveryId);
        if (items.isEmpty()) {
            throw new IllegalStateException("Cannot confirm empty delivery record: " + deliveryId);
        }

        for (var item : items) {
            var dispatchInfo = repository.findConfirmedDispatchItem(record.scId(), item.dispatchItemId())
                    .orElseThrow(() -> new IllegalStateException(
                            "Confirmed dispatch item not found during confirmation: " + item.dispatchItemId()));
            int otherDelivered = repository.sumActiveDeliveredQtyForDispatchItem(item.dispatchItemId(), deliveryId);
            if (otherDelivered + item.deliveredSetQty() > dispatchInfo.dispatchedSetQty()) {
                throw new IllegalStateException(
                        "Over-delivery prevented during confirmation for dispatch item " + item.dispatchItemId());
            }
        }

        Instant now = Instant.now();
        boolean updated = repository.confirmDeliveryRecord(deliveryId, actorId, now, record.version());
        if (!updated) {
            throw new IllegalStateException("Concurrent modification confirming delivery record: " + deliveryId);
        }

        if (repository.areAllScSetsConfirmedDelivered(record.scId())) {
            scLifecyclePort.advanceToDelivered(record.scId(), actorId);
        }

        if (auditService != null) {
            auditService.record(
                    new AuditEvent(
                            AuditAction.STATUS_CHANGE,
                            "SC_DELIVERY",
                            deliveryId.toString(),
                            record.scId(),
                            Map.of("status", "DRAFT"),
                            Map.of("status", "CONFIRMED", "deliveryNumber", record.deliveryNumber()),
                            "Delivery confirmed"),
                    actorId,
                    null);
        }

        return new DeliveryRecordRow(
                record.id(),
                record.scId(),
                record.deliveryNumber(),
                "CONFIRMED",
                record.receiverName(),
                record.receivedAt(),
                record.deliveryReference(),
                record.remarks(),
                record.createdBy(),
                record.createdAt(),
                actorId,
                now,
                record.version() + 1
        );
    }

    @Transactional
    public void cancelDraftDelivery(UUID deliveryId, UUID actorId) {
        var record = repository.findAndLockDeliveryRecord(deliveryId)
                .orElseThrow(() -> new IllegalStateException("Delivery record not found: " + deliveryId));
        if (!"DRAFT".equals(record.status())) {
            throw new IllegalStateException("Only DRAFT delivery records can be cancelled, current: " + record.status());
        }
        boolean cancelled = repository.cancelDeliveryRecord(deliveryId, record.version());
        if (!cancelled) {
            throw new IllegalStateException("Concurrent modification cancelling delivery record: " + deliveryId);
        }
        if (auditService != null) {
            auditService.record(
                    new AuditEvent(
                            AuditAction.STATUS_CHANGE,
                            "SC_DELIVERY",
                            deliveryId.toString(),
                            record.scId(),
                            Map.of("status", "DRAFT"),
                            Map.of("status", "CANCELLED", "deliveryNumber", record.deliveryNumber()),
                            "Draft delivery cancelled"),
                    actorId,
                    null);
        }
    }

    @Transactional(readOnly = true)
    public List<DeliveryRecordRow> listForSc(UUID scId) {
        return repository.findByScId(scId);
    }

    @Transactional(readOnly = true)
    public List<DeliveryItemRow> getItems(UUID deliveryId) {
        return repository.findItemsByDeliveryId(deliveryId);
    }

    public record DeliveryItemSpec(UUID dispatchItemId, int deliveredSetQty) {}
}
