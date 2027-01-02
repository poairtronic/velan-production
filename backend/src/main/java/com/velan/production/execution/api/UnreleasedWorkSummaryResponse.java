package com.velan.production.execution.api;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record UnreleasedWorkSummaryResponse(
        long totalCount,
        Instant oldestCreatedAt,
        Long oldestAgeHours,
        List<UnreleasedWorkItemResponse> items) {

    public record UnreleasedWorkItemResponse(
            UUID id,
            UUID scId,
            String scNumber,
            UUID scProductId,
            String productName,
            UUID snapshotStepId,
            int stepOrder,
            UUID operationId,
            String operationCode,
            String operationName,
            UUID sectionId,
            String sectionName,
            UUID operatorId,
            String operatorName,
            boolean assigneeInactive,
            int targetQuantity,
            long pieceCount,
            LocalDate assignedDate,
            UUID assignedBy,
            String assignedByName,
            Instant createdAt,
            long version) {}
}
