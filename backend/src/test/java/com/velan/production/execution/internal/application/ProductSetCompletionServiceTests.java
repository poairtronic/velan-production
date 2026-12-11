package com.velan.production.execution.internal.application;

import com.velan.production.execution.internal.application.ProductSetCompletionRepository.SetComponentRow;
import com.velan.production.execution.internal.application.ProductSetCompletionRepository.SetDefinitionRow;
import com.velan.production.execution.internal.application.ProductSetCompletionService.ComponentSpec;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ProductSetCompletionServiceTests {

    private final ProductSetCompletionRepository repository = mock(ProductSetCompletionRepository.class);
    private final ProductSetCompletionService service = new ProductSetCompletionService(repository);

    private final UUID scId = UUID.randomUUID();
    private final UUID setId = UUID.randomUUID();
    private final UUID apgId = UUID.randomUUID();
    private final UUID srgId = UUID.randomUUID();
    private final UUID jigId = UUID.randomUUID();

    @Test
    void calculatesIndependentProductCompletion() {
        when(repository.findAndLockSetsByScId(scId)).thenReturn(List.of(
                new SetDefinitionRow(setId, scId, "IND-APG", "APG", 5, 0, true, 0L)));
        when(repository.findComponentsBySetId(setId)).thenReturn(List.of(
                new SetComponentRow(UUID.randomUUID(), setId, apgId, 1)));
        when(repository.countEligibleCompletedPieces(apgId)).thenReturn(5);

        var result = service.recalculateForSc(scId);

        assertEquals(1, result.size());
        assertEquals(5, result.get(0).completedSetQty());
        assertEquals(0, result.get(0).pendingSetQty());
        assertTrue(result.get(0).complete());
        verify(repository).updateCompletedSetQty(setId, 5, 0L);
    }

    @Test
    void calculatesMultiProductSetWithDifferentComponentQuantitiesAndPartialCompletion() {
        when(repository.findAndLockSetsByScId(scId)).thenReturn(List.of(
                new SetDefinitionRow(setId, scId, "SET-1", "Valve Assembly", 10, 0, false, 0L)));
        when(repository.findComponentsBySetId(setId)).thenReturn(List.of(
                new SetComponentRow(UUID.randomUUID(), setId, apgId, 1),
                new SetComponentRow(UUID.randomUUID(), setId, srgId, 2),
                new SetComponentRow(UUID.randomUUID(), setId, jigId, 4)));
        when(repository.countEligibleCompletedPieces(apgId)).thenReturn(8);
        when(repository.countEligibleCompletedPieces(srgId)).thenReturn(10); // supports 5 sets
        when(repository.countEligibleCompletedPieces(jigId)).thenReturn(15); // supports 3 sets

        var result = service.recalculateForSc(scId);

        assertEquals(3, result.get(0).completedSetQty());
        assertEquals(7, result.get(0).pendingSetQty());
        assertFalse(result.get(0).complete());
    }

    @Test
    void capsCompletedSetsAtOrderedQtyWhenReplacementPiecesExist() {
        when(repository.findAndLockSetsByScId(scId)).thenReturn(List.of(
                new SetDefinitionRow(setId, scId, "IND-APG", "APG", 5, 4, true, 2L)));
        when(repository.findComponentsBySetId(setId)).thenReturn(List.of(
                new SetComponentRow(UUID.randomUUID(), setId, apgId, 1)));
        when(repository.countEligibleCompletedPieces(apgId)).thenReturn(7); // e.g., extra replacement completed

        var result = service.recalculateForSc(scId);

        assertEquals(5, result.get(0).completedSetQty());
        assertTrue(result.get(0).complete());
        verify(repository).updateCompletedSetQty(setId, 5, 2L);
    }

    @Test
    void recalculatesDownwardIfPieceBecomesIneligibleAfterCompletion() {
        when(repository.findAndLockSetsByScId(scId)).thenReturn(List.of(
                new SetDefinitionRow(setId, scId, "IND-APG", "APG", 5, 5, true, 3L)));
        when(repository.findComponentsBySetId(setId)).thenReturn(List.of(
                new SetComponentRow(UUID.randomUUID(), setId, apgId, 1)));
        when(repository.countEligibleCompletedPieces(apgId)).thenReturn(4);

        var result = service.recalculateForSc(scId);

        assertEquals(4, result.get(0).completedSetQty());
        assertFalse(result.get(0).complete());
        verify(repository).updateCompletedSetQty(setId, 4, 3L);
    }

    @Test
    void skipsUpdateWhenCompletedSetQtyUnchanged() {
        when(repository.findAndLockSetsByScId(scId)).thenReturn(List.of(
                new SetDefinitionRow(setId, scId, "IND-APG", "APG", 5, 3, true, 1L)));
        when(repository.findComponentsBySetId(setId)).thenReturn(List.of(
                new SetComponentRow(UUID.randomUUID(), setId, apgId, 1)));
        when(repository.countEligibleCompletedPieces(apgId)).thenReturn(3);

        service.recalculateForSc(scId);

        verify(repository, never()).updateCompletedSetQty(eq(setId), anyInt(), anyLong());
    }

    @Test
    void rejectsSetDefinitionExceedingScOrderedQuantity() {
        when(repository.findScProductOrderedQty(scId, apgId)).thenReturn(Optional.of(5));

        assertThrows(IllegalArgumentException.class, () ->
                service.defineSet(scId, "SET-1", "Set 1", 3, false, List.of(new ComponentSpec(apgId, 2))));
    }
}
