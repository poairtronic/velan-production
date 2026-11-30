package com.velan.production.engineering.internal.application;

import com.velan.production.engineering.api.UnitResponse;
import com.velan.production.engineering.internal.domain.UnitRecord;
import com.velan.production.engineering.internal.domain.UnitRepository;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.error.ValidationException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UnitServiceTests {

    private static final Instant NOW = Instant.parse("2026-11-30T10:00:00Z");

    private UnitRepository repository;
    private AuditService auditService;
    private UnitService unitService;
    private UnitValidationService validationService;

    @BeforeEach
    void setUp() {
        repository = mock(UnitRepository.class);
        auditService = mock(AuditService.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<Clock> clockProvider = mock(ObjectProvider.class);
        when(clockProvider.getIfAvailable(any())).thenReturn(Clock.fixed(NOW, ZoneOffset.UTC));
        unitService = new UnitService(repository, auditService, clockProvider);
        validationService = new UnitValidationService(repository);
    }

    @Test
    void createPersistsNormalizedUnitAndRecordsAudit() {
        when(repository.existsByCode("psi")).thenReturn(false);
        when(repository.insert(any(UUID.class), eq("psi"), eq("Pounds per square inch"), eq(NOW)))
                .thenAnswer(inv -> new UnitRecord(inv.getArgument(0), "psi", "Pounds per square inch", true, 0L, NOW, NOW));

        UnitResponse created = unitService.create(" psi ", " Pounds per square inch ");

        assertEquals("psi", created.code());
        assertEquals("Pounds per square inch", created.name());
        verify(auditService).record(any(AuditEvent.class));
    }

    @Test
    void createRejectsDuplicateCodeWith409() {
        when(repository.existsByCode("mm")).thenReturn(true);
        assertThrows(ConflictException.class, () -> unitService.create("mm", "Millimeter"));
        verify(auditService, never()).record(any());
    }

    @Test
    void getByIdThrows404WhenMissing() {
        UUID id = UUID.randomUUID();
        when(repository.findById(id)).thenReturn(Optional.empty());
        assertThrows(NotFoundException.class, () -> unitService.getById(id));
    }

    @Test
    void updateNameUpdatesOnlyNameAndAuditsWhenChanged() {
        UUID id = UUID.randomUUID();
        UnitRecord existing = new UnitRecord(id, "mm", "Millimeter", true, 2L, NOW, NOW);
        UnitRecord updated = new UnitRecord(id, "mm", "Millimetre", true, 2L, NOW, NOW);
        when(repository.findById(id)).thenReturn(Optional.of(existing));
        when(repository.updateName(id, "Millimetre", NOW)).thenReturn(updated);

        UnitResponse res = unitService.updateName(id, " Millimetre ");
        assertEquals("mm", res.code());
        assertEquals("Millimetre", res.name());
        assertEquals(2L, res.usageCount());
        verify(auditService).record(any(AuditEvent.class));
    }

    @Test
    void updateStatusIsIdempotentWhenUnchangedAndAuditsOnChange() {
        UUID id = UUID.randomUUID();
        UnitRecord active = new UnitRecord(id, "mm", "Millimeter", true, 3L, NOW, NOW);
        UnitRecord inactive = new UnitRecord(id, "mm", "Millimeter", false, 3L, NOW, NOW);
        when(repository.findById(id)).thenReturn(Optional.of(active));

        UnitResponse same = unitService.updateStatus(id, true, "noop");
        assertEquals(true, same.active());
        verify(auditService, never()).record(any());

        when(repository.updateActive(id, false, NOW)).thenReturn(inactive);
        UnitResponse deactivated = unitService.updateStatus(id, false, "Deprecated");
        assertEquals(false, deactivated.active());
        assertEquals(3L, deactivated.usageCount());
        verify(auditService).record(org.mockito.ArgumentMatchers.argThat(ev -> ev.action() == AuditAction.STATUS_CHANGE));
    }

    @Test
    void listRejectsUnsupportedSortField() {
        assertThrows(ValidationException.class, () -> unitService.list(0, 20, "unknown,asc", null, null));
    }

    @Test
    void validationHelperAcceptsNullBlankOrActiveAndRejectsUnknownOrInactive() {
        assertNull(validationService.validateOptionalActiveUnitCode(null));
        assertNull(validationService.validateOptionalActiveUnitCode("   "));

        when(repository.findByCode("mm")).thenReturn(Optional.of(
                new UnitRecord(UUID.randomUUID(), "mm", "Millimeter", true, 0L, NOW, NOW)));
        assertEquals("mm", validationService.validateOptionalActiveUnitCode(" mm "));

        when(repository.findByCode("bad")).thenReturn(Optional.empty());
        assertThrows(BusinessRuleException.class, () -> validationService.validateOptionalActiveUnitCode("bad"));

        when(repository.findByCode("old")).thenReturn(Optional.of(
                new UnitRecord(UUID.randomUUID(), "old", "Old Unit", false, 0L, NOW, NOW)));
        assertThrows(BusinessRuleException.class, () -> validationService.validateOptionalActiveUnitCode("old"));
    }
}
