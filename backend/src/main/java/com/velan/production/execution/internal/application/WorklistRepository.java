package com.velan.production.execution.internal.application;

import com.velan.production.execution.api.OperatorWorklistResponse;
import com.velan.production.execution.api.PmBoardPiecesResponse;
import com.velan.production.execution.api.PmSectionBoardResponse;
import com.velan.production.execution.api.QcWorklistResponse;
import com.velan.production.execution.api.QcWorklistSummaryResponse;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public interface WorklistRepository {

    List<OperatorWorklistResponse.EntrySummary> findOperatorEntrySummaries(LocalDate date, UUID operatorId);

    long countOperatorWorklistItems(LocalDate date, UUID operatorId);

    List<OperatorWorklistResponse.PieceOperationItem> findOperatorWorklistItems(
            LocalDate date, UUID operatorId, int limit, int offset);

    default List<java.util.Map<String, Object>> findOperatorActiveEntries(UUID operatorId) {
        return List.of();
    }

    default List<java.util.Map<String, Object>> findScSteps(UUID scId) {
        return List.of();
    }

    long countQcWorklistItems(LocalDate date, Set<UUID> restrictedSectionIds);

    List<QcWorklistResponse.QcWorklistItem> findQcWorklistItems(
            LocalDate date, Set<UUID> restrictedSectionIds, int limit, int offset);

    default long countQcWorklistItems(
            LocalDate date,
            UUID scId,
            UUID scProductId,
            UUID snapshotStepId,
            String status,
            Set<UUID> restrictedSectionIds) {
        return countQcWorklistItems(date, restrictedSectionIds);
    }

    default List<QcWorklistResponse.QcWorklistItem> findQcWorklistItems(
            LocalDate date,
            UUID scId,
            UUID scProductId,
            UUID snapshotStepId,
            String status,
            Set<UUID> restrictedSectionIds,
            int limit,
            int offset) {
        return findQcWorklistItems(date, restrictedSectionIds, limit, offset);
    }

    default List<QcWorklistSummaryResponse.QcSummaryItem> findQcWorklistSummary(
            LocalDate date, UUID actorUserId, Set<UUID> restrictedSectionIds) {
        return List.of();
    }

    List<PmSectionBoardResponse.BoardStepSummary> findBoardStepSummaries(LocalDate date, UUID sectionIdFilter);

    long countBoardPieces(LocalDate date, UUID sectionId, UUID operationId, String status);

    List<PmBoardPiecesResponse.BoardPieceItem> findBoardPieces(
            LocalDate date, UUID sectionId, UUID operationId, String status, int limit, int offset);

    java.util.Map<String, Object> findBoardSummaryS8(
            LocalDate fromDate,
            LocalDate toDate,
            UUID sectionId,
            UUID userId,
            UUID vendorId,
            String scNumber,
            String poNumber,
            UUID productId,
            UUID operationId);
}
