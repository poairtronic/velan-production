package com.velan.production.engineering.internal.application;

import com.velan.production.engineering.api.OperationCreateRequest;
import com.velan.production.engineering.api.OperationResponse;
import com.velan.production.engineering.api.OperationUpdateRequest;
import com.velan.production.engineering.internal.domain.ChecklistParameterRepository;
import com.velan.production.engineering.internal.domain.ChecklistRecord;
import com.velan.production.engineering.internal.domain.ChecklistRepository;
import com.velan.production.engineering.internal.domain.OperationKind;
import com.velan.production.engineering.internal.domain.OperationLinkRepository;
import com.velan.production.engineering.internal.domain.OperationRecord;
import com.velan.production.engineering.internal.domain.OperationRepository;
import com.velan.production.engineering.internal.domain.ParameterDataType;
import com.velan.production.engineering.internal.domain.ParameterKind;
import com.velan.production.engineering.internal.domain.ParameterRecord;
import com.velan.production.engineering.internal.domain.ParameterRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OperationServiceTests {

    private static final Instant NOW = Instant.parse("2026-11-30T14:00:00Z");

    private OperationRepository operationRepository;
    private OperationLinkRepository linkRepository;
    private ChecklistRepository checklistRepository;
    private ChecklistParameterRepository checklistParameterRepository;
    private ParameterRepository parameterRepository;
    private AuditService auditService;
    private OperationService operationService;
    private OperationLinkService linkService;

    @BeforeEach
    void setUp() {
        operationRepository = mock(OperationRepository.class);
        linkRepository = mock(OperationLinkRepository.class);
        checklistRepository = mock(ChecklistRepository.class);
        checklistParameterRepository = mock(ChecklistParameterRepository.class);
        parameterRepository = mock(ParameterRepository.class);
        auditService = mock(AuditService.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<Clock> clockProvider = mock(ObjectProvider.class);
        when(clockProvider.getIfAvailable(any())).thenReturn(Clock.fixed(NOW, ZoneOffset.UTC));
        operationService = new OperationService(
                operationRepository, linkRepository, checklistParameterRepository, auditService, clockProvider);
        linkService = new OperationLinkService(
                operationRepository, linkRepository, checklistRepository,
                checklistParameterRepository, parameterRepository, auditService);
    }

    @Test
    void createRejectsDuplicateCodeAndInactiveSection() {
        UUID secId = UUID.randomUUID();
        when(operationRepository.existsByCodeIgnoreCase("op10")).thenReturn(true);
        assertThrows(ConflictException.class, () -> operationService.create(
                new OperationCreateRequest("op10", "Turning", secId, OperationKind.IN_HOUSE)));

        when(operationRepository.existsByCodeIgnoreCase("OP10")).thenReturn(false);
        when(operationRepository.findSectionActive(secId)).thenReturn(Optional.of(false));
        assertThrows(BusinessRuleException.class, () -> operationService.create(
                new OperationCreateRequest("OP10", "Turning", secId, OperationKind.IN_HOUSE)));
    }

    @Test
    void updateEnforcesKindLockSectionGuardAndAllowsInHouseToQcSwapWhenUnused() {
        UUID opId = UUID.randomUUID();
        UUID secId = UUID.randomUUID();
        UUID otherSec = UUID.randomUUID();

        // Used by template -> kind change 409
        when(operationRepository.findById(opId)).thenReturn(Optional.of(new OperationRecord(
                opId, "OP10", "Turn", secId, "Sec", OperationKind.IN_HOUSE, true, 1L, 0L, 0L, 0L, 0L, NOW, NOW)));
        assertThrows(ConflictException.class, () -> operationService.update(
                opId, new OperationUpdateRequest("Turn", secId, OperationKind.QC)));

        // Unused, machineCount > 0 -> change to VENDOR 409, section change 409, IN_HOUSE -> QC 200
        when(operationRepository.findById(opId)).thenReturn(Optional.of(new OperationRecord(
                opId, "OP10", "Turn", secId, "Sec", OperationKind.IN_HOUSE, true, 0L, 0L, 0L, 0L, 1L, NOW, NOW)));
        assertThrows(ConflictException.class, () -> operationService.update(
                opId, new OperationUpdateRequest("Turn", secId, OperationKind.VENDOR)));
        assertThrows(ConflictException.class, () -> operationService.update(
                opId, new OperationUpdateRequest("Turn", otherSec, OperationKind.IN_HOUSE)));

        when(operationRepository.update(opId, "Turn QC", secId, OperationKind.QC, NOW)).thenReturn(new OperationRecord(
                opId, "OP10", "Turn QC", secId, "Sec", OperationKind.QC, true, 0L, 0L, 0L, 0L, 1L, NOW, NOW));
        OperationResponse swapped = operationService.update(
                opId, new OperationUpdateRequest("Turn QC", secId, OperationKind.QC));
        assertEquals(OperationKind.QC, swapped.kind());
    }

    @Test
    void linkValidatesEmptyChecklistDuplicateEffectiveParamAndMachineSectionAndKind() {
        UUID opId = UUID.randomUUID();
        UUID secId = UUID.randomUUID();
        UUID otherSec = UUID.randomUUID();
        UUID clId = UUID.randomUUID();
        UUID paramId = UUID.randomUUID();
        UUID machineId = UUID.randomUUID();

        when(operationRepository.findById(opId)).thenReturn(Optional.of(new OperationRecord(
                opId, "OP10", "Turn", secId, "Sec", OperationKind.IN_HOUSE, true, 0L, 0L, 0L, 0L, 0L, NOW, NOW)));

        // Empty checklist -> 422
        when(checklistRepository.findById(clId)).thenReturn(Optional.of(
                new ChecklistRecord(clId, "CL1", "Empty", null, true, 0L, 0L, NOW, NOW)));
        assertThrows(BusinessRuleException.class, () -> linkService.addChecklist(opId, clId));

        // Duplicate effective parameter -> 409
        when(parameterRepository.findById(paramId)).thenReturn(Optional.of(new ParameterRecord(
                paramId, "P1", "Param", ParameterKind.DYNAMIC, ParameterDataType.NUMERIC, "mm", null, null, null, true, 0L, NOW, NOW)));
        when(linkRepository.findEffectiveParameterIds(opId)).thenReturn(Set.of(paramId));
        assertThrows(ConflictException.class, () -> linkService.addParameter(opId, paramId));

        // Machine of another section -> 422
        when(linkRepository.findMachineSummary(machineId)).thenReturn(
                Optional.of(new OperationLinkRepository.MachineSummary(machineId, otherSec, true)));
        assertThrows(BusinessRuleException.class, () -> linkService.addMachine(opId, machineId));

        // VENDOR operation rejects machine -> 422
        when(operationRepository.findById(opId)).thenReturn(Optional.of(new OperationRecord(
                opId, "OP80", "HT", secId, "Sec", OperationKind.VENDOR, true, 0L, 0L, 0L, 0L, 0L, NOW, NOW)));
        assertThrows(BusinessRuleException.class, () -> linkService.addMachine(opId, machineId));
    }
}
