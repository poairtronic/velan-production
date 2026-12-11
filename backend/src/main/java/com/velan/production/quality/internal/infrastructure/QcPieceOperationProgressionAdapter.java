package com.velan.production.quality.internal.infrastructure;

import com.velan.production.quality.api.PieceOperationProgressionPort;
import com.velan.production.quality.internal.domain.QcExecutionRepository;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
public class QcPieceOperationProgressionAdapter implements PieceOperationProgressionPort {

    private final QcExecutionRepository qcExecutionRepository;

    public QcPieceOperationProgressionAdapter(QcExecutionRepository qcExecutionRepository) {
        this.qcExecutionRepository = Objects.requireNonNull(
                qcExecutionRepository, "qcExecutionRepository must not be null");
    }

    @Override
    public List<NextOperationCandidate> findNextPendingOperationsForPieces(List<UUID> pieceIds) {
        return qcExecutionRepository.findNextPendingOperationsForPieces(pieceIds).stream()
                .map(row -> new NextOperationCandidate(
                        row.pieceId(),
                        row.nextPieceOperationId(),
                        row.nextSnapshotStepId(),
                        row.nextStepOrder(),
                        row.nextOperationKind()))
                .toList();
    }

    @Override
    public List<UUID> findPiecesWithUnresolvedOperations(List<UUID> pieceIds, List<UUID> excludePieceOperationIds) {
        return qcExecutionRepository.findPiecesWithUnresolvedOperations(pieceIds, excludePieceOperationIds);
    }

    @Override
    public int markPieceOperationsReady(List<UUID> pieceOperationIds) {
        return qcExecutionRepository.markPieceOperationsReady(pieceOperationIds);
    }
}
