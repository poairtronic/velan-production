package com.velan.production.vendor.internal.application;

import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.vendor.api.VendorCreateRequest;
import com.velan.production.vendor.api.VendorResponse;
import com.velan.production.vendor.api.VendorUpdateRequest;
import com.velan.production.vendor.internal.domain.VendorRecord;
import com.velan.production.vendor.internal.domain.VendorRepository;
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

class VendorServiceTests {

    private static final Instant NOW = Instant.parse("2026-11-30T13:05:00Z");

    private VendorRepository repository;
    private AuditService auditService;
    private VendorService service;

    @BeforeEach
    void setUp() {
        repository = mock(VendorRepository.class);
        auditService = mock(AuditService.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<Clock> clockProvider = mock(ObjectProvider.class);
        when(clockProvider.getIfAvailable(any())).thenReturn(Clock.fixed(NOW, ZoneOffset.UTC));
        service = new VendorService(repository, auditService, clockProvider);
    }

    @Test
    void createUpdateStatusAndNotFound() {
        when(repository.existsByCodeIgnoreCase("V_01")).thenReturn(false);
        when(repository.insert(any(), eq("V_01"), eq("Heat Treat Co"), eq(NOW))).thenAnswer(inv ->
                new VendorRecord(inv.getArgument(0), "V_01", "Heat Treat Co", true, 0L, NOW, NOW));

        VendorResponse created = service.create(new VendorCreateRequest(" V_01 ", " Heat Treat Co "));
        assertEquals("V_01", created.code());
        verify(auditService).record(any());

        when(repository.existsByCodeIgnoreCase("v_01")).thenReturn(true);
        assertThrows(ConflictException.class, () -> service.create(new VendorCreateRequest("v_01", "Dup")));

        UUID id = created.id();
        when(repository.findById(id)).thenReturn(Optional.of(
                new VendorRecord(id, "V_01", "Heat Treat Co", true, 2L, NOW, NOW)));
        when(repository.updateName(id, "Heat Treat Ltd", NOW)).thenReturn(
                new VendorRecord(id, "V_01", "Heat Treat Ltd", true, 2L, NOW, NOW));
        assertEquals("Heat Treat Ltd", service.updateName(id, new VendorUpdateRequest(" Heat Treat Ltd ")).name());

        UUID missing = UUID.randomUUID();
        when(repository.findById(missing)).thenReturn(Optional.empty());
        assertThrows(NotFoundException.class, () -> service.getById(missing));
    }
}
