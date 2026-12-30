package com.velan.production.quality.internal.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Domain repository port for Phase 26 QC execution (open, grid read/save, apply-to-all, review, submit).
 * A QC sheet is scoped by {@code (scProductId, snapshotStepId)} with a batch cap of 150 pieces (Q26-16 A).
 */
public interface QcExecutionRepository {

    int MAX_BATCH_PIECES = 150;

    Optional<QcStepContextRow> findStepContext(UUID scProductId, UUID snapshotStepId);

    Optional<QcStepContextRow> lockStepContext(UUID scProductId, UUID snapshotStepId);

    List<QcPieceOperationRow> lockPieceOperationsForQcOpen(List<UUID> pieceOperationIds);

    int markPieceOperationsQcInProgress(List<UUID> pieceOperationIds, UUID actorId, Instant now);

    default int markPieceOperationsQcInProgress(
            List<UUID> pieceOperationIds, String expectedStatus, UUID actorId, Instant now) {
        return markPieceOperationsQcInProgress(pieceOperationIds, actorId, now);
    }

    default int markPieceOperationsQcInProgressFromStatuses(
            List<UUID> pieceOperationIds, Set<String> allowedFromStatuses, UUID actorId, Instant now) {
        if (allowedFromStatuses != null && allowedFromStatuses.size() == 1) {
            return markPieceOperationsQcInProgress(
                    pieceOperationIds, allowedFromStatuses.iterator().next(), actorId, now);
        }
        return markPieceOperationsQcInProgress(pieceOperationIds, actorId, now);
    }

    void upsertClaimedQcInspections(List<QcInspectionClaimUpsert> claims);

    default List<QcPieceOperationRow> findQcInProgressPieceOperations(
            UUID scProductId, UUID snapshotStepId, UUID qcStartedBy) {
        return findQcInProgressPieceOperations(scProductId, snapshotStepId);
    }

    default List<QcPieceOperationRow> findQcPieceOperationsForStep(
            UUID scProductId, UUID snapshotStepId, Set<String> statuses) {
        return List.of();
    }

    default java.util.Map<UUID, QcAssignmentAndRemarkRow> findQcAssignmentAndRemarks(List<UUID> pieceOperationIds) {
        return java.util.Map.of();
    }

    default List<EligibleQcUserRow> findEligibleQcUsersForSection(UUID sectionId) {
        return List.of();
    }

    default boolean isEligibleQcUserForSection(UUID userId, UUID sectionId) {
        return false;
    }

    default int assignQcPieceOperations(
            List<UUID> pieceOperationIds,
            Set<String> allowedStatuses,
            UUID assigneeUserId,
            UUID actorId,
            Instant now) {
        return 0;
    }

    default List<UUID> findAssignableQcPieceOperationIds(
            UUID scProductId, UUID snapshotStepId, Set<String> allowedStatuses) {
        return List.of();
    }

    default void upsertScheduledQcInspections(List<QcInspectionClaimUpsert> rows) {
        upsertClaimedQcInspections(rows);
    }

    default int updateQcInspectionDraftNotes(List<QcInspectionDraftNoteUpdate> updates) {
        return 0;
    }

    default int bumpPieceOperationVersionsFromStatuses(
            List<UUID> pieceOperationIds, Set<String> allowedStatuses) {
        return bumpPieceOperationVersions(pieceOperationIds);
    }

    record QcInspectionDraftNoteUpdate(UUID pieceOperationId, String notes) {
    }

    default int markPieceOperationsQcDecidedFromStatuses(
            List<QcPieceOperationDecisionUpdate> updates,
            Set<String> allowedFromStatuses,
            UUID actorId,
            Instant now) {
        return markPieceOperationsQcDecided(updates, actorId, now);
    }

    default int markQcInspectionsDecided(
            List<QcInspectionDecisionUpdate> updates, UUID inspectorId, Instant now) {
        return markQcInspectionsDecided(updates, now);
    }

    record EligibleQcUserRow(UUID id, String name, String employeeId) {
    }

    record QcAssignmentAndRemarkRow(
            UUID pieceOperationId,
            UUID qcAssignedTo,
            String qcAssignedToName,
            String qcRemark) {
    }

    List<QcPieceOperationRow> findQcInProgressPieceOperations(UUID scProductId, UUID snapshotStepId);

    List<QcPieceOperationRow> lockPieceOperationsForQcGrid(List<UUID> pieceOperationIds);

    List<QcPieceOperationRow> findPieceOperationsForQcGrid(List<UUID> pieceOperationIds);

    List<QcStepParameterSpecRow> findStepParameterSpecs(UUID snapshotStepId);

    List<OperatorSubmittedValueRow> findSubmittedOperatorValues(List<UUID> pieceOperationIds);

    List<MeasurementValueRow> findMeasurementValuesByPieceOperationIds(List<UUID> pieceOperationIds);

    void upsertDraftMeasurementValues(List<QcDraftValueUpsert> values, UUID actorId, Instant now);

    int bumpPieceOperationVersions(List<UUID> pieceOperationIds);

    default void lockDailyPriorityEntries(UUID scProductId, UUID snapshotStepId) {
    }

    int deleteBlankOptionalQcDrafts(List<UUID> pieceOperationIds);

    int markMeasurementValuesSubmitted(List<QcSubmittedValueUpdate> updates, UUID actorId, Instant now);

    int markPieceOperationsQcDecided(List<QcPieceOperationDecisionUpdate> updates, UUID actorId, Instant now);

    default int markPieceOperationsQcDecided(
            List<QcPieceOperationDecisionUpdate> updates,
            boolean stampVendorSubmittedAt,
            UUID actorId,
            Instant now) {
        return markPieceOperationsQcDecided(updates, actorId, now);
    }

    default List<VendorReturnOperationRow> lockVendorPieceOperationsForReturn(List<UUID> pieceOperationIds) {
        return List.of();
    }

    default int markVendorPieceOperationsQcPending(List<UUID> pieceOperationIds, Instant submittedAt) {
        return 0;
    }

    default int deleteAllDraftMeasurementValues(List<UUID> pieceOperationIds) {
        return 0;
    }

    default int releaseClaimedQcInspections(List<UUID> pieceOperationIds) {
        return 0;
    }

    default int releasePieceOperationsFromQc(List<QcPieceOperationReleaseUpdate> updates) {
        return 0;
    }

    int markQcInspectionsDecided(List<QcInspectionDecisionUpdate> updates, Instant now);

    List<QcPieceLockRow> lockPiecesByIdOrder(List<UUID> pieceIds);

    List<NextOperationCandidateRow> findNextPendingOperationsForPieces(List<UUID> pieceIds);

    default List<UUID> findPiecesWithUnresolvedOperations(List<UUID> pieceIds, List<UUID> excludePieceOperationIds) {
        return List.of();
    }

    int markPieceOperationsReady(List<UUID> pieceOperationIds);

    int updatePiecesStatus(List<QcPieceStatusUpdate> updates, Instant now);

    void insertPieceEvents(List<QcPieceEventInsert> events);

    default VendorFallbackCapacity checkUntrackedVendorFallbackCapacity(
            UUID scProductId, UUID snapshotStepId, List<UUID> excludePieceOpIds) {
        return new VendorFallbackCapacity(Integer.MAX_VALUE, 0);
    }

    default java.util.Map<UUID, QcVendorDcInfo> findVendorDcInfoByTrackerIds(List<UUID> trackerIds) {
        return java.util.Map.of();
    }

    record QcVendorDcInfo(UUID dcId, String dcNumber, String vendorName) {
    }

    record VendorFallbackCapacity(int remainingEligible, int outstandingCount) {
    }

    record QcStepContextRow(
            UUID scId,
            UUID scProductId,
            UUID snapshotStepId,
            UUID operationId,
            UUID sectionId,
            String operationKind,
            String scStatus) {
    }

    record QcPieceOperationRow(
            UUID id,
            UUID scId,
            UUID pieceId,
            UUID scProductId,
            UUID snapshotStepId,
            int stepOrder,
            String serialNumber,
            String status,
            String pieceStatus,
            UUID qcStartedBy,
            String qcStartedByName,
            Instant qcStartedAt,
            UUID qcDecidedBy,
            Instant qcDecidedAt,
            long version,
            UUID activeQcInspectionId,
            UUID vendorDcTrackerId,
            String vendorDcStatus,
            String previousOperationStatus,
            Set<UUID> operatorSubmitterIds,
            UUID vendorMarkId) {

        public QcPieceOperationRow {
            operatorSubmitterIds = operatorSubmitterIds == null ? Set.of() : Set.copyOf(operatorSubmitterIds);
        }

        public QcPieceOperationRow(
                UUID id,
                UUID scId,
                UUID pieceId,
                UUID scProductId,
                UUID snapshotStepId,
                int stepOrder,
                String serialNumber,
                String status,
                String pieceStatus,
                UUID qcStartedBy,
                String qcStartedByName,
                Instant qcStartedAt,
                UUID qcDecidedBy,
                Instant qcDecidedAt,
                long version,
                UUID activeQcInspectionId,
                UUID vendorDcTrackerId,
                String vendorDcStatus,
                String previousOperationStatus,
                Set<UUID> operatorSubmitterIds) {
            this(id, scId, pieceId, scProductId, snapshotStepId, stepOrder, serialNumber, status, pieceStatus,
                    qcStartedBy, qcStartedByName, qcStartedAt, qcDecidedBy, qcDecidedAt, version,
                    activeQcInspectionId, vendorDcTrackerId, vendorDcStatus, previousOperationStatus,
                    operatorSubmitterIds, null);
        }

        public QcPieceOperationRow(
                UUID id,
                UUID scId,
                UUID pieceId,
                UUID scProductId,
                UUID snapshotStepId,
                int stepOrder,
                String serialNumber,
                String status,
                String pieceStatus,
                UUID qcStartedBy,
                String qcStartedByName,
                Instant qcStartedAt,
                UUID qcDecidedBy,
                Instant qcDecidedAt,
                long version,
                UUID activeQcInspectionId) {
            this(id, scId, pieceId, scProductId, snapshotStepId, stepOrder, serialNumber, status, pieceStatus,
                    qcStartedBy, qcStartedByName, qcStartedAt, qcDecidedBy, qcDecidedAt, version,
                    activeQcInspectionId, null, null, null, Set.of());
        }

        public QcPieceOperationRow(
                UUID id,
                UUID scId,
                UUID pieceId,
                UUID scProductId,
                UUID snapshotStepId,
                int stepOrder,
                String serialNumber,
                String status,
                String pieceStatus,
                UUID qcStartedBy,
                String qcStartedByName,
                Instant qcStartedAt,
                UUID qcDecidedBy,
                Instant qcDecidedAt,
                long version) {
            this(id, scId, pieceId, scProductId, snapshotStepId, stepOrder, serialNumber, status, pieceStatus,
                    qcStartedBy, qcStartedByName, qcStartedAt, qcDecidedBy, qcDecidedAt, version,
                    null, null, null, null, Set.of());
        }

        public QcPieceOperationRow(
                UUID id,
                UUID scId,
                UUID pieceId,
                UUID scProductId,
                UUID snapshotStepId,
                int stepOrder,
                String serialNumber,
                String status,
                String pieceStatus,
                UUID qcStartedBy,
                Instant qcStartedAt,
                UUID qcDecidedBy,
                Instant qcDecidedAt,
                long version) {
            this(id, scId, pieceId, scProductId, snapshotStepId, stepOrder, serialNumber, status, pieceStatus,
                    qcStartedBy, null, qcStartedAt, qcDecidedBy, qcDecidedAt, version,
                    null, null, null, null, Set.of());
        }
    }

    record VendorReturnOperationRow(
            UUID id,
            UUID scId,
            UUID pieceId,
            UUID scProductId,
            UUID snapshotStepId,
            int stepOrder,
            String serialNumber,
            String status,
            String pieceStatus,
            String scStatus,
            String operationKind,
            UUID vendorDcTrackerId,
            String vendorDcStatus,
            long version) {
    }

    record QcPieceOperationReleaseUpdate(
            UUID pieceOperationId,
            String targetStatus) {
    }

    record QcInspectionClaimUpsert(
            UUID id,
            UUID scId,
            UUID pieceId,
            UUID pieceOperationId,
            UUID inspectorId,
            QcInspectionDecision decision,
            Instant startedAt) {
    }

    record QcStepParameterSpecRow(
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
    }

    record OperatorSubmittedValueRow(
            UUID pieceOperationId,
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
            String result,
            Instant submittedAt,
            UUID submittedBy) {
    }

    record MeasurementValueRow(
            UUID id,
            UUID qcInspectionId,
            UUID pieceOperationId,
            UUID stepParameterId,
            QcValueStatus status,
            BigDecimal valNumeric,
            Boolean valBool,
            String valText,
            String valOptionCode,
            String valOptionLabel,
            UUID valFileId,
            String result,
            Instant updatedAt,
            UUID updatedBy,
            Instant submittedAt,
            UUID submittedBy) {
    }

    record QcDraftValueUpsert(
            UUID id,
            UUID scId,
            UUID qcInspectionId,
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

    record QcSubmittedValueUpdate(
            UUID pieceOperationId,
            UUID stepParameterId,
            BigDecimal judgedMin,
            BigDecimal judgedMax,
            BigDecimal judgedTarget,
            String result) {
    }

    record QcPieceOperationDecisionUpdate(
            UUID pieceOperationId,
            String targetStatus) {
    }

    record QcInspectionDecisionUpdate(
            UUID pieceOperationId,
            QcInspectionDecision decision,
            String notes) {
    }

    record QcPieceLockRow(
            UUID pieceId,
            UUID scId,
            UUID scProductId,
            String status,
            long version) {
    }

    record NextOperationCandidateRow(
            UUID pieceId,
            UUID nextPieceOperationId,
            UUID nextSnapshotStepId,
            int nextStepOrder,
            String nextOperationKind) {
    }

    record QcPieceStatusUpdate(
            UUID pieceId,
            String targetStatus) {
    }

    record QcPieceEventInsert(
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
