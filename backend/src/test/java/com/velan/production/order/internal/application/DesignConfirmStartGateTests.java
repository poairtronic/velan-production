package com.velan.production.order.internal.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.velan.production.engineering.api.ProductTemplateSnapshotService;
import com.velan.production.engineering.api.TemplateSelectionService;
import com.velan.production.order.api.SelectProductTemplateRequest;
import com.velan.production.order.api.SizeCardProductResponse;
import com.velan.production.order.api.SizeCardStartReadinessResponse;
import com.velan.production.order.api.SizeCardStartRequest;
import com.velan.production.order.internal.domain.IntakeSource;
import com.velan.production.order.internal.domain.ScStatus;
import com.velan.production.order.internal.domain.SizeCardHeader;
import com.velan.production.order.internal.domain.SizeCardProduct;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;

class DesignConfirmStartGateTests {

    private static final Instant NOW = Instant.parse("2026-12-21T10:00:00Z");

    @SuppressWarnings("unchecked")
    private static ObjectProvider<Clock> fixedClockProvider() {
        ObjectProvider<Clock> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable(any())).thenReturn(Clock.fixed(NOW, ZoneOffset.UTC));
        return provider;
    }

    private static SizeCardHeader draftSc(UUID scId) {
        return new SizeCardHeader(
                scId, "SC-100", UUID.randomUUID(), IntakeSource.MANUAL, ScStatus.DRAFT_INTAKE,
                null, null, null, null, 0L, UUID.randomUUID(), NOW, NOW);
    }

    private static List<OrderRepository.FrozenStepReadinessRow> validSteps(UUID scProductId, UUID templateId, UUID opId) {
        return List.of(
                new OrderRepository.FrozenStepReadinessRow(scProductId, "DESIGN", templateId, null, null, null),
                new OrderRepository.FrozenStepReadinessRow(scProductId, "RM", templateId, null, null, null),
                new OrderRepository.FrozenStepReadinessRow(scProductId, "OPERATION", templateId, opId, "OP-1", true));
    }

    @Test
    void confirmRejectedWithoutTemplate() {
        OrderRepository repo = mock(OrderRepository.class);
        OrderProductResolver resolver = mock(OrderProductResolver.class);
        AuditService audit = mock(AuditService.class);
        SizeCardProductService service = new SizeCardProductService(repo, resolver, audit, fixedClockProvider());

        UUID scId = UUID.randomUUID();
        UUID scProductId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();

        when(repo.lockSizeCardForUpdate(scId)).thenReturn(Optional.of(draftSc(scId)));
        when(repo.findSizeCardProduct(scId, scProductId)).thenReturn(Optional.of(
                new SizeCardProduct(scProductId, scId, productId, 10, 0L, NOW, NOW)));
        when(repo.findSelectedTemplateIdForProduct(scProductId)).thenReturn(Optional.empty());

        BusinessRuleException ex = assertThrows(BusinessRuleException.class,
                () -> service.confirmDesign(scId, scProductId));
        assertTrue(ex.getMessage().contains("Template"));
        verify(repo, never()).confirmScProductDesign(any(), any(), any());
    }

    @Test
    void templateChangeClearsConfirmation() {
        OrderRepository repo = mock(OrderRepository.class);
        TemplateSelectionService selectionService = mock(TemplateSelectionService.class);
        ProductTemplateSnapshotService snapshotService = mock(ProductTemplateSnapshotService.class);
        AuditService audit = mock(AuditService.class);
        ProductTemplateSelectionService service = new ProductTemplateSelectionService(
                repo, selectionService, snapshotService, audit, fixedClockProvider());

        UUID scId = UUID.randomUUID();
        UUID scProductId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();
        UUID templateId = UUID.randomUUID();
        UUID opId = UUID.randomUUID();

        when(repo.lockScProductForUpdate(scId, scProductId)).thenReturn(Optional.of(
                new OrderRepository.LockedScProduct(scProductId, scId, ScStatus.DRAFT_INTAKE, productId, "Widget", 0L)));
        when(repo.hasPiecesForSizeCard(scId)).thenReturn(false);
        when(repo.hasStartedOperationOnProduct(scProductId)).thenReturn(false);
        when(snapshotService.getStepsToFreezeForProduct(templateId)).thenReturn(List.of(
                new ProductTemplateSnapshotService.FrozenTemplateStep(
                        templateId, UUID.randomUUID(), 1, opId, "OP-1", "Turn", null)));
        when(repo.findSelectedTemplateIdForProduct(scProductId)).thenReturn(Optional.empty());
        when(repo.bumpScProductVersion(eq(scId), eq(scProductId), anyLong(), any())).thenReturn(1);
        when(repo.findSizeCardProductResponse(scId, scProductId)).thenReturn(Optional.of(
                new SizeCardProductResponse(scProductId, scId, productId, "Widget", 10, 1L, null, NOW, NOW, null, false)));
        when(repo.findProductSnapshotSteps(scProductId)).thenReturn(List.of());

        service.selectTemplate(scId, scProductId, new SelectProductTemplateRequest(templateId, 0L));

        verify(repo).clearScProductDesignConfirmed(eq(scId), eq(scProductId), eq(NOW));
    }

    @Test
    void startBlockedWhenDesignIsNotConfirmed() {
        OrderRepository repo = mock(OrderRepository.class);
        OrderProductResolver resolver = mock(OrderProductResolver.class);
        AuditService audit = mock(AuditService.class);
        ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
        SizeCardService service = new SizeCardService(repo, resolver, audit, events, fixedClockProvider());

        UUID scId = UUID.randomUUID();
        UUID scProductId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();
        UUID templateId = UUID.randomUUID();
        UUID opId = UUID.randomUUID();

        when(repo.findSizeCardById(scId)).thenReturn(Optional.of(draftSc(scId)));
        when(repo.lockSizeCardForUpdate(scId)).thenReturn(Optional.of(draftSc(scId)));
        when(repo.findScProductsOrdered(eq(scId), anyBoolean())).thenReturn(List.of(
                new OrderRepository.ScProductLockItem(scProductId, productId, "Widget", false, true)));
        when(repo.findFrozenStepsForStartReadiness(scId)).thenReturn(validSteps(scProductId, templateId, opId));

        SizeCardStartReadinessResponse readiness = service.getStartReadiness(scId);
        assertFalse(readiness.ready());
        assertTrue(readiness.products().getFirst().reasons().contains("Design is not confirmed"));
        assertThrows(BusinessRuleException.class,
                () -> service.startProduction(scId, new SizeCardStartRequest(0L)));
    }

    @Test
    void startBlockedWhenRmIsNotIssued() {
        OrderRepository repo = mock(OrderRepository.class);
        OrderProductResolver resolver = mock(OrderProductResolver.class);
        AuditService audit = mock(AuditService.class);
        ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
        SizeCardService service = new SizeCardService(repo, resolver, audit, events, fixedClockProvider());

        UUID scId = UUID.randomUUID();
        UUID scProductId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();
        UUID templateId = UUID.randomUUID();
        UUID opId = UUID.randomUUID();

        when(repo.findSizeCardById(scId)).thenReturn(Optional.of(draftSc(scId)));
        when(repo.lockSizeCardForUpdate(scId)).thenReturn(Optional.of(draftSc(scId)));
        when(repo.findScProductsOrdered(eq(scId), anyBoolean())).thenReturn(List.of(
                new OrderRepository.ScProductLockItem(scProductId, productId, "Widget", true, false)));
        when(repo.findFrozenStepsForStartReadiness(scId)).thenReturn(validSteps(scProductId, templateId, opId));

        SizeCardStartReadinessResponse readiness = service.getStartReadiness(scId);
        assertFalse(readiness.ready());
        assertTrue(readiness.products().getFirst().reasons().contains("RM is not issued"));
        assertThrows(BusinessRuleException.class,
                () -> service.startProduction(scId, new SizeCardStartRequest(0L)));
    }

    @Test
    void startReadyWhenAllGatesAreMet() {
        OrderRepository repo = mock(OrderRepository.class);
        OrderProductResolver resolver = mock(OrderProductResolver.class);
        AuditService audit = mock(AuditService.class);
        ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
        SizeCardService service = new SizeCardService(repo, resolver, audit, events, fixedClockProvider());

        UUID scId = UUID.randomUUID();
        UUID scProductId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();
        UUID templateId = UUID.randomUUID();
        UUID opId = UUID.randomUUID();

        when(repo.findSizeCardById(scId)).thenReturn(Optional.of(draftSc(scId)));
        when(repo.findScProductsOrdered(eq(scId), anyBoolean())).thenReturn(List.of(
                new OrderRepository.ScProductLockItem(scProductId, productId, "Widget", true, true)));
        when(repo.findFrozenStepsForStartReadiness(scId)).thenReturn(validSteps(scProductId, templateId, opId));

        SizeCardStartReadinessResponse readiness = service.getStartReadiness(scId);
        assertTrue(readiness.ready());
        assertEquals(0, readiness.headerReasons().size());
        assertTrue(readiness.products().getFirst().ready());
    }

    @Test
    void reopenClearsConfirmationAndMakesStartReadinessNotReady() {
        OrderRepository repo = mock(OrderRepository.class);
        OrderProductResolver resolver = mock(OrderProductResolver.class);
        AuditService audit = mock(AuditService.class);
        ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
        SizeCardProductService productService = new SizeCardProductService(repo, resolver, audit, fixedClockProvider());
        SizeCardService scService = new SizeCardService(repo, resolver, audit, events, fixedClockProvider());

        UUID scId = UUID.randomUUID();
        UUID scProductId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();
        UUID templateId = UUID.randomUUID();
        UUID opId = UUID.randomUUID();

        when(repo.lockSizeCardForUpdate(scId)).thenReturn(Optional.of(draftSc(scId)));
        when(repo.findSizeCardProduct(scId, scProductId)).thenReturn(Optional.of(
                new SizeCardProduct(scProductId, scId, productId, 10, 0L, NOW, NOW)));

        productService.reopenDesign(scId, scProductId);
        verify(repo).clearScProductDesignConfirmed(eq(scId), eq(scProductId), eq(NOW));

        when(repo.findSizeCardById(scId)).thenReturn(Optional.of(draftSc(scId)));
        when(repo.findScProductsOrdered(eq(scId), anyBoolean())).thenReturn(List.of(
                new OrderRepository.ScProductLockItem(scProductId, productId, "Widget", false, true)));
        when(repo.findFrozenStepsForStartReadiness(scId)).thenReturn(validSteps(scProductId, templateId, opId));

        SizeCardStartReadinessResponse readiness = scService.getStartReadiness(scId);
        assertFalse(readiness.ready());
        assertTrue(readiness.products().getFirst().reasons().contains("Design is not confirmed"));
    }

    @Test
    void selectTemplateRejectedWhenDesignAlreadyConfirmed() {
        OrderRepository repo = mock(OrderRepository.class);
        TemplateSelectionService selectionService = mock(TemplateSelectionService.class);
        ProductTemplateSnapshotService snapshotService = mock(ProductTemplateSnapshotService.class);
        AuditService audit = mock(AuditService.class);
        ProductTemplateSelectionService service = new ProductTemplateSelectionService(
                repo, selectionService, snapshotService, audit, fixedClockProvider());

        UUID scId = UUID.randomUUID();
        UUID scProductId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();
        UUID templateId = UUID.randomUUID();

        when(repo.lockScProductForUpdate(scId, scProductId)).thenReturn(Optional.of(
                new OrderRepository.LockedScProduct(scProductId, scId, ScStatus.DRAFT_INTAKE, productId, "Widget", 0L, true)));

        BusinessRuleException ex = assertThrows(BusinessRuleException.class,
                () -> service.selectTemplate(scId, scProductId, new SelectProductTemplateRequest(templateId, 0L)));
        assertTrue(ex.getMessage().contains("locked"));
    }
}
