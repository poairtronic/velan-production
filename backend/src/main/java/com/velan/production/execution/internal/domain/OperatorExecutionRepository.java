package com.velan.production.execution.internal.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Domain repository port for Phase 25 operator execution (start, grid save, submit).
 */
public interface OperatorExecutionRepository {

    Optional<DailyPriorityEntryLockRow> lockDailyPriorityEntry(UUID entryId);

    default Optional<DailyPriorityEntryLockRow> findDailyPriorityEntry(UUID entryId) {
        return Optional.empty();
    }

    default List<PieceOperationExecutionRow> findOpenedPieceOperationsForEntry(
            UUID scProductId,
            UUID snapshotStepId) {
        return List.of();
    }

    default List<PieceOperationExecutionRow> findOpenedPieceOperationsForDailyPriorityEntry(UUID entryId) {
        return List.of();
    }

    default List<OperatorValueRow> findOperatorValuesByPieceOperationIds(List<UUID> pieceOperationIds) {
        return List.of();
    }

    default List<PieceOperationGridRow> findPieceOperationsForGrid(List<UUID> pieceOperationIds) {
        return List.of();
    }

    default boolean areAllPieceOperationsQcCompleted(UUID scProductId, UUID snapshotStepId) {
        return false;
    }

    default int markDailyPriorityEntriesDone(
            UUID scProductId, UUID snapshotStepId, UUID actorId, Instant now) {
        return 0;
    }

    default int markDailyPriorityEntriesDoneBatch(
            java.util.Collection<com.velan.production.execution.api.DailyPriorityEntryCompletionPort.ProductStepKey> pairs,
            UUID actorId,
            Instant now) {
        if (pairs == null || pairs.isEmpty()) {
            return 0;
        }
        int total = 0;
        for (var pair : pairs) {
            if (areAllPieceOperationsQcCompleted(pair.scProductId(), pair.snapshotStepId())) {
                total += markDailyPriorityEntriesDone(pair.scProductId(), pair.snapshotStepId(), actorId, now);
            }
        }
        return total;
    }

    List<PieceOperationExecutionRow> lockPieceOperationsForStart(List<UUID> pieceOperationIds);

    long countStartedOrCompletedForStep(UUID scProductId, UUID snapshotStepId);

    long countStartedOrCompletedForEntry(UUID entryId);

    boolean isMachineAllowedForOperation(UUID operationId, UUID machineId);

    boolean operationHasMachines(UUID operationId);

    int markPieceOperationsOpened(
            List<UUID> pieceOperationIds,
            UUID machineId,
            UUID actorId,
            Instant now);

    List<PieceOperationGridRow> lockPieceOperationsForGrid(List<UUID> pieceOperationIds);

    List<StepParameterSpecRow> findStepParameterSpecs(UUID snapshotStepId);

    void upsertDraftValues(List<DraftValueUpsert> values, UUID actorId, Instant now);

    int bumpPieceOperationVersions(List<UUID> pieceOperationIds);

    int deleteBlankOptionalDrafts(List<UUID> pieceOperationIds);

    int markValuesSubmitted(List<SubmittedValueUpdate> updates, UUID actorId, Instant now);

    int markPieceOperationsSubmitted(List<UUID> pieceOperationIds, UUID actorId, Instant now);

    void insertPieceEvents(List<PieceOperationEventInsert> events);

    record DailyPriorityEntryLockRow(
            UUID id,
            UUID scId,
            UUID scProductId,
            UUID snapshotStepId,
            UUID operationId,
            UUID operatorId,
            String status,
            Integer targetQuantity,
            String scStatus,
            String materialStatus,
            String operationKind,
            UUID defaultMachineId,
            java.time.LocalDate priorityDate,
            boolean isReleased) {
        public DailyPriorityEntryLockRow(
                UUID id,
                UUID scId,
                UUID scProductId,
                UUID snapshotStepId,
                UUID operationId,
                UUID operatorId,
                String status,
                Integer targetQuantity,
                String scStatus,
                String materialStatus,
                String operationKind,
                UUID defaultMachineId) {
            this(
                    id, scId, scProductId, snapshotStepId, operationId, operatorId,
                    status, targetQuantity, scStatus, materialStatus, operationKind,
                    defaultMachineId, null, true);
        }
    }

    record PieceOperationExecutionRow(
            UUID id,
            UUID scId,
            UUID pieceId,
            UUID scProductId,
            UUID snapshotStepId,
            String serialNumber,
            String status,
            String pieceStatus,
            UUID machineId,
            Instant startedAt,
            UUID startedBy,
            long version) {
    }

    record PieceOperationGridRow(
            UUID id,
            UUID scId,
            UUID pieceId,
            UUID snapshotStepId,
            String status,
            long version,
            UUID scProductId,
            Instant submittedAt,
            String serialNumber,
            UUID dailyPriorityEntryId) {

        public PieceOperationGridRow(
                UUID id,
                UUID scId,
                UUID pieceId,
                UUID snapshotStepId,
                String status,
                long version) {
            this(id, scId, pieceId, snapshotStepId, status, version, null, null, null, null);
        }

        public PieceOperationGridRow(
                UUID id,
                UUID scId,
                UUID pieceId,
                UUID snapshotStepId,
                String status,
                long version,
                UUID scProductId,
                Instant submittedAt) {
            this(id, scId, pieceId, snapshotStepId, status, version, scProductId, submittedAt, null, null);
        }

        public PieceOperationGridRow(
                UUID id,
                UUID scId,
                UUID pieceId,
                UUID snapshotStepId,
                String status,
                long version,
                UUID scProductId,
                Instant submittedAt,
                String serialNumber) {
            this(id, scId, pieceId, snapshotStepId, status, version, scProductId, submittedAt, serialNumber, null);
        }
    }

    record StepParameterSpecRow(
            UUID stepParameterId,
            String code,
            String name,
            String kind,
            String dataType,
            boolean isOptional,
            BigDecimal expectedNumeric,
            Boolean expectedBool,
            String expectedOptionCode,
            BigDecimal minValue,
            BigDecimal targetValue,
            BigDecimal maxValue,
            String optionsJson) {

        public StepParameterSpecRow(
                UUID stepParameterId,
                String code,
                String name,
                String kind,
                String dataType,
                boolean isOptional,
                BigDecimal expectedNumeric,
                Boolean expectedBool,
                String expectedOptionCode,
                BigDecimal minValue,
                BigDecimal targetValue,
                BigDecimal maxValue) {
            this(stepParameterId, code, name, kind, dataType, isOptional,
                    expectedNumeric, expectedBool, expectedOptionCode, minValue, targetValue, maxValue, null);
        }
    }

    record OperatorValueRow(
            UUID id,
            UUID pieceOperationId,
            UUID stepParameterId,
            String status,
            BigDecimal valNumeric,
            Boolean valBool,
            String valText,
            String valOptionCode,
            String valOptionLabel,
            UUID valFileId,
            String result,
            Instant updatedAt,
            UUID updatedBy) {
    }

    record DraftValueUpsert(
            UUID id,
            UUID scId,
            UUID pieceId,
            UUID pieceOperationId,
            UUID snapshotStepId,
            UUID stepParameterId,
            BigDecimal valNumeric,
            Boolean valBool,
            String valText,
            String valOptionCode,
            String valOptionLabel,
            UUID valFileId,
            BigDecimal judgedMin,
            BigDecimal judgedMax,
            BigDecimal judgedTarget,
            String result) {
    }

    record SubmittedValueUpdate(
            UUID pieceOperationId,
            UUID stepParameterId,
            BigDecimal judgedMin,
            BigDecimal judgedMax,
            BigDecimal judgedTarget,
            String result) {
    }

    record PieceOperationEventInsert(
            UUID id,
            UUID scId,
            UUID pieceId,
            UUID pieceOperationId,
            String eventType,
            String fromStatus,
            String toStatus,
            UUID actorId,
            Instant occurredAt,
            String note) {
    }
}
