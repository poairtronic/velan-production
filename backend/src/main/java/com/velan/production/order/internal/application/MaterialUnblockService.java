package com.velan.production.order.internal.application;

import com.velan.production.order.internal.domain.ScStatus;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditDiff;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Set-based, idempotent T03 material-gate unblocking service ({@code AWAITING_MATERIAL -> IN_PRODUCTION},
 * first routing operation {@code PENDING -> READY}).
 */
@Service
public class MaterialUnblockService {

    private final MaterialGateRepository repository;
    private final AuditService auditService;

    public MaterialUnblockService(MaterialGateRepository repository, AuditService auditService) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.auditService = Objects.requireNonNull(auditService, "auditService must not be null");
    }

    /**
     * Unblocks all {@code AWAITING_MATERIAL} pieces for {@code scProductIds} if the Size Card is {@code ACTIVE}.
     * Canonical lock order: {@code sc_products} -> {@code sc_headers} -> {@code sc_product_material}.
     */
    @Transactional(propagation = Propagation.REQUIRED)
    public int unblockForIssuedProducts(
            UUID scId, List<UUID> scProductIds, UUID actorId, Instant now, String note) {
        if (scProductIds == null || scProductIds.isEmpty()) {
            return 0;
        }
        repository.lockScProductsByIdOrder(scId);
        MaterialGateRepository.LockedSizeCardRow sc = repository.lockSizeCardHeader(scId).orElse(null);
        if (sc == null || sc.status() != ScStatus.ACTIVE) {
            return 0;
        }
        repository.lockMaterialRowsByProductIds(scProductIds);
        return unblockAlreadyLocked(scId, scProductIds, actorId, now, note);
    }

    int unblockAlreadyLocked(
            UUID scId, List<UUID> scProductIds, UUID actorId, Instant now, String note) {
        if (scProductIds == null || scProductIds.isEmpty()) {
            return 0;
        }
        List<UUID> unblockedPieceIds = repository.unblockAwaitingMaterialPieces(scId, scProductIds, now);
        if (unblockedPieceIds.isEmpty()) {
            return 0;
        }

        repository.insertPieceMaterialEventsBatch(
                scId,
                unblockedPieceIds,
                "MATERIAL_GATE_UNLOCKED",
                "AWAITING_MATERIAL",
                "IN_PRODUCTION",
                actorId,
                now,
                note);
        repository.readyFirstPendingOperations(scId, unblockedPieceIds);

        AuditDiff.DiffResult diff = AuditDiff.of(
                Map.of("pieceStatus", "AWAITING_MATERIAL"),
                Map.of("pieceStatus", "IN_PRODUCTION", "unblockedPieces", unblockedPieceIds.size()));
        auditService.record(AuditEvent.of(
                AuditAction.STATUS_CHANGE,
                "size_card_material",
                scId.toString(),
                scId,
                diff.oldValue(),
                diff.newValue(),
                note));
        return unblockedPieceIds.size();
    }

    /**
     * Phase 19 carry-over hook called inside {@code SizeCardService.startProduction} after piece generation.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public int unblockIssuedProductsAtStart(UUID scId, UUID actorId, Instant now) {
        List<UUID> issuedProductIds = repository.findIssuedProductIds(scId);
        if (issuedProductIds.isEmpty()) {
            return 0;
        }
        return unblockForIssuedProducts(
                scId,
                issuedProductIds,
                actorId,
                now,
                "Unblocked at production start (material already ISSUED)");
    }
}
