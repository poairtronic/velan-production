package com.velan.production.order.internal.application;

import com.velan.production.order.internal.domain.MaterialSource;
import com.velan.production.order.internal.domain.MaterialStatus;
import com.velan.production.order.internal.domain.RmAttentionReasonCode;
import com.velan.production.order.internal.domain.ScStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Persistence port for Phase 22 material-issued gate ({@code sc_product_material}, T03/T03R, and read API).
 */
public interface MaterialGateRepository {

    record LockedSizeCardRow(UUID scId, String scNumber, ScStatus status, String rmScRef) {
    }

    record LockedProductRow(
            UUID scProductId,
            UUID scId,
            UUID productId,
            String productName,
            int quantity,
            String rmItemId,
            String setHalf) {
    }

    record MaterialStateRow(
            UUID id,
            UUID scProductId,
            UUID scId,
            MaterialStatus status,
            MaterialSource source,
            String rmIssueRef,
            BigDecimal issuedQty,
            BigDecimal requestedQty,
            Instant issuedAt,
            Instant lastCheckedAt,
            UUID overrideBy,
            String overrideReason,
            UUID revokedBy,
            String revokedReason,
            Instant revokedAt,
            long version) {
    }

    record MaterialUpsertRow(
            UUID id,
            UUID scProductId,
            UUID scId,
            MaterialStatus status,
            MaterialSource source,
            String rmIssueRef,
            BigDecimal issuedQty,
            BigDecimal requestedQty,
            Instant issuedAt,
            Instant lastCheckedAt,
            UUID overrideBy,
            String overrideReason,
            UUID revokedBy,
            String revokedReason,
            Instant revokedAt,
            Instant now) {
    }

    record MaterialReadRow(
            UUID scProductId,
            String productName,
            int quantity,
            String rmItemId,
            String setHalf,
            MaterialStatus status,
            MaterialSource source,
            BigDecimal issuedQty,
            BigDecimal requestedQty,
            String rmIssueRef,
            Instant issuedAt,
            Instant lastCheckedAt,
            UUID overrideBy,
            String overrideByName,
            String overrideReason,
            UUID revokedBy,
            String revokedByName,
            String revokedReason,
            Instant revokedAt) {
    }

    record PieceGateCounts(int awaitingMaterial, int inProduction) {
    }

    Optional<UUID> findSizeCardIdByRmRefOrNumber(String rmScId, String scNumber);

    default Map<String, UUID> findSizeCardIdsByRmRefs(Collection<String> rmScIds) {
        return Map.of();
    }

    default Map<String, UUID> findSizeCardIdsByNumbers(Collection<String> scNumbers) {
        return Map.of();
    }

    List<LockedProductRow> lockScProductsByIdOrder(UUID scId);

    Optional<LockedSizeCardRow> lockSizeCardHeader(UUID scId);

    Map<UUID, MaterialStateRow> lockMaterialRowsByProductIds(Collection<UUID> scProductIds);

    List<UUID> findIssuedProductIds(UUID scId);

    void upsertMaterialRows(List<MaterialUpsertRow> rows);

    void syncRmNodeStatuses(UUID scId, Collection<UUID> scProductIds, String nodeStatus, UUID actorId, Instant now);

    List<UUID> unblockAwaitingMaterialPieces(UUID scId, Collection<UUID> scProductIds, Instant now);

    void readyFirstPendingOperations(UUID scId, Collection<UUID> pieceIds);

    boolean existsStartedOperationForProducts(UUID scId, Collection<UUID> scProductIds);

    List<UUID> revertInProductionPieces(UUID scId, Collection<UUID> scProductIds, Instant now);

    void unreadyFirstOperations(UUID scId, Collection<UUID> pieceIds);

    void insertPieceMaterialEventsBatch(
            UUID scId,
            Collection<UUID> pieceIds,
            String eventType,
            String fromStatus,
            String toStatus,
            UUID actorId,
            Instant occurredAt,
            String note);

    void insertAttentionIfAbsent(
            RmAttentionReasonCode reasonCode,
            String rmScId,
            UUID scId,
            String rmItemId,
            String scNumber,
            String detailJson,
            String fingerprint,
            Instant now);

    Optional<LockedSizeCardRow> findSizeCardHeaderReadOnly(UUID scId);

    List<MaterialReadRow> findMaterialReadRows(UUID scId);

    Map<UUID, PieceGateCounts> countPiecesByGateStatus(UUID scId);
}
