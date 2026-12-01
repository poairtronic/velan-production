package com.velan.production.engineering.internal.application;

import com.velan.production.engineering.api.ProcessTemplateCreateRequest;
import com.velan.production.engineering.api.ProcessTemplateDetailResponse;
import com.velan.production.engineering.api.ProcessTemplateStepAddRequest;
import com.velan.production.engineering.api.ProcessTemplateStepsReorderRequest;
import com.velan.production.engineering.api.ProcessTemplateUpdateRequest;
import com.velan.production.engineering.api.ProcessTemplateVersionRequest;
import com.velan.production.engineering.internal.domain.OperationKind;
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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ProcessTemplateServiceTests {

    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");

    @Mock
    private ProcessTemplateRepository repository;

    @Mock
    private AuditService auditService;

    @Mock
    private ObjectProvider<Clock> clockProvider;

    private ProcessTemplateService service;

    @BeforeEach
    void setUp() {
        when(clockProvider.getIfAvailable(any())).thenReturn(Clock.fixed(NOW, ZoneOffset.UTC));
        service = new ProcessTemplateService(repository, auditService, clockProvider);
    }

    @Test
    void createDraftAllowsZeroStepsAndRepeatedOperationAndWritesAudit() {
        UUID opId = UUID.randomUUID();
        when(repository.existsByCodeIgnoreCase("TPL-1", null)).thenReturn(false);
        when(repository.existsByNameIgnoreCase("APG Jet Press", null)).thenReturn(false);
        when(repository.findOperationValidationInfos(Set.of(opId)))
                .thenReturn(Map.of(opId, new OperationValidationInfo(opId, "OP1", "Cut", true, 2L)));
        when(repository.findById(any())).thenAnswer(inv -> Optional.of(
                new ProcessTemplateSummaryRecord(
                        inv.getArgument(0), "TPL-1", "APG Jet Press", null,
                        ProcessTemplateStatus.DRAFT, false, 0L, 2L, 0L, false, NOW, NOW)));
        when(repository.findStepsByTemplateId(any())).thenReturn(List.of(
                step(UUID.randomUUID(), UUID.randomUUID(), 1, opId, "OP1"),
                step(UUID.randomUUID(), UUID.randomUUID(), 2, opId, "OP1")));

        ProcessTemplateDetailResponse res = service.create(
                new ProcessTemplateCreateRequest("TPL-1", "APG Jet Press", null, List.of(opId, opId)));

        assertEquals(ProcessTemplateStatus.DRAFT, res.status());
        assertEquals(2, res.steps().size());
        verify(repository).replaceAllSteps(any(), any());
        verify(auditService).record(any());
    }

    @Test
    void createRejectsDuplicateNameInactiveOperationAndEmptyChecklistOperation() {
        when(repository.existsByCodeIgnoreCase("TPL-1", null)).thenReturn(false);
        when(repository.existsByNameIgnoreCase("APG Jet Press", null)).thenReturn(true);
        assertThrows(ConflictException.class, () -> service.create(
                new ProcessTemplateCreateRequest("TPL-1", "APG Jet Press", null, List.of())));

        UUID inactiveOp = UUID.randomUUID();
        when(repository.existsByNameIgnoreCase("Unique", null)).thenReturn(false);
        when(repository.findOperationValidationInfos(Set.of(inactiveOp)))
                .thenReturn(Map.of(inactiveOp, new OperationValidationInfo(inactiveOp, "OP-OFF", "Off", false, 2L)));
        assertThrows(BusinessRuleException.class, () -> service.create(
                new ProcessTemplateCreateRequest("TPL-1", "Unique", null, List.of(inactiveOp))));

        UUID emptyChecklistOp = UUID.randomUUID();
        when(repository.findOperationValidationInfos(Set.of(emptyChecklistOp)))
                .thenReturn(Map.of(emptyChecklistOp, new OperationValidationInfo(emptyChecklistOp, "OP-0", "Empty", true, 0L)));
        assertThrows(BusinessRuleException.class, () -> service.create(
                new ProcessTemplateCreateRequest("TPL-1", "Unique", null, List.of(emptyChecklistOp))));
    }

    @Test
    void staleVersionThrows409ConflictOnUpdateActivateAndDeactivate() {
        UUID id = UUID.randomUUID();
        when(repository.findById(id)).thenReturn(Optional.of(
                new ProcessTemplateSummaryRecord(
                        id, "T1", "T1", null, ProcessTemplateStatus.ACTIVE, true, 3L, 1L, 5L, false, NOW, NOW)));

        assertThrows(ConflictException.class, () -> service.update(
                id, new ProcessTemplateUpdateRequest(2L, "T1 Renamed", null, null)));
        assertThrows(ConflictException.class, () -> service.activate(
                id, new ProcessTemplateVersionRequest(2L)));
        assertThrows(ConflictException.class, () -> service.deactivate(
                id, new ProcessTemplateVersionRequest(2L)));
        assertThrows(ConflictException.class, () -> service.addStep(
                id, new ProcessTemplateStepAddRequest(2L, UUID.randomUUID(), null)));
    }

    @Test
    void reorderRequiresExactFullSetOfCurrentStepIds() {
        UUID id = UUID.randomUUID();
        UUID s1 = UUID.randomUUID();
        UUID s2 = UUID.randomUUID();
        UUID opId = UUID.randomUUID();

        when(repository.findById(id)).thenReturn(Optional.of(
                new ProcessTemplateSummaryRecord(
                        id, "T1", "T1", null, ProcessTemplateStatus.DRAFT, false, 0L, 2L, 0L, false, NOW, NOW)));
        when(repository.findStepsByTemplateId(id)).thenReturn(List.of(
                step(s1, id, 1, opId, "OP1"),
                step(s2, id, 2, opId, "OP1")));

        assertThrows(BusinessRuleException.class, () -> service.reorderSteps(
                id, new ProcessTemplateStepsReorderRequest(0L, List.of(s1))));
        assertThrows(BusinessRuleException.class, () -> service.reorderSteps(
                id, new ProcessTemplateStepsReorderRequest(0L, List.of(s1, s1))));

        when(repository.bumpVersion(eq(id), eq(0L), any())).thenReturn(true);
        service.reorderSteps(id, new ProcessTemplateStepsReorderRequest(0L, List.of(s2, s1)));
        verify(repository).reorderSteps(id, List.of(s2, s1));
        verify(auditService).record(any());
    }

    @Test
    void stepEditsBlockedWith409WhenInProgressProductsExistWhileMetadataEditAllowed() {
        UUID id = UUID.randomUUID();
        UUID opId = UUID.randomUUID();
        UUID stepId = UUID.randomUUID();
        when(repository.findById(id)).thenReturn(Optional.of(
                new ProcessTemplateSummaryRecord(
                        id, "T1", "T1", null, ProcessTemplateStatus.ACTIVE, true, 1L, 1L, 1L, false, NOW, NOW)));
        when(repository.hasInProgressProducts(id)).thenReturn(true);

        assertThrows(ConflictException.class, () -> service.addStep(
                id, new ProcessTemplateStepAddRequest(1L, opId, null)));
        assertThrows(ConflictException.class, () -> service.reorderSteps(
                id, new ProcessTemplateStepsReorderRequest(1L, List.of(stepId))));
        assertThrows(ConflictException.class, () -> service.removeStep(id, stepId, 1L));
        assertThrows(ConflictException.class, () -> service.update(
                id, new ProcessTemplateUpdateRequest(1L, "T1", null, List.of(opId))));

        when(repository.existsByNameIgnoreCase("T1 Renamed", id)).thenReturn(false);
        when(repository.updateTemplateWithVersion(any(), eq(1L))).thenReturn(true);
        when(repository.findStepsByTemplateId(id)).thenReturn(List.of());
        service.update(id, new ProcessTemplateUpdateRequest(1L, "T1 Renamed", "Desc", null));
        verify(auditService).record(any());
    }

    private static ProcessTemplateStepViewRecord step(
            UUID id, UUID tplId, int pos, UUID opId, String opCode) {
        return new ProcessTemplateStepViewRecord(
                id, tplId, pos, TemplateNodeType.OPERATION, opId, opCode, "Op", OperationKind.IN_HOUSE,
                UUID.randomUUID(), "Sec", true);
    }
}
