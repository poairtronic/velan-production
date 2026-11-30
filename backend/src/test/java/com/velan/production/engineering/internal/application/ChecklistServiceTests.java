package com.velan.production.engineering.internal.application;

import com.velan.production.engineering.api.ChecklistCreateRequest;
import com.velan.production.engineering.api.ChecklistResponse;
import com.velan.production.engineering.internal.domain.ChecklistParameterRecord;
import com.velan.production.engineering.internal.domain.ChecklistParameterRepository;
import com.velan.production.engineering.internal.domain.ChecklistRecord;
import com.velan.production.engineering.internal.domain.ChecklistRepository;
import com.velan.production.engineering.internal.domain.ParameterDataType;
import com.velan.production.engineering.internal.domain.ParameterKind;
import com.velan.production.engineering.internal.domain.ParameterRecord;
import com.velan.production.engineering.internal.domain.ParameterRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.NotFoundException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ChecklistServiceTests {

    private static final Instant NOW = Instant.parse("2026-11-30T12:00:00Z");

    private ChecklistRepository checklistRepository;
    private ChecklistParameterRepository linkRepository;
    private ParameterRepository parameterRepository;
    private AuditService auditService;
    private ChecklistService checklistService;
    private ChecklistParameterService linkService;

    @BeforeEach
    void setUp() {
        checklistRepository = mock(ChecklistRepository.class);
        linkRepository = mock(ChecklistParameterRepository.class);
        parameterRepository = mock(ParameterRepository.class);
        auditService = mock(AuditService.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<Clock> clockProvider = mock(ObjectProvider.class);
        when(clockProvider.getIfAvailable(any())).thenReturn(Clock.fixed(NOW, ZoneOffset.UTC));
        checklistService = new ChecklistService(checklistRepository, linkRepository, auditService, clockProvider);
        linkService = new ChecklistParameterService(checklistRepository, linkRepository, parameterRepository, auditService);
    }

    @Test
    void createAllowsEmptyChecklistWithZeroParameterCountAndRejectsDuplicateCode() {
        when(checklistRepository.existsByCodeIgnoreCase("CL_01")).thenReturn(false);
        when(checklistRepository.insert(any(), eq("CL_01"), eq("First"), eq("Desc"), eq(NOW)))
                .thenAnswer(inv -> new ChecklistRecord(inv.getArgument(0), "CL_01", "First", "Desc", true, 0L, 0L, NOW, NOW));

        ChecklistResponse created = checklistService.create(new ChecklistCreateRequest(" CL_01 ", " First ", " Desc "));
        assertEquals(0L, created.parameterCount());
        assertEquals(0L, created.usageCount());

        when(checklistRepository.existsByCodeIgnoreCase("cl_01")).thenReturn(true);
        assertThrows(ConflictException.class, () -> checklistService.create(new ChecklistCreateRequest("cl_01", "Dup", null)));
    }

    @Test
    void addParameterRejectsInactiveParameterAndDuplicateLink() {
        UUID clId = UUID.randomUUID();
        UUID paramId = UUID.randomUUID();
        when(checklistRepository.findById(clId)).thenReturn(Optional.of(
                new ChecklistRecord(clId, "CL", "Checklist", null, true, 0L, 0L, NOW, NOW)));

        when(parameterRepository.findById(paramId)).thenReturn(Optional.of(
                new ParameterRecord(paramId, "P1", "Param", ParameterKind.DYNAMIC, ParameterDataType.NUMERIC,
                        "mm", null, null, null, false, 0L, NOW, NOW)));
        assertThrows(BusinessRuleException.class, () -> linkService.addParameter(clId, paramId));

        when(parameterRepository.findById(paramId)).thenReturn(Optional.of(
                new ParameterRecord(paramId, "P1", "Param", ParameterKind.DYNAMIC, ParameterDataType.NUMERIC,
                        "mm", null, null, null, true, 0L, NOW, NOW)));
        when(linkRepository.existsByChecklistIdAndParameterId(clId, paramId)).thenReturn(true);
        assertThrows(ConflictException.class, () -> linkService.addParameter(clId, paramId));
    }

    @Test
    void removeMissingLinkThrows404AndReorderValidatesExactSet() {
        UUID clId = UUID.randomUUID();
        UUID p1 = UUID.randomUUID();
        UUID p2 = UUID.randomUUID();
        when(checklistRepository.findById(clId)).thenReturn(Optional.of(
                new ChecklistRecord(clId, "CL", "Checklist", null, true, 0L, 2L, NOW, NOW)));
        when(linkRepository.findByChecklistIdAndParameterId(clId, p1)).thenReturn(Optional.empty());
        assertThrows(NotFoundException.class, () -> linkService.removeParameter(clId, p1));

        when(linkRepository.findByChecklistId(clId)).thenReturn(List.of(
                new ChecklistParameterRecord(UUID.randomUUID(), clId, p1, "P1", "P1", ParameterKind.DYNAMIC, ParameterDataType.NUMERIC, "mm", 1, true),
                new ChecklistParameterRecord(UUID.randomUUID(), clId, p2, "P2", "P2", ParameterKind.STATIC, ParameterDataType.TEXT, null, 2, true)));
        assertThrows(BusinessRuleException.class, () -> linkService.reorder(clId, List.of(p1)));
        assertThrows(BusinessRuleException.class, () -> linkService.reorder(clId, List.of(p1, p1)));
        verify(linkRepository, org.mockito.Mockito.never()).reorder(any(), any());
    }
}
