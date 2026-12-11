package com.velan.production.execution.internal.application;

import com.velan.production.execution.api.ScLifecyclePort;
import com.velan.production.execution.internal.application.DispatchRepository.DispatchItemRow;
import com.velan.production.execution.internal.application.DispatchRepository.DispatchRecordRow;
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
 * Phase 36.8 Dispatch Management Engine.
 */
@Service
public class DispatchService {

    private final DispatchRepository repository;
    private final ScLifecyclePort scLifecyclePort;
    private final AuditService auditService;

    public DispatchService(
            DispatchRepository repository,
            ScLifecyclePort scLifecyclePort,
            AuditService auditService) {
        this.repository = repository;
        this.scLifecyclePort = scLifecyclePort;
        this.auditService = auditService;
    }

    @Transactional
    public UUID createDispatch(
            UUID scId,
            String dispatchNumber,
            String transporterName,
            String vehicleNumber,
            String deliveryAddress,
            Instant dispatchDate,
            String referenceDoc,
            List<DispatchItemSpec> items,
            UUID actorId) {
        if (dispatchNumber == null || dispatchNumber.isBlank()) {
            throw new IllegalArgumentException("dispatchNumber is required");
        }
        if (items == null || items.isEmpty()) {
            throw new IllegalArgumentException("At least one dispatch item is required");
        }
        String stage = scLifecyclePort.findLifecycleStage(scId)
                .orElseThrow(() -> new IllegalStateException("SC completion summary not found: " + scId));
        if (!"PACKING_CONFIRMED".equals(stage) && !"DISPATCH_PENDING".equals(stage)) {
            throw new IllegalStateException(
                    "Dispatch requires SC to be in PACKING_CONFIRMED or DISPATCH_PENDING, current: " + stage);
        }

        for (DispatchItemSpec item : items) {
            if (item.dispatchedSetQty() <= 0) {
                throw new IllegalArgumentException("dispatchedSetQty must be > 0");
            }
            var packingInfo = repository.findConfirmedPackingItem(scId, item.packingItemId())
                    .orElseThrow(() -> new IllegalStateException(
                            "Confirmed packing item not found for SC: " + item.packingItemId()));
            int alreadyDispatched = repository.sumActiveDispatchedQtyForPackingItem(item.packingItemId(), null);
            if (alreadyDispatched + item.dispatchedSetQty() > packingInfo.packedSetQty()) {
                throw new IllegalStateException(
                        "Over-dispatch prevented for packing item " + item.packingItemId()
                                + ": alreadyDispatched=" + alreadyDispatched
                                + ", requested=" + item.dispatchedSetQty()
                                + ", packedSetQty=" + packingInfo.packedSetQty());
            }
        }

        Instant now = Instant.now();
        UUID dispatchId = repository.insertDispatchRecord(
                scId, dispatchNumber.trim(), transporterName, vehicleNumber,
                deliveryAddress, dispatchDate, referenceDoc, actorId, now);

        for (DispatchItemSpec item : items) {
            var packingInfo = repository.findConfirmedPackingItem(scId, item.packingItemId()).orElseThrow();
            repository.insertDispatchItem(
                    dispatchId, item.packingItemId(), packingInfo.setDefinitionId(), item.dispatchedSetQty());
        }
        return dispatchId;
    }

    @Transactional
    public DispatchRecordRow confirmDispatch(UUID dispatchId, UUID actorId) {
        var record = repository.findAndLockDispatchRecord(dispatchId)
                .orElseThrow(() -> new IllegalStateException("Dispatch record not found: " + dispatchId));
        if ("CONFIRMED".equals(record.status())) {
            throw new IllegalStateException("Dispatch record is already confirmed: " + dispatchId);
        }
        if (!"DRAFT".equals(record.status())) {
            throw new IllegalStateException("Only DRAFT dispatch records can be confirmed, current: " + record.status());
        }

        var items = repository.findItemsByDispatchId(dispatchId);
        if (items.isEmpty()) {
            throw new IllegalStateException("Cannot confirm empty dispatch record: " + dispatchId);
        }

        for (var item : items) {
            var packingInfo = repository.findConfirmedPackingItem(record.scId(), item.packingItemId())
                    .orElseThrow(() -> new IllegalStateException(
                            "Confirmed packing item not found during confirmation: " + item.packingItemId()));
            int otherDispatched = repository.sumActiveDispatchedQtyForPackingItem(item.packingItemId(), dispatchId);
            if (otherDispatched + item.dispatchedSetQty() > packingInfo.packedSetQty()) {
                throw new IllegalStateException(
                        "Over-dispatch prevented during confirmation for packing item " + item.packingItemId());
            }
        }

        Instant now = Instant.now();
        boolean updated = repository.confirmDispatchRecord(dispatchId, actorId, now, record.version());
        if (!updated) {
            throw new IllegalStateException("Concurrent modification confirming dispatch record: " + dispatchId);
        }

        if (repository.areAllScSetsConfirmedDispatched(record.scId())) {
            scLifecyclePort.advanceToDispatchConfirmed(record.scId(), actorId);
        } else {
            scLifecyclePort.advanceToDispatchPending(record.scId(), actorId);
        }

        if (auditService != null) {
            auditService.record(
                    new AuditEvent(
                            AuditAction.STATUS_CHANGE,
                            "SC_DISPATCH",
                            dispatchId.toString(),
                            record.scId(),
                            Map.of("status", "DRAFT"),
                            Map.of("status", "CONFIRMED", "dispatchNumber", record.dispatchNumber()),
                            "Dispatch confirmed"),
                    actorId,
                    null);
        }

        return new DispatchRecordRow(
                record.id(),
                record.scId(),
                record.dispatchNumber(),
                "CONFIRMED",
                record.transporterName(),
                record.vehicleNumber(),
                record.deliveryAddress(),
                record.dispatchDate(),
                record.referenceDoc(),
                record.createdBy(),
                record.createdAt(),
                actorId,
                now,
                record.version() + 1
        );
    }

    @Transactional(readOnly = true)
    public List<DispatchRecordRow> listForSc(UUID scId) {
        return repository.findByScId(scId);
    }

    @Transactional(readOnly = true)
    public List<DispatchItemRow> getItems(UUID dispatchId) {
        return repository.findItemsByDispatchId(dispatchId);
    }

    public record DispatchItemSpec(UUID packingItemId, int dispatchedSetQty) {}
}
