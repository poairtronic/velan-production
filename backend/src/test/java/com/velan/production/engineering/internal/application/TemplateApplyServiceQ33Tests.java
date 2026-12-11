package com.velan.production.engineering.internal.application;

import com.velan.production.engineering.api.TemplateApplyPreviewRequest;
import com.velan.production.engineering.api.TemplateApplyPreviewResponse;
import com.velan.production.engineering.api.TemplateApplyReportResponse;
import com.velan.production.engineering.api.TemplateApplySaveRequest;
import com.velan.production.engineering.internal.domain.InProgressProductSnapshot;
import com.velan.production.engineering.internal.domain.OperationValidationInfo;
import com.velan.production.engineering.internal.domain.ProcessTemplateRepository;
import com.velan.production.engineering.internal.domain.ProcessTemplateStatus;
import com.velan.production.engineering.internal.domain.ProcessTemplateSummaryRecord;
import com.velan.production.engineering.internal.domain.TemplateApplyRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.ConflictException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TemplateApplyServiceQ33Tests {

    private static final Instant NOW = Instant.parse("2026-12-11T12:00:00Z");

    private ProcessTemplateRepository templateRepository;
    private TemplateApplyRepository applyRepository;
    private TemplateApplyService service;
    private UUID templateId;
    private UUID op1Id;
    private UUID op2Id;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        templateRepository = mock(ProcessTemplateRepository.class);
        applyRepository = mock(TemplateApplyRepository.class);
        AuditService auditService = mock(AuditService.class);
        ObjectProvider<Clock> clockProvider = mock(ObjectProvider.class);
        ObjectProvider<PlatformTransactionManager> txManagerProvider = mock(ObjectProvider.class);

        when(clockProvider.getIfAvailable(any())).thenReturn(Clock.fixed(NOW, ZoneOffset.UTC));
        when(txManagerProvider.getIfAvailable()).thenReturn(null);

        service = new TemplateApplyService(
                templateRepository, applyRepository, auditService, clockProvider, txManagerProvider);

        templateId = UUID.randomUUID();
        op1Id = UUID.randomUUID();
        op2Id = UUID.randomUUID();

        when(templateRepository.findById(templateId)).thenReturn(Optional.of(new ProcessTemplateSummaryRecord(
                templateId, "TPL1", "TPL-1", "Desc", ProcessTemplateStatus.ACTIVE,
                true, 1L, 1L, 2L, false, NOW, NOW)));
        when(templateRepository.existsByNameIgnoreCase("TPL-1", templateId)).thenReturn(false);
        when(templateRepository.findOperationValidationInfos(Set.of(op1Id, op2Id))).thenReturn(Map.of(
                op1Id, new OperationValidationInfo(op1Id, "OP1", "IN_HOUSE", true, 1L),
                op2Id, new OperationValidationInfo(op2Id, "OP2", "IN_HOUSE", true, 1L)));
    }

    @Test
    void applyBlockedWith409AfterPhase33Add() {
        UUID prodId = UUID.randomUUID();
        InProgressProductSnapshot snap = new InProgressProductSnapshot(
                UUID.randomUUID(), "SC-1", prodId, UUID.randomUUID(), "Body", List.of(), false);
        when(applyRepository.findInProgressProductsForTemplate(templateId)).thenReturn(List.of(snap));
        when(applyRepository.hasPhase33OperationControls(prodId)).thenReturn(true);

        TemplateApplyPreviewResponse preview = service.preview(
                templateId, new TemplateApplyPreviewRequest(1L, List.of(op1Id, op2Id)));
        TemplateApplySaveRequest req = new TemplateApplySaveRequest(
                1L, "TPL-1", "Desc", List.of(op1Id, op2Id), true, preview.previewToken());

        assertThrows(ConflictException.class, () -> service.saveWithApply(templateId, req));
        verify(applyRepository, never()).applyUnlockedTailToProduct(any(), any(), any(), anyInt(), any());
    }

    @Test
    void applyBlockedWith409AfterPhase33Resequence() {
        UUID prodId = UUID.randomUUID();
        InProgressProductSnapshot snap = new InProgressProductSnapshot(
                UUID.randomUUID(), "SC-2", prodId, UUID.randomUUID(), "Bonnet", List.of(), false);
        when(applyRepository.findInProgressProductsForTemplate(templateId)).thenReturn(List.of(snap));
        when(applyRepository.hasPhase33OperationControls(prodId)).thenReturn(true);

        TemplateApplyPreviewResponse preview = service.preview(
                templateId, new TemplateApplyPreviewRequest(1L, List.of(op1Id, op2Id)));
        TemplateApplySaveRequest req = new TemplateApplySaveRequest(
                1L, "TPL-1", "Desc", List.of(op1Id, op2Id), true, preview.previewToken());

        assertThrows(ConflictException.class, () -> service.saveWithApply(templateId, req));
        verify(templateRepository, never()).replaceAllSteps(any(), any());
    }

    @Test
    void applyBlockedWith409WhenAllPiecesTerminalAfterProductLevelAdd() {
        UUID prodId = UUID.randomUUID();
        InProgressProductSnapshot snap = new InProgressProductSnapshot(
                UUID.randomUUID(), "SC-TERM", prodId, UUID.randomUUID(), "Flange", List.of(), true);
        when(applyRepository.findInProgressProductsForTemplate(templateId)).thenReturn(List.of(snap));
        when(applyRepository.hasPhase33OperationControls(prodId)).thenReturn(true);

        TemplateApplyPreviewResponse preview = service.preview(
                templateId, new TemplateApplyPreviewRequest(1L, List.of(op1Id, op2Id)));
        TemplateApplySaveRequest req = new TemplateApplySaveRequest(
                1L, "TPL-1", "Desc", List.of(op1Id, op2Id), true, preview.previewToken());

        assertThrows(ConflictException.class, () -> service.saveWithApply(templateId, req));
        verify(applyRepository, never()).applyUnlockedTailToProduct(any(), any(), any(), anyInt(), any());
    }

    @Test
    void applySucceedsForUnaffectedProductWhenNoPhase33ControlsExist() {
        UUID prodId = UUID.randomUUID();
        InProgressProductSnapshot snap = new InProgressProductSnapshot(
                UUID.randomUUID(), "SC-3", prodId, UUID.randomUUID(), "Stem", List.of(), false);
        when(applyRepository.findInProgressProductsForTemplate(templateId)).thenReturn(List.of(snap));
        when(applyRepository.hasPhase33OperationControls(prodId)).thenReturn(false);
        when(templateRepository.updateTemplateWithVersion(any(), any(long.class))).thenReturn(true);
        when(applyRepository.lockAndLoadInProgressProduct(prodId, templateId)).thenReturn(Optional.of(snap));

        TemplateApplyPreviewResponse preview = service.preview(
                templateId, new TemplateApplyPreviewRequest(1L, List.of(op1Id, op2Id)));
        TemplateApplySaveRequest req = new TemplateApplySaveRequest(
                1L, "TPL-1", "Desc", List.of(op1Id, op2Id), true, preview.previewToken());

        TemplateApplyReportResponse resp = service.saveWithApply(templateId, req);
        assertEquals(1, resp.updatedCount());
        verify(applyRepository).applyUnlockedTailToProduct(any(), any(), any(), anyInt(), any());
    }
}
