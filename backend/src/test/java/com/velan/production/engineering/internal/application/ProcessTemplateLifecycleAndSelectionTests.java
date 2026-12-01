package com.velan.production.engineering.internal.application;

import com.velan.production.engineering.api.OperationResponse;
import com.velan.production.engineering.api.ProcessTemplateCloneRequest;
import com.velan.production.engineering.api.ProcessTemplateDetailResponse;
import com.velan.production.engineering.api.ProcessTemplateVersionRequest;
import com.velan.production.engineering.api.ProductTemplateSnapshotService;
import com.velan.production.engineering.api.TemplateSelectionService;
import com.velan.production.engineering.api.TemplateStartabilityResponse;
import com.velan.production.engineering.internal.domain.ChecklistParameterRepository;
import com.velan.production.engineering.internal.domain.OperationKind;
import com.velan.production.engineering.internal.domain.OperationLinkRepository;
import com.velan.production.engineering.internal.domain.OperationRecord;
import com.velan.production.engineering.internal.domain.OperationRepository;
import com.velan.production.engineering.internal.domain.OperationTemplateUsageRecord;
import com.velan.production.engineering.internal.domain.OperationValidationInfo;
import com.velan.production.engineering.internal.domain.ProcessTemplateRepository;
import com.velan.production.engineering.internal.domain.ProcessTemplateStatus;
import com.velan.production.engineering.internal.domain.ProcessTemplateStepViewRecord;
import com.velan.production.engineering.internal.domain.ProcessTemplateSummaryRecord;
import com.velan.production.engineering.internal.domain.TemplateNodeType;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ProcessTemplateLifecycleAndSelectionTests {

    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");

    @Mock
    private ProcessTemplateRepository templateRepository;
    @Mock
    private OperationRepository operationRepository;
    @Mock
    private OperationLinkRepository linkRepository;
    @Mock
    private ChecklistParameterRepository checklistParameterRepository;
    @Mock
    private AuditService auditService;
    @Mock
    private ObjectProvider<Clock> clockProvider;

    private ProcessTemplateService templateService;
    private OperationService operationService;

    @BeforeEach
    void setUp() {
        when(clockProvider.getIfAvailable(any())).thenReturn(Clock.fixed(NOW, ZoneOffset.UTC));
        templateService = new ProcessTemplateService(templateRepository, auditService, clockProvider);
        operationService = new OperationService(
                operationRepository, linkRepository, checklistParameterRepository, auditService, clockProvider);
    }

    @Test
    void deactivatingOperationReportsOnlyActiveTemplatesUsingIt() {
        UUID opId = UUID.randomUUID();
        UUID secId = UUID.randomUUID();
        UUID activeTplId = UUID.randomUUID();
        UUID draftTplId = UUID.randomUUID();

        OperationRecord existing = new OperationRecord(
                opId, "OP1", "Cut", secId, "Sec 1", OperationKind.IN_HOUSE, true, 2L, 0L, 1L, 1L, 0L, NOW, NOW);
        OperationRecord deactivated = new OperationRecord(
                opId, "OP1", "Cut", secId, "Sec 1", OperationKind.IN_HOUSE, false, 2L, 0L, 1L, 1L, 0L, NOW, NOW);

        when(operationRepository.findById(opId)).thenReturn(Optional.of(existing));
        when(operationRepository.updateActive(opId, false, NOW)).thenReturn(deactivated);
        when(operationRepository.findUsedByTemplates(opId)).thenReturn(List.of(
                new OperationTemplateUsageRecord(activeTplId, "T1", "Active Tpl", true),
                new OperationTemplateUsageRecord(draftTplId, "T2", "Draft Tpl", false)));

        OperationResponse res = operationService.updateStatus(opId, false, "Maintenance");
        assertFalse(res.active());
        assertEquals(1, res.flaggedActiveTemplates().size());
        assertEquals(activeTplId, res.flaggedActiveTemplates().getFirst().id());
    }

    @Test
    void startabilityAndSnapshotServiceBlockInactiveOpsAndAllowHealthyActiveTemplates() {
        UUID tplId = UUID.randomUUID();
        UUID opId = UUID.randomUUID();
        UUID stepId = UUID.randomUUID();

        // Flagged active template (operationActive = false) -> not startable
        when(templateRepository.findById(tplId)).thenReturn(Optional.of(
                new ProcessTemplateSummaryRecord(
                        tplId, "T1", "APG", null, ProcessTemplateStatus.ACTIVE, true, 1L, 1L, 0L, true, NOW, NOW)));
        when(templateRepository.findStepsByTemplateId(tplId)).thenReturn(List.of(
                new ProcessTemplateStepViewRecord(
                        stepId, tplId, 1, TemplateNodeType.OPERATION, opId, "OP1", "Cut",
                        OperationKind.IN_HOUSE, UUID.randomUUID(), "Sec", false)));

        TemplateStartabilityResponse bad = templateService.checkStartability(tplId);
        assertFalse(bad.startable());
        assertTrue(bad.needsAttention());
        assertTrue(bad.reasons().getFirst().contains("OP1"));
        assertThrows(BusinessRuleException.class, () -> templateService.getStepsToFreezeForProduct(tplId));

        // Healthy active template -> startable and returns frozen steps
        when(templateRepository.findById(tplId)).thenReturn(Optional.of(
                new ProcessTemplateSummaryRecord(
                        tplId, "T1", "APG", null, ProcessTemplateStatus.ACTIVE, true, 1L, 1L, 0L, false, NOW, NOW)));
        when(templateRepository.findStepsByTemplateId(tplId)).thenReturn(List.of(
                new ProcessTemplateStepViewRecord(
                        stepId, tplId, 1, TemplateNodeType.OPERATION, opId, "OP1", "Cut",
                        OperationKind.IN_HOUSE, UUID.randomUUID(), "Sec", true)));

        TemplateStartabilityResponse good = templateService.checkStartability(tplId);
        assertTrue(good.startable());
        List<ProductTemplateSnapshotService.FrozenTemplateStep> frozen =
                templateService.getStepsToFreezeForProduct(tplId);
        assertEquals(1, frozen.size());
        assertEquals(stepId, frozen.getFirst().sourceTemplateStepId());
    }

    @Test
    void cloneCreatesDraftEvenWithInactiveOpsAndRejectsDuplicateName() {
        UUID srcId = UUID.randomUUID();
        UUID opId = UUID.randomUUID();
        when(templateRepository.findById(srcId)).thenReturn(Optional.of(
                new ProcessTemplateSummaryRecord(
                        srcId, "T1", "APG", "Desc", ProcessTemplateStatus.ACTIVE, true, 1L, 1L, 3L, true, NOW, NOW)));
        when(templateRepository.existsByNameIgnoreCase("APG", null)).thenReturn(true);

        assertThrows(ConflictException.class, () -> templateService.cloneTemplate(
                srcId, new ProcessTemplateCloneRequest("APG", null, null)));

        when(templateRepository.existsByNameIgnoreCase("APG V2", null)).thenReturn(false);
        when(templateRepository.existsByCodeIgnoreCase(any(), any())).thenReturn(false);
        when(templateRepository.findStepsByTemplateId(srcId)).thenReturn(List.of(
                new ProcessTemplateStepViewRecord(
                        UUID.randomUUID(), srcId, 1, TemplateNodeType.OPERATION, opId, "OP1", "Cut",
                        OperationKind.IN_HOUSE, UUID.randomUUID(), "Sec", false)));
        when(templateRepository.findById(any())).thenAnswer(inv -> {
            UUID id = inv.getArgument(0);
            if (id.equals(srcId)) {
                return Optional.of(new ProcessTemplateSummaryRecord(
                        srcId, "T1", "APG", "Desc", ProcessTemplateStatus.ACTIVE, true, 1L, 1L, 3L, true, NOW, NOW));
            }
            return Optional.of(new ProcessTemplateSummaryRecord(
                    id, "T1-COPY", "APG V2", "Desc", ProcessTemplateStatus.DRAFT, false, 0L, 1L, 0L, true, NOW, NOW));
        });

        ProcessTemplateDetailResponse cloned = templateService.cloneTemplate(
                srcId, new ProcessTemplateCloneRequest("APG V2", null, null));
        assertEquals(ProcessTemplateStatus.DRAFT, cloned.status());
        assertEquals(0L, cloned.usageCount());
        verify(templateRepository).insertTemplate(any());
        verify(templateRepository).replaceAllSteps(any(), any());
    }

    @Test
    void reactivateRequiresActiveOperationsAndListSelectableBatchesSteps() {
        UUID tplId = UUID.randomUUID();
        UUID opId = UUID.randomUUID();
        UUID stepId = UUID.randomUUID();

        when(templateRepository.findById(tplId))
                .thenReturn(Optional.of(new ProcessTemplateSummaryRecord(
                        tplId, "T1", "APG", null, ProcessTemplateStatus.INACTIVE, false, 2L, 1L, 0L, false, NOW, NOW)))
                .thenReturn(Optional.of(new ProcessTemplateSummaryRecord(
                        tplId, "T1", "APG", null, ProcessTemplateStatus.ACTIVE, true, 3L, 1L, 0L, false, NOW, NOW)));
        when(templateRepository.findStepsByTemplateId(tplId)).thenReturn(List.of(
                new ProcessTemplateStepViewRecord(
                        stepId, tplId, 1, TemplateNodeType.OPERATION, opId, "OP1", "Cut",
                        OperationKind.IN_HOUSE, UUID.randomUUID(), "Sec", true)));
        when(templateRepository.findOperationValidationInfos(Set.of(opId)))
                .thenReturn(Map.of(opId, new OperationValidationInfo(opId, "OP1", "Cut", true, 1L)));
        when(templateRepository.updateTemplateWithVersion(any(), any(Long.class))).thenReturn(true);

        ProcessTemplateDetailResponse reactivated = templateService.reactivate(
                tplId, new ProcessTemplateVersionRequest(2L));
        assertEquals(3L, reactivated.version());

        when(templateRepository.findSelectableTemplates()).thenReturn(List.of(
                new ProcessTemplateSummaryRecord(
                        tplId, "T1", "APG", null, ProcessTemplateStatus.ACTIVE, true, 3L, 1L, 0L, false, NOW, NOW)));
        when(templateRepository.findStepsByTemplateIds(Set.of(tplId))).thenReturn(Map.of(
                tplId, List.of(new ProcessTemplateStepViewRecord(
                        stepId, tplId, 1, TemplateNodeType.OPERATION, opId, "OP1", "Cut",
                        OperationKind.IN_HOUSE, UUID.randomUUID(), "Sec", true))));

        List<TemplateSelectionService.SelectableTemplateSummary> selectable =
                templateService.listSelectableTemplates();
        assertEquals(1, selectable.size());
        assertEquals(1, selectable.getFirst().steps().size());
    }
}
