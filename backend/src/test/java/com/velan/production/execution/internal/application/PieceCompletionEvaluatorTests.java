package com.velan.production.execution.internal.application;

import com.velan.production.execution.internal.domain.EvaluationResult;
import com.velan.production.execution.internal.application.PieceCompletionRepository.OperationSummary;
import com.velan.production.execution.internal.application.PieceCompletionRepository.PieceSnapshot;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PieceCompletionEvaluatorTests {

    private final PieceCompletionRepository repository = mock(PieceCompletionRepository.class);
    private final PieceCompletionEvaluator evaluator = new PieceCompletionEvaluator(repository);

    private final UUID pieceId = UUID.randomUUID();
    private final UUID scId = UUID.randomUUID();
    private final UUID actorId = UUID.randomUUID();

    @Test
    void completesPieceWhenAllRequiredOperationsPassedAndNoBlockers() {
        when(repository.findAndLockPiece(pieceId))
                .thenReturn(Optional.of(new PieceSnapshot(pieceId, scId, "IN_PRODUCTION", 3L)));
        when(repository.summarizeOperations(pieceId)).thenReturn(new OperationSummary(4, 4));
        when(repository.hasOpenQcExceptions(pieceId)).thenReturn(false);
        when(repository.hasOpenVendorTrackers(pieceId)).thenReturn(false);
        when(repository.markPieceCompleted(pieceId, 3L)).thenReturn(true);

        var result = evaluator.evaluateAndComplete(pieceId, actorId);

        assertEquals(EvaluationResult.COMPLETED, result);
        verify(repository).recordCompletionEvent(eq(scId), eq(pieceId), eq("IN_PRODUCTION"), eq(actorId), any());
    }

    @Test
    void completesPieceWhenOperationsIncludeConcessionAcceptedAndBypassed() {
        when(repository.findAndLockPiece(pieceId))
                .thenReturn(Optional.of(new PieceSnapshot(pieceId, scId, "IN_PRODUCTION_REWORK", 1L)));
        when(repository.summarizeOperations(pieceId)).thenReturn(new OperationSummary(3, 3));
        when(repository.hasOpenQcExceptions(pieceId)).thenReturn(false);
        when(repository.hasOpenVendorTrackers(pieceId)).thenReturn(false);
        when(repository.markPieceCompleted(pieceId, 1L)).thenReturn(true);

        var result = evaluator.evaluateAndComplete(pieceId, actorId);

        assertEquals(EvaluationResult.COMPLETED, result);
        verify(repository).recordCompletionEvent(eq(scId), eq(pieceId), eq("IN_PRODUCTION_REWORK"), eq(actorId), any());
    }

    @Test
    void doesNotCompleteWhenOperationsArePendingFailedOrQcInProgress() {
        when(repository.findAndLockPiece(pieceId))
                .thenReturn(Optional.of(new PieceSnapshot(pieceId, scId, "IN_PRODUCTION", 1L)));
        when(repository.summarizeOperations(pieceId)).thenReturn(new OperationSummary(4, 3));

        var result = evaluator.evaluateAndComplete(pieceId, actorId);

        assertEquals(EvaluationResult.PENDING_OPERATIONS, result);
        verify(repository, never()).markPieceCompleted(any(), eq(1L));
    }

    @Test
    void doesNotCompleteWhenUnresolvedQcExceptionsExist() {
        when(repository.findAndLockPiece(pieceId))
                .thenReturn(Optional.of(new PieceSnapshot(pieceId, scId, "ON_HOLD_QC_FAILED", 2L)));
        when(repository.summarizeOperations(pieceId)).thenReturn(new OperationSummary(3, 3));
        when(repository.hasOpenQcExceptions(pieceId)).thenReturn(true);

        var result = evaluator.evaluateAndComplete(pieceId, actorId);

        assertEquals(EvaluationResult.OPEN_QC_EXCEPTIONS, result);
        verify(repository, never()).markPieceCompleted(any(), eq(2L));
    }

    @Test
    void doesNotCompleteWhenVendorTrackersAreOpenOrSubsequentOperationsPending() {
        when(repository.findAndLockPiece(pieceId))
                .thenReturn(Optional.of(new PieceSnapshot(pieceId, scId, "IN_PRODUCTION", 2L)));
        when(repository.summarizeOperations(pieceId)).thenReturn(new OperationSummary(3, 3));
        when(repository.hasOpenQcExceptions(pieceId)).thenReturn(false);
        when(repository.hasOpenVendorTrackers(pieceId)).thenReturn(true);

        var result = evaluator.evaluateAndComplete(pieceId, actorId);

        assertEquals(EvaluationResult.OPEN_VENDOR_PROCESSING, result);
        verify(repository, never()).markPieceCompleted(any(), eq(2L));
    }

    @Test
    void rejectsIneligibleStatusesScrappedRejectedCancelledAndAwaitingReplacementRelease() {
        for (String status : new String[]{"SCRAPPED", "REJECTED", "CANCELLED", "AWAITING_REPLACEMENT_RELEASE"}) {
            when(repository.findAndLockPiece(pieceId))
                    .thenReturn(Optional.of(new PieceSnapshot(pieceId, scId, status, 1L)));

            var result = evaluator.evaluateAndComplete(pieceId, actorId);

            assertEquals(EvaluationResult.INELIGIBLE_STATUS, result);
        }
    }

    @Test
    void isIdempotentWhenAlreadyCompletedAndGuardsConcurrentModification() {
        when(repository.findAndLockPiece(pieceId))
                .thenReturn(Optional.of(new PieceSnapshot(pieceId, scId, "COMPLETED", 5L)));
        assertEquals(EvaluationResult.ALREADY_COMPLETED, evaluator.evaluateAndComplete(pieceId, actorId));

        when(repository.findAndLockPiece(pieceId))
                .thenReturn(Optional.of(new PieceSnapshot(pieceId, scId, "IN_PRODUCTION", 5L)));
        when(repository.summarizeOperations(pieceId)).thenReturn(new OperationSummary(2, 2));
        when(repository.hasOpenQcExceptions(pieceId)).thenReturn(false);
        when(repository.hasOpenVendorTrackers(pieceId)).thenReturn(false);
        when(repository.markPieceCompleted(pieceId, 5L)).thenReturn(false);

        assertEquals(EvaluationResult.CONCURRENT_MODIFICATION, evaluator.evaluateAndComplete(pieceId, actorId));
        verify(repository, never()).recordCompletionEvent(any(), any(), any(), any(), any());
    }
}
