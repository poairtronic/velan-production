package com.velan.production.execution.internal.application;

import com.velan.production.execution.api.MachineCreateRequest;
import com.velan.production.execution.api.MachineResponse;
import com.velan.production.execution.api.MachineUpdateRequest;
import com.velan.production.execution.internal.domain.MachineRecord;
import com.velan.production.execution.internal.domain.MachineRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.NotFoundException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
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

class MachineServiceTests {

    private static final Instant NOW = Instant.parse("2026-11-30T13:00:00Z");

    private MachineRepository repository;
    private AuditService auditService;
    private MachineService service;

    @BeforeEach
    void setUp() {
        repository = mock(MachineRepository.class);
        auditService = mock(AuditService.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<Clock> clockProvider = mock(ObjectProvider.class);
        when(clockProvider.getIfAvailable(any())).thenReturn(Clock.fixed(NOW, ZoneOffset.UTC));
        service = new MachineService(repository, auditService, clockProvider);
    }

    @Test
    void createRejectsDuplicateCodeAndMissingOrInactiveSection() {
        UUID secId = UUID.randomUUID();
        when(repository.existsByCodeIgnoreCase("lathe-01")).thenReturn(true);
        assertThrows(ConflictException.class, () -> service.create(new MachineCreateRequest("lathe-01", "Lathe", secId)));

        when(repository.existsByCodeIgnoreCase("LATHE-02")).thenReturn(false);
        when(repository.findSectionActive(secId)).thenReturn(Optional.empty());
        assertThrows(BusinessRuleException.class, () -> service.create(new MachineCreateRequest("LATHE-02", "Lathe", secId)));

        when(repository.findSectionActive(secId)).thenReturn(Optional.of(false));
        assertThrows(BusinessRuleException.class, () -> service.create(new MachineCreateRequest("LATHE-02", "Lathe", secId)));
    }

    @Test
    void updateAllowsUnchangedInactiveSectionForNameEditAndGuardsSectionChange() {
        UUID machineId = UUID.randomUUID();
        UUID oldSec = UUID.randomUUID();
        UUID newSec = UUID.randomUUID();

        // Linked to operation (usageCount = 1) -> changing sectionId throws 409 Conflict
        when(repository.findById(machineId)).thenReturn(Optional.of(
                new MachineRecord(machineId, "M1", "Old", oldSec, "Sec 1", true, 1L, NOW, NOW)));
        when(repository.update(machineId, "Renamed", oldSec, NOW)).thenReturn(
                new MachineRecord(machineId, "M1", "Renamed", oldSec, "Sec 1", true, 1L, NOW, NOW));

        MachineResponse res = service.update(machineId, new MachineUpdateRequest(" Renamed ", oldSec));
        assertEquals("Renamed", res.name());
        verify(auditService).record(any());
        assertThrows(ConflictException.class, () -> service.update(machineId, new MachineUpdateRequest("Renamed", newSec)));

        // Unlinked (usageCount = 0) -> changing to inactive section throws 422 BusinessRuleException
        when(repository.findById(machineId)).thenReturn(Optional.of(
                new MachineRecord(machineId, "M1", "Old", oldSec, "Sec 1", true, 0L, NOW, NOW)));
        when(repository.findSectionActive(newSec)).thenReturn(Optional.of(false));
        assertThrows(BusinessRuleException.class, () -> service.update(machineId, new MachineUpdateRequest("Renamed", newSec)));
    }

    @Test
    void getByIdMissingThrows404() {
        UUID id = UUID.randomUUID();
        when(repository.findById(id)).thenReturn(Optional.empty());
        assertThrows(NotFoundException.class, () -> service.getById(id));
    }
}
