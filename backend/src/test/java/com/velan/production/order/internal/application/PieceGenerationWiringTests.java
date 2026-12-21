package com.velan.production.order.internal.application;

import com.velan.production.engineering.api.ProductTemplateSnapshotService;
import com.velan.production.engineering.api.TemplateSelectionService;
import com.velan.production.order.api.CancelRecordRequest;
import com.velan.production.order.api.PurchaseOrderDetailResponse;
import com.velan.production.order.api.SelectProductTemplateRequest;
import com.velan.production.order.api.SizeCardDetailResponse;
import com.velan.production.order.api.SizeCardStartRequest;
import com.velan.production.order.api.UpdateSizeCardProductRequest;
import com.velan.production.order.internal.domain.IntakeSource;
import com.velan.production.order.internal.domain.PurchaseOrder;
import com.velan.production.order.internal.domain.PurchaseOrderStatus;
import com.velan.production.order.internal.domain.ScStatus;
import com.velan.production.order.internal.domain.SizeCardHeader;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ValidationException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PieceGenerationWiringTests {

    private static final Instant NOW = Instant.parse("2026-12-07T04:00:00Z");

    @SuppressWarnings("unchecked")
    private static ObjectProvider<Clock> fixedClockProvider() {
        ObjectProvider<Clock> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable(any())).thenReturn(Clock.fixed(NOW, ZoneOffset.UTC));
        return provider;
    }

    @Test
    void startProductionCallsGenerationAfterStatusChangeAndPropagatesFailure() {
        OrderRepository repository = mock(OrderRepository.class);
        OrderProductResolver resolver = mock(OrderProductResolver.class);
        PieceGenerationService generationService = mock(PieceGenerationService.class);
        AuditService auditService = mock(AuditService.class);
        ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);

        SizeCardService service = new SizeCardService(
                repository, resolver, new SetProductSplitter(), generationService,
                auditService, publisher, fixedClockProvider());

        UUID scId = UUID.randomUUID();
        UUID poId = UUID.randomUUID();
        UUID scProdId = UUID.randomUUID();
        UUID prodId = UUID.randomUUID();
        UUID tplId = UUID.randomUUID();
        UUID opId = UUID.randomUUID();
        UUID actorId = AuditService.SYSTEM_ACTOR_ID;

        SizeCardHeader header = new SizeCardHeader(
                scId, "SC-10", poId, IntakeSource.MANUAL, ScStatus.DRAFT_INTAKE,
                null, null, null, null, 0L, actorId, NOW, NOW);
        when(repository.lockSizeCardForUpdate(scId)).thenReturn(Optional.of(header));
        when(repository.findScProductsOrdered(eq(scId), eq(false))).thenReturn(List.of(
                new OrderRepository.ScProductLockItem(scProdId, prodId, "Body", true, true)));
        when(repository.findFrozenStepsForStartReadiness(scId)).thenReturn(List.of(
                new OrderRepository.FrozenStepReadinessRow(scProdId, "DESIGN", tplId, null, null, null),
                new OrderRepository.FrozenStepReadinessRow(scProdId, "RM", tplId, null, null, null),
                new OrderRepository.FrozenStepReadinessRow(scProdId, "OPERATION", tplId, opId, "OP1", true)));
        when(repository.markSizeCardActive(scId, 0L, NOW)).thenReturn(1);
        when(generationService.generateForSizeCard(scId, actorId, NOW))
                .thenReturn(new PieceGenerationService.PieceGenerationResult(5, 5, List.of()));
        when(repository.findSizeCardDetail(scId)).thenReturn(Optional.of(new SizeCardDetailResponse(
                scId, "SC-10", poId, "PO-10", IntakeSource.MANUAL, ScStatus.ACTIVE,
                null, null, null, null, 1L, actorId, NOW, NOW, List.of())));

        SizeCardDetailResponse resp = service.startProduction(scId, new SizeCardStartRequest(0L));
        assertEquals(ScStatus.ACTIVE, resp.status());

        InOrder order = inOrder(repository, generationService);
        order.verify(repository).markSizeCardActive(scId, 0L, NOW);
        order.verify(generationService).generateForSizeCard(scId, actorId, NOW);

        when(generationService.generateForSizeCard(scId, actorId, NOW))
                .thenThrow(new IllegalStateException("DB insert failed"));
        assertThrows(IllegalStateException.class, () -> service.startProduction(scId, new SizeCardStartRequest(0L)));
    }

    @Test
    void selectTemplateAndProductEditsRejectWhenPiecesExist() {
        OrderRepository repository = mock(OrderRepository.class);
        TemplateSelectionService tplSelection = mock(TemplateSelectionService.class);
        ProductTemplateSnapshotService snapshotService = mock(ProductTemplateSnapshotService.class);
        AuditService auditService = mock(AuditService.class);

        UUID scId = UUID.randomUUID();
        UUID scProdId = UUID.randomUUID();
        UUID prodId = UUID.randomUUID();
        UUID tplId = UUID.randomUUID();

        when(repository.lockScProductForUpdate(scId, scProdId)).thenReturn(Optional.of(
                new OrderRepository.LockedScProduct(scProdId, scId, ScStatus.ACTIVE, prodId, "Body", 0L)));
        when(repository.hasPiecesForSizeCard(scId)).thenReturn(true);

        ProductTemplateSelectionService selectionService = new ProductTemplateSelectionService(
                repository, tplSelection, snapshotService, auditService, fixedClockProvider());
        assertThrows(BusinessRuleException.class, () -> selectionService.selectTemplate(
                scId, scProdId, new SelectProductTemplateRequest(tplId, 0L, false)));

        when(repository.lockSizeCardForUpdate(scId)).thenReturn(Optional.of(new SizeCardHeader(
                scId, "SC-10", UUID.randomUUID(), IntakeSource.MANUAL, ScStatus.ACTIVE,
                null, null, null, null, 0L, UUID.randomUUID(), NOW, NOW)));

        SizeCardProductService productService = new SizeCardProductService(
                repository, mock(OrderProductResolver.class), auditService, fixedClockProvider());
        assertThrows(BusinessRuleException.class, () -> productService.updateProduct(
                scId, scProdId, new UpdateSizeCardProductRequest("Body", 5, 0L, false, false)));
        assertThrows(BusinessRuleException.class, () -> productService.deleteProduct(scId, scProdId, 0L, false));
    }

    @Test
    void cancelCascadesOnlyForActiveAndEnforcesMoreThanTenCharReason() {
        OrderRepository repository = mock(OrderRepository.class);
        AuditService auditService = mock(AuditService.class);
        SizeCardService scService = new SizeCardService(
                repository, mock(OrderProductResolver.class), new SetProductSplitter(),
                mock(PieceGenerationService.class), auditService,
                mock(ApplicationEventPublisher.class), fixedClockProvider());
        PurchaseOrderService poService = new PurchaseOrderService(repository, auditService, fixedClockProvider());

        UUID scId = UUID.randomUUID();
        UUID poId = UUID.randomUUID();
        UUID actorId = AuditService.SYSTEM_ACTOR_ID;

        // 10-character reason rejected on SC and PO
        when(repository.lockSizeCardForUpdate(scId)).thenReturn(Optional.of(new SizeCardHeader(
                scId, "SC-1", poId, IntakeSource.MANUAL, ScStatus.ACTIVE,
                null, null, null, null, 0L, actorId, NOW, NOW)));
        ValidationException scEx = assertThrows(ValidationException.class,
                () -> scService.cancel(scId, new CancelRecordRequest("1234567890", 0L)));
        assertTrue(scEx.getMessage().contains("more than 10 characters"));

        when(repository.lockPurchaseOrderForUpdate(poId)).thenReturn(Optional.of(new PurchaseOrder(
                poId, "PO-1", IntakeSource.MANUAL, null, PurchaseOrderStatus.ACTIVE,
                null, null, null, 0L, actorId, NOW, NOW)));
        ValidationException poEx = assertThrows(ValidationException.class,
                () -> poService.cancel(poId, new CancelRecordRequest("1234567890", 0L)));
        assertTrue(poEx.getMessage().contains("more than 10 characters"));

        // 11-character reason accepted on PO
        when(repository.countNonCancelledSizeCardsByPoId(poId)).thenReturn(0L);
        when(repository.cancelPurchaseOrder(eq(poId), eq("12345678901"), eq(actorId), eq(NOW), eq(0L))).thenReturn(1);
        when(repository.findPurchaseOrderDetail(poId)).thenReturn(Optional.of(new PurchaseOrderDetailResponse(
                poId, "PO-1", IntakeSource.MANUAL, null, PurchaseOrderStatus.CANCELLED,
                "12345678901", actorId, NOW, 0L, 1L, actorId, NOW, NOW, List.of())));
        assertEquals(PurchaseOrderStatus.CANCELLED,
                poService.cancel(poId, new CancelRecordRequest("12345678901", 0L)).status());

        // DRAFT_INTAKE SC cancel does NOT cascade
        when(repository.lockSizeCardForUpdate(scId)).thenReturn(Optional.of(new SizeCardHeader(
                scId, "SC-1", poId, IntakeSource.MANUAL, ScStatus.DRAFT_INTAKE,
                null, null, null, null, 0L, actorId, NOW, NOW)));
        when(repository.cancelSizeCard(eq(scId), eq("12345678901"), eq(actorId), eq(NOW), eq(0L))).thenReturn(1);
        when(repository.findSizeCardDetail(scId)).thenReturn(Optional.of(new SizeCardDetailResponse(
                scId, "SC-1", poId, "PO-1", IntakeSource.MANUAL, ScStatus.CANCELLED,
                null, "12345678901", actorId, NOW, 1L, actorId, NOW, NOW, List.of())));
        scService.cancel(scId, new CancelRecordRequest("12345678901", 0L));
        verify(repository, never()).cascadeCancelPiecesAndOperations(any(), any(), any(), any());

        // ACTIVE SC cancel DOES cascade
        when(repository.lockSizeCardForUpdate(scId)).thenReturn(Optional.of(new SizeCardHeader(
                scId, "SC-1", poId, IntakeSource.MANUAL, ScStatus.ACTIVE,
                null, null, null, null, 1L, actorId, NOW, NOW)));
        when(repository.cancelSizeCard(eq(scId), eq("12345678901"), eq(actorId), eq(NOW), anyLong())).thenReturn(1);
        scService.cancel(scId, new CancelRecordRequest("12345678901", 1L));
        verify(repository).cascadeCancelPiecesAndOperations(scId, actorId, NOW, "12345678901");
    }
}
