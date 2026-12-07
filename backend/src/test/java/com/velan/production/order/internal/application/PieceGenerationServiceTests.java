package com.velan.production.order.internal.application;

import com.velan.production.order.internal.domain.IntakeSource;
import com.velan.production.order.internal.domain.PieceGenerationPlanner;
import com.velan.production.order.internal.domain.ScStatus;
import com.velan.production.order.internal.domain.SizeCardHeader;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PieceGenerationServiceTests {

    private static final Instant NOW = Instant.parse("2026-12-07T04:00:00Z");

    @Test
    void refusesWhenPiecesAlreadyExist() {
        OrderRepository repository = mock(OrderRepository.class);
        AuditService auditService = mock(AuditService.class);
        PieceGenerationService service = new PieceGenerationService(repository, auditService);

        UUID scId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        when(repository.hasPiecesForSizeCard(scId)).thenReturn(true);

        assertThrows(BusinessRuleException.class, () -> service.generateForSizeCard(scId, actorId, NOW));

        verify(repository, never()).insertPiecesBatch(anyList());
        verify(repository, never()).insertPieceOperationsBatch(anyList());
        verify(auditService, never()).record(any());
        verify(auditService, never()).record(any(), any(), any());
    }

    @Test
    void generatesPiecesOperationsAndWritesOneSummaryAuditRow() {
        OrderRepository repository = mock(OrderRepository.class);
        AuditService auditService = mock(AuditService.class);
        PieceGenerationService service = new PieceGenerationService(repository, auditService);

        UUID scId = UUID.randomUUID();
        UUID poId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        UUID scProductId = UUID.randomUUID();
        UUID step1 = UUID.randomUUID();
        UUID step2 = UUID.randomUUID();

        when(repository.hasPiecesForSizeCard(scId)).thenReturn(false);
        when(repository.findSizeCardById(scId)).thenReturn(Optional.of(new SizeCardHeader(
                scId, "SC-200", poId, IntakeSource.MANUAL, ScStatus.ACTIVE,
                null, null, null, null, 1L, actorId, NOW, NOW)));
        when(repository.findProductsForGeneration(scId)).thenReturn(List.of(
                new OrderRepository.GenerationProductRow(scProductId, "Spindle", 4)));
        when(repository.findFrozenStepsForGeneration(scId)).thenReturn(List.of(
                new OrderRepository.GenerationStepRow(step1, scProductId, 3, "OPERATION"),
                new OrderRepository.GenerationStepRow(step2, scProductId, 4, "QC")));

        PieceGenerationService.PieceGenerationResult result =
                service.generateForSizeCard(scId, actorId, NOW);

        assertEquals(4, result.pieceCount());
        assertEquals(8, result.operationCount());
        assertEquals(1, result.productCounts().size());

        ArgumentCaptor<List<PieceGenerationPlanner.PieceInsert>> piecesCaptor = ArgumentCaptor.captor();
        ArgumentCaptor<List<PieceGenerationPlanner.PieceOperationInsert>> opsCaptor = ArgumentCaptor.captor();
        verify(repository).insertPiecesBatch(piecesCaptor.capture());
        verify(repository).insertPieceOperationsBatch(opsCaptor.capture());
        assertEquals(4, piecesCaptor.getValue().size());
        assertEquals(8, opsCaptor.getValue().size());

        ArgumentCaptor<AuditEvent> auditCaptor = ArgumentCaptor.forClass(AuditEvent.class);
        verify(auditService).record(auditCaptor.capture(), eq(actorId), eq(null));
        AuditEvent audit = auditCaptor.getValue();
        assertEquals(AuditAction.CREATE, audit.action());
        assertEquals("size_card_pieces", audit.entityType());
        assertEquals(scId.toString(), audit.entityId());
        assertEquals(4, audit.newValue().get("pieceCount"));
        assertEquals(8, audit.newValue().get("operationCount"));
    }
}
