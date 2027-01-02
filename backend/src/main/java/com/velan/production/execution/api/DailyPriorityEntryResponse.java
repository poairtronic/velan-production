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
        Instant updatedAt,
        boolean isReleased,
        UUID releasedBy,
        Instant releasedAt) {
    public DailyPriorityEntryResponse(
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
        this(
                id, scId, scNumber, scProductId, productName, productQuantity,
                snapshotStepId, stepOrder, operationId, operationCode, operationName,
                sectionId, operatorId, operatorName, assigneeInactive,
                priorityDate, priorityRank, targetQuantity, pmNote, status,
                removalReason, closedReason, version, createdAt, updatedAt,
                true, null, createdAt);
    }
}
