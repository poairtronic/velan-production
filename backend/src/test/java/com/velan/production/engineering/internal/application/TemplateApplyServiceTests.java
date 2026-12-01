package com.velan.production.engineering.internal.application;

import com.velan.production.engineering.api.TemplateApplyPreviewRequest;
import com.velan.production.engineering.api.TemplateApplyPreviewResponse;
import com.velan.production.engineering.api.TemplateApplyReportResponse;
import com.velan.production.engineering.api.TemplateApplySaveRequest;
import com.velan.production.engineering.internal.domain.InProgressProductSnapshot;
import com.velan.production.engineering.internal.domain.InProgressProductSnapshot.ProductOpStep;
import com.velan.production.engineering.internal.domain.OperationValidationInfo;
import com.velan.production.engineering.internal.domain.ProcessTemplateRepository;
import com.velan.production.engineering.internal.domain.ProcessTemplateStatus;
import com.velan.production.engineering.internal.domain.ProcessTemplateSummaryRecord;
import com.velan.production.engineering.internal.domain.TemplateApplyOutcome;
import com.velan.production.engineering.internal.domain.TemplateApplyReportRecord;
import com.velan.production.engineering.internal.domain.TemplateApplyRepository;
import com.velan.production.engineering.internal.domain.TemplateApplyVerdict;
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
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TemplateApplyServiceTests {

    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");

    @Mock
    private ProcessTemplateRepository templateRepository;
    @Mock
    private TemplateApplyRepository applyRepository;
    @Mock
    private AuditService auditService;
    @Mock
    private ObjectProvider<Clock> clockProvider;
    @Mock
    private ObjectProvider<PlatformTransactionManager> txManagerProvider;

    private TemplateApplyService service;

    @BeforeEach
    void setUp() {
        when(clockProvider.getIfAvailable(any())).thenReturn(Clock.fixed(NOW, ZoneOffset.UTC));
        when(txManagerProvider.getIfAvailable()).thenReturn(null);
        service = new TemplateApplyService(
                templateRepository, applyRepository, auditService, clockProvider, txManagerProvider);
    }

    @Test
    void lockedPrefixRulesMatchOwnerExamples() {
        UUID op1 = UUID.randomUUID();
        UUID op2 = UUID.randomUUID();
        UUID op3 = UUID.randomUUID();
        UUID op4 = UUID.randomUUID();
        UUID op5 = UUID.randomUUID();
        UUID opNew = UUID.randomUUID();

        // 1. Product with steps 1-4 done, insert opNew between 2 and 3 -> SKIPPED
        InProgressProductSnapshot p1to4Done = snapshot("SC-1", List.of(
                opStep(1, op1, true),
                opStep(2, op2, true),
                opStep(3, op3, true),
                opStep(4, op4, true),
                opStep(5, op5, false)));
        TemplateApplyService.Evaluation e1 = TemplateApplyService.evaluateProduct(
                p1to4Done, List.of(op1, op2, opNew, op3, op4, op5));
        assertEquals(TemplateApplyVerdict.SKIPPED, e1.verdict());
        assertEquals(4, e1.maxStartedOrdinal());

        // 2. Product with steps 1-4 done, change only after step 4 -> APPLICABLE
        TemplateApplyService.Evaluation e2 = TemplateApplyService.evaluateProduct(
                p1to4Done, List.of(op1, op2, op3, op4, opNew));
        assertEquals(TemplateApplyVerdict.APPLICABLE, e2.verdict());
        assertEquals(4, e2.maxStartedOrdinal());

        // 3. Not started -> APPLICABLE (maxStarted = 0)
        InProgressProductSnapshot notStarted = snapshot("SC-2", List.of(
                opStep(1, op1, false),
                opStep(2, op2, false)));
        TemplateApplyService.Evaluation e3 = TemplateApplyService.evaluateProduct(
                notStarted, List.of(opNew, op3));
        assertEquals(TemplateApplyVerdict.APPLICABLE, e3.verdict());
        assertEquals(0, e3.maxStartedOrdinal());

        // 4. Out-of-order vendor piece completed step 4 while step 2 is pending -> maxStarted = 4
        InProgressProductSnapshot outOfOrder = snapshot("SC-3", List.of(
                opStep(1, op1, true),
                opStep(2, op2, false),
                opStep(3, op3, false),
                opStep(4, op4, true)));
        TemplateApplyService.Evaluation e4 = TemplateApplyService.evaluateProduct(
                outOfOrder, List.of(op1, opNew, op3, op4));
        assertEquals(TemplateApplyVerdict.SKIPPED, e4.verdict());
        assertEquals(4, e4.maxStartedOrdinal());
    }

    @Test
    void saveWithApplyNoLeavesProductsUntouchedAndYesIsolatesPerProductFailures() {
        UUID tplId = UUID.randomUUID();
        UUID op1 = UUID.randomUUID();
        UUID op2 = UUID.randomUUID();

        when(templateRepository.findById(tplId)).thenReturn(Optional.of(
                new ProcessTemplateSummaryRecord(
                        tplId, "T1", "APG", null, ProcessTemplateStatus.ACTIVE, true, 1L, 1L, 2L, false, NOW, NOW)));
        when(templateRepository.existsByNameIgnoreCase("APG", tplId)).thenReturn(false);
        when(templateRepository.findOperationValidationInfos(Set.of(op1, op2))).thenReturn(Map.of(
                op1, new OperationValidationInfo(op1, "OP1", "Op1", true, 1L),
                op2, new OperationValidationInfo(op2, "OP2", "Op2", true, 1L)));
        when(templateRepository.updateTemplateWithVersion(any(), eq(1L))).thenReturn(true);

        // applyToExisting = false -> never queries/updates products
        TemplateApplyReportResponse noRes = service.saveWithApply(
                tplId, new TemplateApplySaveRequest(1L, "APG", null, List.of(op1, op2), false, null));
        assertEquals(0, noRes.updatedCount());
        verify(applyRepository, never()).applyUnlockedTailToProduct(any(), any(), any(), anyInt(), any());

        // Prepare preview for applyToExisting = true with 2 products (one will succeed, one will fail)
        InProgressProductSnapshot pOk = snapshot("SC-10", List.of(opStep(1, op1, false)));
        InProgressProductSnapshot pFail = snapshot("SC-11", List.of(opStep(1, op1, false)));
        when(applyRepository.findInProgressProductsForTemplate(tplId)).thenReturn(List.of(pOk, pFail));

        TemplateApplyPreviewResponse preview = service.preview(
                tplId, new TemplateApplyPreviewRequest(1L, List.of(op1, op2)));
        assertEquals(2, preview.applicableCount());

        // Stale token rejected with 409
        assertThrows(ConflictException.class, () -> service.saveWithApply(
                tplId, new TemplateApplySaveRequest(1L, "APG", null, List.of(op1, op2), true, "wrong-token")));

        when(applyRepository.lockAndLoadInProgressProduct(pOk.scProductId(), tplId)).thenReturn(Optional.of(pOk));
        when(applyRepository.lockAndLoadInProgressProduct(pFail.scProductId(), tplId)).thenReturn(Optional.of(pFail));
        org.mockito.Mockito.doNothing()
                .when(applyRepository)
                .applyUnlockedTailToProduct(eq(pOk.scId()), eq(pOk.scProductId()), eq(tplId), eq(0), any());
        doThrow(new RuntimeException("Simulated DB failure on SC-11"))
                .when(applyRepository)
                .applyUnlockedTailToProduct(eq(pFail.scId()), eq(pFail.scProductId()), eq(tplId), eq(0), any());

        TemplateApplyReportResponse yesRes = service.saveWithApply(
                tplId, new TemplateApplySaveRequest(1L, "APG", null, List.of(op1, op2), true, preview.previewToken()));

        assertNotNull(yesRes.reportId());
        assertEquals(1, yesRes.updatedCount(), () -> "Report: " + yesRes);
        assertEquals(0, yesRes.skippedCount());
        assertEquals(1, yesRes.failedCount());
        assertEquals(TemplateApplyOutcome.UPDATED, yesRes.items().get(0).outcome());
        assertEquals(TemplateApplyOutcome.FAILED, yesRes.items().get(1).outcome());
        verify(auditService, atLeastOnce()).record(any());

        // Idempotent re-run returns saved report without re-applying
        TemplateApplyReportRecord saved = new TemplateApplyReportRecord(
                yesRes.reportId(), tplId, 2L, preview.previewToken(), yesRes.appliedBy(), NOW,
                2, 1, 0, 1, List.of());
        when(applyRepository.findReportByTemplateAndToken(tplId, preview.previewToken()))
                .thenReturn(Optional.of(saved));
        TemplateApplyReportResponse rerun = service.saveWithApply(
                tplId, new TemplateApplySaveRequest(1L, "APG", null, List.of(op1, op2), true, preview.previewToken()));
        assertEquals(yesRes.reportId(), rerun.reportId());
        verify(applyRepository).updateReportCounts(yesRes.reportId(), 1, 0, 1);
    }

    private static InProgressProductSnapshot snapshot(String scNum, List<ProductOpStep> steps) {
        return new InProgressProductSnapshot(
                UUID.randomUUID(), scNum, UUID.randomUUID(), UUID.randomUUID(), "APG", steps);
    }

    private static ProductOpStep opStep(int ordinal, UUID opId, boolean started) {
        return new ProductOpStep(UUID.randomUUID(), ordinal, ordinal, opId, "OP" + ordinal, started);
    }
}
