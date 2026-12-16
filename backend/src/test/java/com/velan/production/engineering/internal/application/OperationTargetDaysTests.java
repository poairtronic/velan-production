package com.velan.production.engineering.internal.application;

import com.velan.production.engineering.api.OperationResponse;
import com.velan.production.engineering.internal.domain.ChecklistParameterRepository;
import com.velan.production.engineering.internal.domain.OperationKind;
import com.velan.production.engineering.internal.domain.OperationLinkRepository;
import com.velan.production.engineering.internal.domain.OperationRecord;
import com.velan.production.engineering.internal.domain.OperationRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.error.ValidationException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OperationTargetDaysTests {

    @Test
    void validRangeAndNullClearSucceed() {
        OperationRepository repo = mock(OperationRepository.class);
        AuditService audit = mock(AuditService.class);
        UUID id = UUID.randomUUID();
        UUID secId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-16T10:00:00Z");

        OperationRecord before = new OperationRecord(
                id, "OP1", "Turning", secId, "Machining", OperationKind.IN_HOUSE, true,
                0, 0, 0, 0, 0, now, now, null);
        OperationRecord afterSet = new OperationRecord(
                id, "OP1", "Turning", secId, "Machining", OperationKind.IN_HOUSE, true,
                0, 0, 0, 0, 0, now, now, 5);
        OperationRecord afterClear = new OperationRecord(
                id, "OP1", "Turning", secId, "Machining", OperationKind.IN_HOUSE, true,
                0, 0, 0, 0, 0, now, now, null);

        when(repo.findById(id)).thenReturn(Optional.of(before));
        when(repo.updateTargetDays(eq(id), eq(5), any())).thenReturn(afterSet);
        when(repo.updateTargetDays(eq(id), eq(null), any())).thenReturn(afterClear);

        @SuppressWarnings("unchecked")
        ObjectProvider<Clock> clockProvider = mock(ObjectProvider.class);
        when(clockProvider.getIfAvailable(any())).thenReturn(Clock.fixed(now, ZoneOffset.UTC));

        OperationService service = new OperationService(
                repo, mock(OperationLinkRepository.class), mock(ChecklistParameterRepository.class), audit, clockProvider);

        OperationResponse setRes = service.updateTargetDays(id, 5);
        assertEquals(5, setRes.targetDays());

        OperationResponse clearRes = service.updateTargetDays(id, null);
        assertNull(clearRes.targetDays());
    }

    @Test
    void outOfRangeThrowsValidationException() {
        @SuppressWarnings("unchecked")
        ObjectProvider<Clock> clockProvider = mock(ObjectProvider.class);
        when(clockProvider.getIfAvailable(any())).thenReturn(Clock.systemUTC());
        OperationService service = new OperationService(
                mock(OperationRepository.class),
                mock(OperationLinkRepository.class),
                mock(ChecklistParameterRepository.class),
                mock(AuditService.class),
                clockProvider);

        UUID id = UUID.randomUUID();
        assertThrows(ValidationException.class, () -> service.updateTargetDays(id, 0));
        assertThrows(ValidationException.class, () -> service.updateTargetDays(id, -1));
        assertThrows(ValidationException.class, () -> service.updateTargetDays(id, 366));
        assertThrows(ValidationException.class, () -> service.bulkUpdateTargetDays(List.of(), 3));
    }

    @Test
    void unknownOperationIdThrowsNotFoundException() {
        OperationRepository repo = mock(OperationRepository.class);
        UUID id = UUID.randomUUID();
        when(repo.findById(id)).thenReturn(Optional.empty());

        @SuppressWarnings("unchecked")
        ObjectProvider<Clock> clockProvider = mock(ObjectProvider.class);
        when(clockProvider.getIfAvailable(any())).thenReturn(Clock.systemUTC());
        OperationService service = new OperationService(
                repo,
                mock(OperationLinkRepository.class),
                mock(ChecklistParameterRepository.class),
                mock(AuditService.class),
                clockProvider);

        assertThrows(NotFoundException.class, () -> service.updateTargetDays(id, 10));
    }
}
