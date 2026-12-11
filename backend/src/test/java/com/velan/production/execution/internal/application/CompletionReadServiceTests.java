package com.velan.production.execution.internal.application;

import com.velan.production.execution.internal.application.CompletionReadRepository.PieceWorklistRow;
import com.velan.production.execution.internal.application.CompletionReadRepository.ProductBreakdownRow;
import com.velan.production.execution.internal.application.CompletionReadRepository.ScOverviewRow;
import com.velan.production.execution.internal.application.CompletionReadRepository.SetWorklistRow;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CompletionReadServiceTests {

    private final CompletionReadRepository repository = mock(CompletionReadRepository.class);
    private final CompletionReadService service = new CompletionReadService(repository);

    private final UUID scId = UUID.randomUUID();
    private final UUID scProductId = UUID.randomUUID();

    @Test
    void returnsScOverviewWithProductBreakdown() {
        when(repository.findScOverview(scId)).thenReturn(Optional.of(
                new ScOverviewRow(scId, "SC-002", "ACTIVE", "BUILDING", 5, 3, 2, null)));
        when(repository.findProductBreakdown(scId)).thenReturn(List.of(
                new ProductBreakdownRow(scProductId, UUID.randomUUID(), "APG", 5, 3, 2)));

        var result = service.getScOverview(scId);

        assertTrue(result.isPresent());
        assertEquals("SC-002", result.get().overview().scNumber());
        assertEquals(1, result.get().products().size());
        assertEquals(2, result.get().products().get(0).pendingPieces());
    }

    @Test
    void returnsEmptyWhenScMissing() {
        when(repository.findScOverview(scId)).thenReturn(Optional.empty());
        assertTrue(service.getScOverview(scId).isEmpty());
    }

    @Test
    void clampsPaginationAndFiltersPieceWorklistByBlockedReason() {
        var p1 = new PieceWorklistRow(UUID.randomUUID(), "SN-1", scProductId, "APG", "COMPLETED", false, 3, 3, 0, 0);
        var p2 = new PieceWorklistRow(UUID.randomUUID(), "SN-2", scProductId, "APG", "IN_PRODUCTION", false, 3, 2, 0, 0);
        var p3 = new PieceWorklistRow(UUID.randomUUID(), "SN-3", scProductId, "APG", "ON_HOLD_QC_FAILED", false, 3, 3, 1, 0);
        when(repository.findPieceWorklist(scId, scProductId, null, 200, 0)).thenReturn(List.of(p1, p2, p3));

        var blockedByOps = service.getPieceWorklist(scId, scProductId, null, "PENDING_OPERATIONS", 0, 500);
        assertEquals(1, blockedByOps.size());
        assertEquals("SN-2", blockedByOps.get(0).serialNumber());
        assertFalse(blockedByOps.get(0).productionComplete());

        var blockedByQc = service.getPieceWorklist(scId, scProductId, null, "OPEN_QC_EXCEPTIONS", 0, 500);
        assertEquals(1, blockedByQc.size());
        assertEquals("SN-3", blockedByQc.get(0).serialNumber());
    }

    @Test
    void delegatesSetWorklistWithPagination() {
        when(repository.findSetWorklist(scId, false, 50, 50)).thenReturn(List.of(
                new SetWorklistRow(UUID.randomUUID(), "SET-1", "Set 1", false, 5, 3, 2, false)));

        var sets = service.getSetWorklist(scId, false, 1, 50);
        assertEquals(1, sets.size());
        assertEquals(2, sets.get(0).pendingSetQty());
    }
}
