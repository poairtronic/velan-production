package com.velan.production.engineering.internal.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.velan.production.engineering.api.OperationCreateRequest;
import com.velan.production.engineering.api.OperationResponse;
import com.velan.production.engineering.api.OperationUpdateRequest;
import com.velan.production.engineering.internal.domain.ChecklistParameterRepository;
import com.velan.production.engineering.internal.domain.OperationKind;
import com.velan.production.engineering.internal.domain.OperationLinkRepository;
import com.velan.production.engineering.internal.domain.OperationRecord;
import com.velan.production.engineering.internal.domain.OperationRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

class OperationFamilyOnOperationTests {

    private static final Instant NOW = Instant.parse("2026-12-21T10:00:00Z");

    @SuppressWarnings("unchecked")
    private static ObjectProvider<Clock> fixedClock() {
        ObjectProvider<Clock> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable(any())).thenReturn(Clock.fixed(NOW, ZoneOffset.UTC));
        return provider;
    }

    @Test
    void createDefaultsOperationFamilyToGeneralWhenOmitted() {
        OperationRepository repo = mock(OperationRepository.class);
        OperationService service = new OperationService(
                repo, mock(OperationLinkRepository.class), mock(ChecklistParameterRepository.class),
                mock(AuditService.class), fixedClock());

        UUID sectionId = UUID.randomUUID();
        UUID opId = UUID.randomUUID();
        when(repo.existsByCodeIgnoreCase("OP-1")).thenReturn(false);
        when(repo.findSectionActive(sectionId)).thenReturn(Optional.of(true));
        when(repo.insert(any(), eq("OP-1"), eq("Turn"), eq(sectionId), eq(OperationKind.IN_HOUSE),
                eq(OperationService.GENERAL_FAMILY_ID), eq(NOW)))
                .thenReturn(new OperationRecord(
                        opId, "OP-1", "Turn", sectionId, "Turning", OperationKind.IN_HOUSE,
                        true, 0, 0, 0, 0, 0, NOW, NOW, null,
                        OperationService.GENERAL_FAMILY_ID, "General"));

        OperationResponse res = service.create(
                new OperationCreateRequest("OP-1", "Turn", sectionId, OperationKind.IN_HOUSE, null));
        assertEquals(OperationService.GENERAL_FAMILY_ID, res.operationFamilyId());
        assertEquals("General", res.operationFamilyName());
    }

    @Test
    void createRejectsInactiveOperationFamily() {
        OperationRepository repo = mock(OperationRepository.class);
        OperationService service = new OperationService(
                repo, mock(OperationLinkRepository.class), mock(ChecklistParameterRepository.class),
                mock(AuditService.class), fixedClock());

        UUID sectionId = UUID.randomUUID();
        UUID inactiveFamilyId = UUID.randomUUID();
        when(repo.existsByCodeIgnoreCase("OP-2")).thenReturn(false);
        when(repo.findSectionActive(sectionId)).thenReturn(Optional.of(true));
        when(repo.findOperationFamilyActive(inactiveFamilyId)).thenReturn(Optional.of(false));

        assertThrows(BusinessRuleException.class, () -> service.create(
                new OperationCreateRequest("OP-2", "Mill", sectionId, OperationKind.IN_HOUSE, inactiveFamilyId)));
    }

    @Test
    void updateKeepsAlreadyAssignedInactiveFamilyAndSaves() {
        OperationRepository repo = mock(OperationRepository.class);
        OperationService service = new OperationService(
                repo, mock(OperationLinkRepository.class), mock(ChecklistParameterRepository.class),
                mock(AuditService.class), fixedClock());

        UUID opId = UUID.randomUUID();
        UUID sectionId = UUID.randomUUID();
        UUID inactiveFamilyId = UUID.randomUUID();
        OperationRecord existing = new OperationRecord(
                opId, "OP-3", "Old Name", sectionId, "Turning", OperationKind.IN_HOUSE,
                true, 0, 0, 0, 0, 0, NOW, NOW, null, inactiveFamilyId, "Legacy");
        OperationRecord updated = new OperationRecord(
                opId, "OP-3", "New Name", sectionId, "Turning", OperationKind.IN_HOUSE,
                true, 0, 0, 0, 0, 0, NOW, NOW, null, inactiveFamilyId, "Legacy");

        when(repo.findById(opId)).thenReturn(Optional.of(existing));
        when(repo.findOperationFamilyActive(inactiveFamilyId)).thenReturn(Optional.of(false));
        when(repo.update(eq(opId), eq("New Name"), eq(sectionId), eq(OperationKind.IN_HOUSE),
                eq(inactiveFamilyId), eq(NOW))).thenReturn(updated);

        OperationResponse res = service.update(
                opId, new OperationUpdateRequest("New Name", sectionId, OperationKind.IN_HOUSE, inactiveFamilyId));
        assertEquals("New Name", res.name());
        assertEquals(inactiveFamilyId, res.operationFamilyId());
    }

    @Test
    void updateRejectsSwitchingToInactiveFamily() {
        OperationRepository repo = mock(OperationRepository.class);
        OperationService service = new OperationService(
                repo, mock(OperationLinkRepository.class), mock(ChecklistParameterRepository.class),
                mock(AuditService.class), fixedClock());

        UUID opId = UUID.randomUUID();
        UUID sectionId = UUID.randomUUID();
        UUID inactiveFamilyId = UUID.randomUUID();
        OperationRecord existing = new OperationRecord(
                opId, "OP-4", "Drill", sectionId, "Turning", OperationKind.IN_HOUSE,
                true, 0, 0, 0, 0, 0, NOW, NOW, null,
                OperationService.GENERAL_FAMILY_ID, "General");

        when(repo.findById(opId)).thenReturn(Optional.of(existing));
        when(repo.findOperationFamilyActive(inactiveFamilyId)).thenReturn(Optional.of(false));

        assertThrows(BusinessRuleException.class, () -> service.update(
                opId, new OperationUpdateRequest("Drill", sectionId, OperationKind.IN_HOUSE, inactiveFamilyId)));
    }
}
