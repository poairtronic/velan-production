package com.velan.production.execution.api;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public record DailyPriorityEntryResponse(
        UUID id,
        UUID scId,
        String scNumber,
        UUID scProductId,
        String productName,
        int productQuantity,
        UUID snapshotStepId,
        int stepOrder,
        UUID operationId,
        String operationCode,
        String operationName,
        UUID sectionId,
        UUID operatorId,
        String operatorName,
        boolean assigneeInactive,
        LocalDate priorityDate,
        int priorityRank,
        Integer targetQuantity,
        String pmNote,
        String status,
        String removalReason,
        String closedReason,
        long version,
        Instant createdAt,
        Instant updatedAt) {
}
