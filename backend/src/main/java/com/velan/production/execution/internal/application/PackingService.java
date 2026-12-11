package com.velan.production.execution.internal.application;

import com.velan.production.execution.api.ScLifecyclePort;
import com.velan.production.execution.internal.application.PackingRepository.PackingItemRow;
import com.velan.production.execution.internal.application.PackingRepository.PackingRecordRow;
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
 * Phase 36.7 Packing Management Engine.
 */
@Service
public class PackingService {

    private final PackingRepository repository;
    private final ScLifecyclePort scLifecyclePort;
    private final AuditService auditService;

    public PackingService(
            PackingRepository repository,
            ScLifecyclePort scLifecyclePort,
            AuditService auditService) {
        this.repository = repository;
        this.scLifecyclePort = scLifecyclePort;
        this.auditService = auditService;
    }

    @Transactional
    public UUID createPacking(UUID scId, String packingNumber, List<PackingItemSpec> items, UUID actorId) {
        if (packingNumber == null || packingNumber.isBlank()) {
            throw new IllegalArgumentException("packingNumber is required");
        }
        if (items == null || items.isEmpty()) {
            throw new IllegalArgumentException("At least one packing item is required");
        }
        String stage = scLifecyclePort.findLifecycleStage(scId)
                .orElseThrow(() -> new IllegalStateException("SC completion summary not found: " + scId));
        if (!"FINAL_QC_PASSED".equals(stage)) {
            throw new IllegalStateException("Packing requires SC to be in FINAL_QC_PASSED, current: " + stage);
        }

        for (PackingItemSpec item : items) {
            if (item.packedSetQty() <= 0) {
                throw new IllegalArgumentException("packedSetQty must be > 0");
            }
            int completedSetQty = repository.findCompletedSetQty(scId, item.setDefinitionId());
            if (completedSetQty <= 0) {
                throw new IllegalStateException("Set has no completed sets eligible for packing: " + item.setDefinitionId());
            }
            int alreadyPacked = repository.sumActivePackedQtyForSet(item.setDefinitionId(), null);
            if (alreadyPacked + item.packedSetQty() > completedSetQty) {
                throw new IllegalStateException(
                        "Over-packing prevented for set " + item.setDefinitionId()
                                + ": alreadyPacked=" + alreadyPacked + ", requested=" + item.packedSetQty()
                                + ", completedSetQty=" + completedSetQty);
            }
        }

        Instant now = Instant.now();
        UUID packingId = repository.insertPackingRecord(scId, packingNumber.trim(), actorId, now);
        for (PackingItemSpec item : items) {
            repository.insertPackingItem(packingId, item.setDefinitionId(), item.packedSetQty());
        }
        return packingId;
    }

    @Transactional
    public PackingRecordRow confirmPacking(UUID packingId, UUID actorId) {
        var record = repository.findAndLockPackingRecord(packingId)
                .orElseThrow(() -> new IllegalStateException("Packing record not found: " + packingId));
        if ("CONFIRMED".equals(record.status())) {
            throw new IllegalStateException("Packing record is already confirmed: " + packingId);
        }
        if (!"DRAFT".equals(record.status())) {
            throw new IllegalStateException("Only DRAFT packing records can be confirmed, current: " + record.status());
        }

        var items = repository.findItemsByPackingId(packingId);
        if (items.isEmpty()) {
            throw new IllegalStateException("Cannot confirm empty packing record: " + packingId);
        }

        for (var item : items) {
            int completedSetQty = repository.findCompletedSetQty(record.scId(), item.setDefinitionId());
            int otherPacked = repository.sumActivePackedQtyForSet(item.setDefinitionId(), packingId);
            if (otherPacked + item.packedSetQty() > completedSetQty) {
                throw new IllegalStateException("Over-packing prevented during confirmation for set " + item.setDefinitionId());
            }
        }

        Instant now = Instant.now();
        boolean updated = repository.confirmPackingRecord(packingId, actorId, now, record.version());
        if (!updated) {
            throw new IllegalStateException("Concurrent modification confirming packing record: " + packingId);
        }

        if (repository.areAllScSetsConfirmedPacked(record.scId())) {
            scLifecyclePort.advanceToPackingConfirmed(record.scId(), actorId);
        }

        if (auditService != null) {
            auditService.record(
                    new AuditEvent(
                            AuditAction.STATUS_CHANGE,
                            "SC_PACKING",
                            packingId.toString(),
                            record.scId(),
                            Map.of("status", "DRAFT"),
                            Map.of("status", "CONFIRMED", "packingNumber", record.packingNumber()),
                            "Packing confirmed"),
                    actorId,
                    null);
        }

        return new PackingRecordRow(
                record.id(),
                record.scId(),
                record.packingNumber(),
                "CONFIRMED",
                record.createdBy(),
                record.createdAt(),
                actorId,
                now,
                record.version() + 1
        );
    }

    @Transactional(readOnly = true)
    public List<PackingRecordRow> listForSc(UUID scId) {
        return repository.findByScId(scId);
    }

    @Transactional(readOnly = true)
    public List<PackingItemRow> getItems(UUID packingId) {
        return repository.findItemsByPackingId(packingId);
    }

    public record PackingItemSpec(UUID setDefinitionId, int packedSetQty) {}
}
