package com.velan.production.execution.internal.application;

import com.velan.production.execution.internal.application.ProductSetCompletionService.SetCompletionSummary;
import com.velan.production.execution.internal.application.ScCompletionRepository.ScSummaryRow;
import com.velan.production.shared.audit.AuditService;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ScCompletionServiceTests {

    private final ScCompletionRepository repository = mock(ScCompletionRepository.class);
    private final ProductSetCompletionService setCompletionService = mock(ProductSetCompletionService.class);
    private final AuditService auditService = mock(AuditService.class);
    private final ScCompletionService service = new ScCompletionService(repository, setCompletionService, auditService);

    private final UUID scId = UUID.randomUUID();
    private final UUID actorId = UUID.randomUUID();

    @Test
    void marksScProductionCompleteWhenAllSetsAreComplete() {
        when(setCompletionService.recalculateForSc(scId)).thenReturn(List.of(
                new SetCompletionSummary(UUID.randomUUID(), "SET-1", "Set 1", 5, 5, 0, true),
                new SetCompletionSummary(UUID.randomUUID(), "IND-2", "Ind 2", 3, 3, 0, true)));
        when(repository.findAndLockSummary(scId)).thenReturn(Optional.empty());

        var result = service.recalculateForSc(scId, actorId);

        assertEquals(ScCompletionService.STAGE_PRODUCTION_COMPLETE, result.lifecycleStage());
        assertEquals(8, result.totalSets());
        assertEquals(8, result.completedSets());
        assertEquals(0, result.pendingSets());
        assertNotNull(result.productionCompletedAt());
        verify(auditService).record(any(), eq(actorId), eq(null));
    }

    @Test
    void keepsScBuildingWhenAnySetIsIncomplete() {
        when(setCompletionService.recalculateForSc(scId)).thenReturn(List.of(
                new SetCompletionSummary(UUID.randomUUID(), "SET-1", "Set 1", 5, 5, 0, true),
                new SetCompletionSummary(UUID.randomUUID(), "SET-2", "Set 2", 5, 4, 1, false)));
        when(repository.findAndLockSummary(scId)).thenReturn(Optional.empty());

        var result = service.recalculateForSc(scId, actorId);

        assertEquals(ScCompletionService.STAGE_BUILDING, result.lifecycleStage());
        assertEquals(10, result.totalSets());
        assertEquals(9, result.completedSets());
        assertEquals(1, result.pendingSets());
        assertNull(result.productionCompletedAt());
        verify(auditService, never()).record(any(), any(), any());
    }

    @Test
    void neverMarksScCompleteWhenNoSetConfigurationExists() {
        when(setCompletionService.recalculateForSc(scId)).thenReturn(List.of());
        when(repository.findAndLockSummary(scId)).thenReturn(Optional.empty());

        var result = service.recalculateForSc(scId, actorId);

        assertEquals(ScCompletionService.STAGE_BUILDING, result.lifecycleStage());
        assertEquals(0, result.totalSets());
        assertNull(result.productionCompletedAt());
    }

    @Test
    void isIdempotentWhenRepeatedRecalculationProducesNoChange() {
        Instant completedAt = Instant.now();
        when(setCompletionService.recalculateForSc(scId)).thenReturn(List.of(
                new SetCompletionSummary(UUID.randomUUID(), "SET-1", "Set 1", 5, 5, 0, true)));
        when(repository.findAndLockSummary(scId)).thenReturn(Optional.of(
                new ScSummaryRow(scId, ScCompletionService.STAGE_PRODUCTION_COMPLETE, 5, 5, 0, completedAt, 2L)));

        var result = service.recalculateForSc(scId, actorId);

        assertEquals(ScCompletionService.STAGE_PRODUCTION_COMPLETE, result.lifecycleStage());
        verify(repository, never()).updateSummary(any(), anyString(), anyInt(), anyInt(), anyInt(), any(), anyLong());
        verify(auditService, never()).record(any(), any(), any());
    }
}
