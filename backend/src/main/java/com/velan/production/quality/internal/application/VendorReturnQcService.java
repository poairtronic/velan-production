package com.velan.production.quality.internal.application;

import com.velan.production.quality.api.VendorReturnQcPort;
import com.velan.production.quality.api.VendorReturnQcResult;
import com.velan.production.quality.internal.domain.QcExecutionRepository;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ErrorCode;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.error.ValidationException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class VendorReturnQcService implements VendorReturnQcPort {

    private static final int MAX_BATCH = QcExecutionRepository.MAX_BATCH_PIECES;
    private static final int MAX_SOURCE_LENGTH = 64;

    private final QcExecutionRepository repository;
    private final AuditService auditService;

    @Autowired
    public VendorReturnQcService(QcExecutionRepository repository, AuditService auditService) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.auditService = Objects.requireNonNull(auditService, "auditService must not be null");
    }

    @Override
    @Transactional
    public VendorReturnQcResult markReturned(
            List<UUID> pieceOperationIds,
            String source,
            UUID actorId,
            Instant occurredAt) {
        if (pieceOperationIds == null || pieceOperationIds.isEmpty()) {
            throw new ValidationException("pieceOperationIds must not be empty");
        }
        List<UUID> requestedIds = new ArrayList<>(new LinkedHashSet<>(pieceOperationIds));
        if (requestedIds.contains(null)) {
            throw new ValidationException("pieceOperationIds must not contain null entries");
        }
        if (requestedIds.size() > MAX_BATCH) {
            throw new ValidationException("At most " + MAX_BATCH + " piece operations may be marked returned in one call");
        }
        String normalizedSource = source == null ? "" : source.trim().toUpperCase(Locale.ROOT);
        if (normalizedSource.isEmpty()) {
            throw new ValidationException("source is required");
        }
        if (normalizedSource.length() > MAX_SOURCE_LENGTH) {
            throw new ValidationException("source must not exceed " + MAX_SOURCE_LENGTH + " characters");
        }
        if (actorId == null) {
            throw new ValidationException("actorId is required");
        }
        if (occurredAt == null) {
            throw new ValidationException("occurredAt is required");
        }

        List<QcExecutionRepository.VendorReturnOperationRow> lockedRows =
                repository.lockVendorPieceOperationsForReturn(requestedIds);

        Map<UUID, QcExecutionRepository.VendorReturnOperationRow> rowById = new LinkedHashMap<>();
        for (QcExecutionRepository.VendorReturnOperationRow row : lockedRows) {
            rowById.put(row.id(), row);
        }

        List<UUID> missingIds = new ArrayList<>();
        for (UUID id : requestedIds) {
            if (!rowById.containsKey(id)) {
                missingIds.add(id);
            }
        }
        if (!missingIds.isEmpty()) {
            throw new NotFoundException("Piece operation(s) not found: " + missingIds);
        }

        List<String> ruleFailures = new ArrayList<>();
        Set<UUID> distinctScIds = new LinkedHashSet<>();
        for (UUID id : requestedIds) {
            QcExecutionRepository.VendorReturnOperationRow row = rowById.get(id);
            distinctScIds.add(row.scId());
            String label = row.serialNumber() != null ? row.serialNumber() + " (" + row.id() + ")" : row.id().toString();
            if (!"ACTIVE".equals(row.scStatus())) {
                ruleFailures.add(label + ": Size Card is not ACTIVE (" + row.scStatus() + ")");
                continue;
            }
            if (!QcExecutionSupport.ALLOWED_PIECE_STATUSES.contains(row.pieceStatus())) {
                ruleFailures.add(label + ": piece status is " + row.pieceStatus());
                continue;
            }
            if ("QC".equals(row.operationKind())) {
                ruleFailures.add(label + ": operation kind is " + row.operationKind() + " (cannot be vendor-returned)");
                continue;
            }
            if (!QcExecutionSupport.STATUS_PENDING.equals(row.status())) {
                ruleFailures.add(label + ": operation status is " + row.status() + " (expected PENDING)");
                continue;
            }
            if (row.vendorDcTrackerId() == null) {
                ruleFailures.add(label + ": vendor_dc_tracker_id is required for RM return");
                continue;
            }
            if (!QcExecutionSupport.isVendorTrackerReturned(row.vendorDcStatus())) {
                ruleFailures.add(label + ": vendor DC tracker status is " + row.vendorDcStatus()
                        + " (must be RECEIVED or PARTIAL)");
            }
        }

        if (!ruleFailures.isEmpty()) {
            throw new BusinessRuleException(
                    "Cannot mark vendor piece operations returned for QC: " + String.join("; ", ruleFailures));
        }

        int updated = repository.markVendorPieceOperationsQcPending(requestedIds, occurredAt);
        if (updated != requestedIds.size()) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Concurrent modification while marking vendor piece operations returned for QC");
        }

        List<QcExecutionRepository.QcPieceEventInsert> events = new ArrayList<>(requestedIds.size());
        List<VendorReturnQcResult.ReturnedVendorOperationItem> items = new ArrayList<>(requestedIds.size());
        for (UUID id : requestedIds) {
            QcExecutionRepository.VendorReturnOperationRow row = rowById.get(id);
            events.add(new QcExecutionRepository.QcPieceEventInsert(
                    UUID.randomUUID(),
                    row.scId(),
                    row.pieceId(),
                    row.id(),
                    QcExecutionSupport.EVENT_VENDOR_RETURNED_FOR_QC,
                    QcExecutionSupport.STATUS_PENDING,
                    QcExecutionSupport.STATUS_QC_PENDING,
                    actorId,
                    occurredAt,
                    "source=" + normalizedSource + ",trackerId=" + row.vendorDcTrackerId()));
            items.add(new VendorReturnQcResult.ReturnedVendorOperationItem(
                    row.id(),
                    row.pieceId(),
                    row.scId(),
                    row.vendorDcTrackerId(),
                    row.serialNumber(),
                    QcExecutionSupport.STATUS_PENDING,
                    QcExecutionSupport.STATUS_QC_PENDING,
                    occurredAt,
                    row.version() + 1));
        }
        repository.insertPieceEvents(events);

        UUID primaryScId = rowById.get(requestedIds.getFirst()).scId();
        String entityId = requestedIds.size() == 1
                ? requestedIds.getFirst().toString()
                : rowById.get(requestedIds.getFirst()).snapshotStepId().toString();
        auditService.record(
                new AuditEvent(
                        AuditAction.STATUS_CHANGE,
                        "VENDOR_PIECE_OPERATION",
                        entityId,
                        primaryScId,
                        Map.of("status", QcExecutionSupport.STATUS_PENDING, "count", requestedIds.size()),
                        Map.of(
                                "status", QcExecutionSupport.STATUS_QC_PENDING,
                                "source", normalizedSource,
                                "submittedAt", occurredAt,
                                "scIds", List.copyOf(distinctScIds),
                                "pieceOperationIds", requestedIds),
                        "source=" + normalizedSource),
                actorId,
                null);

        return new VendorReturnQcResult(items.size(), List.copyOf(items));
    }
}
