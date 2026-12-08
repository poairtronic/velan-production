package com.velan.production.execution.internal.application;

import com.velan.production.execution.api.OperatorWorklistResponse;
import com.velan.production.execution.api.PmBoardPiecesResponse;
import com.velan.production.execution.api.PmSectionBoardResponse;
import com.velan.production.execution.api.QcWorklistResponse;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public interface WorklistRepository {

    List<OperatorWorklistResponse.EntrySummary> findOperatorEntrySummaries(LocalDate date, UUID operatorId);

    long countOperatorWorklistItems(LocalDate date, UUID operatorId);

    List<OperatorWorklistResponse.PieceOperationItem> findOperatorWorklistItems(
            LocalDate date, UUID operatorId, int limit, int offset);

    long countQcWorklistItems(LocalDate date, Set<UUID> restrictedSectionIds);

    List<QcWorklistResponse.QcWorklistItem> findQcWorklistItems(
            LocalDate date, Set<UUID> restrictedSectionIds, int limit, int offset);

    List<PmSectionBoardResponse.BoardStepSummary> findBoardStepSummaries(LocalDate date, UUID sectionIdFilter);

    long countBoardPieces(LocalDate date, UUID sectionId, UUID operationId, String status);

    List<PmBoardPiecesResponse.BoardPieceItem> findBoardPieces(
            LocalDate date, UUID sectionId, UUID operationId, String status, int limit, int offset);
}
