package com.velan.production.quality.internal.application;

import com.velan.production.execution.api.CompletionRecalculationPort;
import com.velan.production.quality.api.VendorQcFinalizerPort;
import com.velan.production.quality.internal.domain.QcExecutionRepository;
import com.velan.production.quality.internal.domain.QcInspectionDecision;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class VendorQcFinalizerService implements VendorQcFinalizerPort {

    private final QcExecutionRepository repository;
    private final QcExceptionService qcExceptionService;
    private final CompletionRecalculationPort completionRecalculationPort;
    private final NamedParameterJdbcTemplate jdbc;

    public VendorQcFinalizerService(
            QcExecutionRepository repository,
            ObjectProvider<QcExceptionService> qcExceptionServiceProvider,
            ObjectProvider<CompletionRecalculationPort> completionRecalculationPortProvider,
            NamedParameterJdbcTemplate jdbc) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.qcExceptionService = qcExceptionServiceProvider.getIfAvailable();
        this.completionRecalculationPort = completionRecalculationPortProvider.getIfAvailable();
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc must not be null");
    }

    @Override
    @Transactional
    public void finalizeApprovedPieceVerdicts(List<FinalizedPieceVerdict> verdicts, UUID actorId, Instant now) {
        finalizeApprovedPieceVerdicts(verdicts, actorId, now, true);
    }

    @Override
    @Transactional
    public void finalizeApprovedPieceVerdicts(
            List<FinalizedPieceVerdict> verdicts, UUID actorId, Instant now, boolean createExceptions) {
        if (verdicts == null || verdicts.isEmpty()) {
            return;
        }
        List<UUID> passedIds = new ArrayList<>();
        List<UUID> failedIds = new ArrayList<>();
        Map<UUID, String> failReasons = new LinkedHashMap<>();
        List<QcExecutionRepository.QcPieceOperationDecisionUpdate> opUpdates = new ArrayList<>();
        List<QcExecutionRepository.QcInspectionDecisionUpdate> inspUpdates = new ArrayList<>();
        List<QcExecutionRepository.QcPieceStatusUpdate> pieceStatusUpdates = new ArrayList<>();
        List<QcExecutionRepository.QcPieceEventInsert> events = new ArrayList<>();

        Map<UUID, FinalizedPieceVerdict> byOpId = new LinkedHashMap<>();
        for (FinalizedPieceVerdict v : verdicts) {
            byOpId.put(v.pieceOperationId(), v);
            boolean isFail = "FAIL".equalsIgnoreCase(v.verdict());
            String targetOpStatus = isFail ? "FAILED" : "PASSED";
            opUpdates.add(new QcExecutionRepository.QcPieceOperationDecisionUpdate(v.pieceOperationId(), targetOpStatus));
            inspUpdates.add(new QcExecutionRepository.QcInspectionDecisionUpdate(
                    v.pieceOperationId(),
                    isFail ? QcInspectionDecision.FAILED : QcInspectionDecision.PASSED,
                    v.remark()));
            if (isFail) {
                failedIds.add(v.pieceOperationId());
                if (v.remark() != null && !v.remark().isBlank()) {
                    failReasons.put(v.pieceOperationId(), v.remark());
                }
            } else {
                passedIds.add(v.pieceOperationId());
            }
        }

        repository.markPieceOperationsQcDecidedFromStatuses(
                opUpdates, Set.of("QC_PENDING", "QC_IN_PROGRESS"), actorId, now);
        repository.markQcInspectionsDecided(inspUpdates, actorId, now);

        for (UUID opId : failedIds) {
            FinalizedPieceVerdict v = byOpId.get(opId);
            events.add(new QcExecutionRepository.QcPieceEventInsert(
                    UUID.randomUUID(),
                    v.scId(),
                    v.pieceId(),
                    opId,
                    QcExecutionService.EVENT_QC_FAILED,
                    v.fromOpStatus(),
                    "FAILED",
                    actorId,
                    now,
                    v.remark()));
            pieceStatusUpdates.add(new QcExecutionRepository.QcPieceStatusUpdate(v.pieceId(), "ON_HOLD_QC_FAILED"));
            events.add(new QcExecutionRepository.QcPieceEventInsert(
                    UUID.randomUUID(),
                    v.scId(),
                    v.pieceId(),
                    opId,
                    QcExecutionService.EVENT_PIECE_ON_HOLD_QC_FAILED,
                    v.fromPieceStatus(),
                    "ON_HOLD_QC_FAILED",
                    actorId,
                    now,
                    v.remark()));
        }

        if (createExceptions && !failedIds.isEmpty() && qcExceptionService != null) {
            qcExceptionService.createForFailedOperations(failedIds, actorId, now, failReasons);
        }

        if (!passedIds.isEmpty()) {
            List<UUID> passedPieceIds = passedIds.stream()
                    .map(id -> byOpId.get(id).pieceId())
                    .toList();
            Map<UUID, QcExecutionRepository.NextOperationCandidateRow> nextByPieceId = new HashMap<>();
            for (QcExecutionRepository.NextOperationCandidateRow next :
                    repository.findNextPendingOperationsForPieces(passedPieceIds)) {
                nextByPieceId.putIfAbsent(next.pieceId(), next);
            }

            List<UUID> noNextPieceIds = new ArrayList<>();
            List<UUID> noNextOpIds = new ArrayList<>();
            for (UUID opId : passedIds) {
                FinalizedPieceVerdict v = byOpId.get(opId);
                if (!nextByPieceId.containsKey(v.pieceId())) {
                    noNextPieceIds.add(v.pieceId());
                    noNextOpIds.add(opId);
                }
            }
            Set<UUID> unresolvedPieceIds = noNextPieceIds.isEmpty()
                    ? Set.of()
                    : Set.copyOf(repository.findPiecesWithUnresolvedOperations(noNextPieceIds, noNextOpIds));

            List<UUID> nextReadyOpIds = new ArrayList<>();
            for (UUID opId : passedIds) {
                FinalizedPieceVerdict v = byOpId.get(opId);
                events.add(new QcExecutionRepository.QcPieceEventInsert(
                        UUID.randomUUID(),
                        v.scId(),
                        v.pieceId(),
                        opId,
                        QcExecutionService.EVENT_QC_PASSED,
                        v.fromOpStatus(),
                        "PASSED",
                        actorId,
                        now,
                        v.remark()));
                QcExecutionRepository.NextOperationCandidateRow next = nextByPieceId.get(v.pieceId());
                if (next != null) {
                    nextReadyOpIds.add(next.nextPieceOperationId());
                } else if (!unresolvedPieceIds.contains(v.pieceId())) {
                    if (completionRecalculationPort == null) {
                        pieceStatusUpdates.add(new QcExecutionRepository.QcPieceStatusUpdate(v.pieceId(), "COMPLETED"));
                        events.add(new QcExecutionRepository.QcPieceEventInsert(
                                UUID.randomUUID(),
                                v.scId(),
                                v.pieceId(),
                                opId,
                                "PIECE_COMPLETED",
                                v.fromPieceStatus(),
                                "COMPLETED",
                                actorId,
                                now,
                                null));
                    }
                }
            }
            if (!nextReadyOpIds.isEmpty()) {
                repository.markPieceOperationsReady(nextReadyOpIds);
            }
        }

        if (!pieceStatusUpdates.isEmpty()) {
            repository.updatePiecesStatus(pieceStatusUpdates, now);
        }
        if (!events.isEmpty()) {
            repository.insertPieceEvents(events);
        }
        if (!passedIds.isEmpty() && completionRecalculationPort != null) {
            List<UUID> pieceIds = passedIds.stream()
                    .map(id -> byOpId.get(id).pieceId())
                    .distinct()
                    .toList();
            completionRecalculationPort.recalculateForPieces(pieceIds, actorId);
        }
    }

    @Override
    @Transactional
    public void reopenForReinspection(List<UUID> pieceOperationIds, UUID actorId, Instant now) {
        if (pieceOperationIds == null || pieceOperationIds.isEmpty()) {
            return;
        }
        jdbc.update("""
                UPDATE piece_operations
                SET status = 'QC_PENDING',
                    qc_started_at = NULL,
                    qc_started_by = NULL,
                    qc_decided_at = NULL,
                    qc_decided_by = NULL,
                    completed_at = NULL,
                    completed_by = NULL,
                    version = version + 1
                WHERE id IN (:ids)
                  AND status IN ('QC_IN_PROGRESS', 'QC_PENDING')
                """, new MapSqlParameterSource("ids", pieceOperationIds));

        jdbc.update("""
                UPDATE qc_inspections
                SET decision = 'SCHEDULED',
                    started_at = NULL,
                    notes = NULL,
                    version = version + 1
                WHERE piece_operation_id IN (:ids)
                  AND decision IN ('SCHEDULED', 'CLAIMED_IN_PROGRESS')
                """, new MapSqlParameterSource("ids", pieceOperationIds));
    }
}
