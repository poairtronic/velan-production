package com.velan.production.execution.internal.application;

import com.velan.production.execution.internal.domain.DailyPriorityEntry;
import com.velan.production.execution.internal.domain.DailyPriorityStatus;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Persistence contract for PM daily priority entries ({@code daily_priority_entries}).
 */
public interface DailyPriorityRepository {

    record ProductStepEligibility(
            UUID scId,
            String scNumber,
            String scStatus,
            UUID scProductId,
            String productName,
            int productQuantity,
            UUID snapshotStepId,
            int stepOrder,
            String nodeType,
            UUID operationId,
            String operationCode,
            String operationName,
            String operationKind,
            boolean operationActive,
            UUID sectionId,
            long readyPieceCount,
            long startedPieceCount,
            boolean materialIssued) {
    }

    record OperatorEligibility(
            UUID userId,
            String name,
            boolean active,
            boolean hasOperatorRole,
            boolean assignedToSection) {
    }

    record OperatorStatusSummary(
            UUID userId,
            String name,
            boolean active,
            boolean hasOperatorRole) {
    }

    record ReassignUpdate(
            UUID entryId,
            UUID newOperatorId,
            int newRank,
            long expectedVersion) {
    }

    record EntryReassignContext(
            DailyPriorityEntry entry,
            boolean currentAssigneeActive,
            ProductStepEligibility step,
            boolean otherActiveOperatorExists) {
    }

    record EnrichedPriorityRow(
            DailyPriorityEntry entry,
            String scNumber,
            String productName,
            int productQuantity,
            int stepOrder,
            String operationCode,
            String operationName,
            UUID sectionId,
            String operatorName,
            boolean assigneeInactive) {
    }

    record CandidateRow(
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
            String operationKind,
            boolean operationActive,
            UUID sectionId,
            long readyPieceCount,
            long startedPieceCount,
            long availableCount,
            boolean materialIssued,
            boolean alreadyPrioritized) {
    }

    DailyPriorityEntry create(DailyPriorityEntry entry);

    void createBatch(List<DailyPriorityEntry> entries);

    Optional<DailyPriorityEntry> findById(UUID id);

    List<DailyPriorityEntry> findByDateAndOperator(LocalDate priorityDate, UUID operatorId);

    List<DailyPriorityEntry> lockActiveByDateAndOperator(LocalDate priorityDate, UUID operatorId);

    List<DailyPriorityEntry> findActiveByDate(LocalDate priorityDate, UUID operatorIdFilter);

    List<EnrichedPriorityRow> findEnrichedByDate(LocalDate priorityDate, UUID operatorIdFilter);

    Optional<ProductStepEligibility> findProductStepEligibility(UUID scProductId, UUID snapshotStepId);

    Optional<EntryReassignContext> findEntryReassignContext(UUID entryId);

    java.util.Map<UUID, ProductStepEligibility> findProductStepEligibilities(java.util.Collection<UUID> snapshotStepIds);

    java.util.Set<UUID> findOperatorSectionIds(UUID operatorId);

    java.util.Set<String> findConflictingActiveStepsForDates(
            java.util.Collection<LocalDate> dates,
            java.util.Collection<UUID> snapshotStepIds,
            UUID excludeOperatorId);

    Optional<OperatorEligibility> findOperatorEligibility(UUID operatorId, UUID sectionId);

    Optional<OperatorStatusSummary> findOperatorStatusSummary(UUID operatorId);

    List<DailyPriorityEntry> lockActiveByDateAndOperatorsOrdered(
            LocalDate priorityDate, UUID operatorA, UUID operatorB);

    List<DailyPriorityEntry> lockActiveEntriesForOperatorAndDateRange(
            UUID operatorId, LocalDate fromDate, LocalDate toDate);

    boolean existsOtherActiveOperatorForStep(
            LocalDate priorityDate, UUID scProductId, UUID snapshotStepId, UUID excludeOperatorId);

    boolean reassignEntry(
            UUID id, UUID newOperatorId, int newRank, long expectedVersion, UUID updatedBy, Instant updatedAt);

    void batchReassignEntries(List<ReassignUpdate> updates, UUID updatedBy, Instant updatedAt);

    List<CandidateRow> findCandidates(LocalDate priorityDate, UUID operatorId);

    long countStartedPieceOperations(UUID scProductId, UUID snapshotStepId);

    void shiftActiveRanksFrom(
            LocalDate priorityDate,
            UUID operatorId,
            int fromRankInclusive,
            int offset,
            UUID updatedBy,
            Instant updatedAt);

    void rewriteActiveRanksTwoStep(
            LocalDate priorityDate,
            UUID operatorId,
            List<UUID> orderedEntryIds,
            int offset,
            UUID updatedBy,
            Instant updatedAt);

    boolean updateRank(UUID id, int newRank, long expectedVersion, UUID updatedBy, Instant updatedAt);

    boolean close(
            UUID id,
            DailyPriorityStatus targetStatus,
            String reason,
            UUID actorId,
            long expectedVersion,
            Instant closedAt);

    List<DailyPriorityEntry> autoCloseActiveBySizeCard(
            UUID scId,
            String closedReason,
            UUID actorId,
            Instant closedAt);

    List<DailyPriorityEntry> autoCloseActiveByProductIds(
            List<UUID> scProductIds,
            String closedReason,
            UUID actorId,
            Instant closedAt);
}
