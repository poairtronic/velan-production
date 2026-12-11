package com.velan.production.execution.internal.application;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CompletionReadRepository {

    Optional<ScOverviewRow> findScOverview(UUID scId);

    List<ProductBreakdownRow> findProductBreakdown(UUID scId);

    List<SetWorklistRow> findSetWorklist(UUID scId, Boolean completeOnly, int limit, int offset);

    List<PieceWorklistRow> findPieceWorklist(
            UUID scId,
            UUID scProductId,
            String status,
            int limit,
            int offset);

    record ScOverviewRow(
            UUID scId,
            String scNumber,
            String scStatus,
            String lifecycleStage,
            int totalSets,
            int completedSets,
            int pendingSets,
            Instant productionCompletedAt
    ) {}

    record ProductBreakdownRow(
            UUID scProductId,
            UUID productId,
            String productName,
            int orderedQty,
            int completedPieces,
            int pendingPieces
    ) {}

    record SetWorklistRow(
            UUID setDefinitionId,
            String setCode,
            String setName,
            boolean independentProduct,
            int orderedSetQty,
            int completedSetQty,
            int pendingSetQty,
            boolean complete
    ) {}

    record PieceWorklistRow(
            UUID pieceId,
            String serialNumber,
            UUID scProductId,
            String productName,
            String status,
            boolean replacement,
            long totalRequiredOps,
            long acceptedTerminalOps,
            long openQcExceptions,
            long openVendorTrackers
    ) {}
}
