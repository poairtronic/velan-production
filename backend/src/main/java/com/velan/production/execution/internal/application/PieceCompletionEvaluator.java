package com.velan.production.execution.internal.application;

import com.velan.production.execution.api.PieceCompletionPort;
import com.velan.production.execution.internal.domain.EvaluationResult;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Set;
import java.util.UUID;

/**
 * Centralized Phase 36.2 Piece Production Completion Evaluator.
 *
 * <p>Determines whether an individual piece has completed all required manufacturing
 * operations, has no unresolved QC exceptions, and has no outstanding vendor
 * processing, then atomically transitions it to {@code COMPLETED} with an audit event.
 */
@Service
public class PieceCompletionEvaluator implements PieceCompletionPort {

    private static final Set<String> INELIGIBLE_STATUSES = Set.of(
            "SCRAPPED",
            "REJECTED",
            "CANCELLED",
            "AWAITING_REPLACEMENT_RELEASE"
    );

    private final PieceCompletionRepository repository;

    public PieceCompletionEvaluator(PieceCompletionRepository repository) {
        this.repository = repository;
    }

    @Override
    @Transactional
    public void evaluateAndCompleteIfEligible(UUID pieceId, UUID actorId) {
        evaluateAndComplete(pieceId, actorId);
    }

    @Transactional
    public EvaluationResult evaluateAndComplete(UUID pieceId, UUID actorId) {
        var maybePiece = repository.findAndLockPiece(pieceId);
        if (maybePiece.isEmpty()) {
            return EvaluationResult.PIECE_NOT_FOUND;
        }

        var piece = maybePiece.get();
        if ("COMPLETED".equals(piece.status())) {
            return EvaluationResult.ALREADY_COMPLETED;
        }
        if (INELIGIBLE_STATUSES.contains(piece.status())) {
            return EvaluationResult.INELIGIBLE_STATUS;
        }

        var ops = repository.summarizeOperations(pieceId);
        if (ops.totalRequired() == 0) {
            return EvaluationResult.NO_REQUIRED_OPERATIONS;
        }
        if (ops.acceptedTerminal() < ops.totalRequired()) {
            return EvaluationResult.PENDING_OPERATIONS;
        }

        if (repository.hasOpenQcExceptions(pieceId)) {
            return EvaluationResult.OPEN_QC_EXCEPTIONS;
        }

        if (repository.hasOpenVendorTrackers(pieceId)) {
            return EvaluationResult.OPEN_VENDOR_PROCESSING;
        }

        boolean updated = repository.markPieceCompleted(pieceId, piece.version());
        if (!updated) {
            return EvaluationResult.CONCURRENT_MODIFICATION;
        }

        repository.recordCompletionEvent(
                piece.scId(),
                pieceId,
                piece.status(),
                actorId,
                "Piece automatically marked COMPLETED by Phase 36.2 PieceCompletionEvaluator"
        );
        return EvaluationResult.COMPLETED;
    }
}
