package com.velan.production.iam.internal.application;

import com.velan.production.iam.api.DepartmentResponse;
import com.velan.production.iam.api.SectionResponse;
import com.velan.production.iam.internal.domain.DepartmentRecord;
import com.velan.production.iam.internal.domain.DepartmentRepository;
import com.velan.production.iam.internal.domain.SectionRecord;
import com.velan.production.iam.internal.domain.SectionRepository;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.cache.CacheInvalidator;
import com.velan.production.shared.cache.CacheNames;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ErrorCode;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.error.ValidationException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DepartmentAndSectionServiceTests {

    private static final Instant NOW = Instant.parse("2026-11-30T06:00:00Z");

    @Mock
    private DepartmentRepository departmentRepository;

    @Mock
    private SectionRepository sectionRepository;

    @Mock
    private AuditService auditService;

    @Mock
    private CacheInvalidator cacheInvalidator;

    private DepartmentService departmentService;
    private SectionService sectionService;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        ObjectProvider<Clock> clockProvider = mock(ObjectProvider.class);
        when(clockProvider.getIfAvailable(any())).thenReturn(Clock.fixed(NOW, ZoneOffset.UTC));
        departmentService = new DepartmentService(departmentRepository, auditService, cacheInvalidator, clockProvider);
        sectionService = new SectionService(sectionRepository, auditService, cacheInvalidator, clockProvider);
    }

    @Test
    void createDepartmentPersistsAuditsAndEvictsCache() {
        when(departmentRepository.existsByCode("PROD", null)).thenReturn(false);
        when(departmentRepository.insert(any(), eq("PROD"), eq("Production"), eq(NOW)))
                .thenAnswer(inv -> new DepartmentRecord(inv.getArgument(0), "PROD", "Production", true, NOW, NOW));

        DepartmentResponse response = departmentService.create(" PROD ", " Production ");

        assertEquals("PROD", response.code());
        assertEquals("Production", response.name());
        assertTrue(response.active());
        verify(cacheInvalidator).evictAfterCommit(CacheNames.DEPARTMENTS, response.id());

        ArgumentCaptor<AuditEvent> eventCaptor = ArgumentCaptor.forClass(AuditEvent.class);
        verify(auditService).record(eventCaptor.capture());
        assertEquals(AuditAction.CREATE, eventCaptor.getValue().action());
        assertEquals("DEPARTMENT", eventCaptor.getValue().entityType());
    }

    @Test
    void createDepartmentRejectsDuplicateCodeWith409() {
        when(departmentRepository.existsByCode("PROD", null)).thenReturn(true);

        ConflictException ex = assertThrows(ConflictException.class,
                () -> departmentService.create("PROD", "Production"));
        assertEquals(ErrorCode.ERR_CONFLICT, ex.getErrorCode());
    }

    @Test
    void updateSystemDepartmentCodeIsBlocked() {
        UUID id = UUID.randomUUID();
        when(departmentRepository.findById(id))
                .thenReturn(Optional.of(new DepartmentRecord(id, "SYSTEM", "SYSTEM", true, NOW, NOW)));

        ConflictException ex = assertThrows(ConflictException.class,
                () -> departmentService.update(id, "OTHER", "System"));
        assertEquals(ErrorCode.ERR_CONFLICT, ex.getErrorCode());
    }

    @Test
    void deactivateSystemDepartmentIsBlocked() {
        UUID id = UUID.randomUUID();
        when(departmentRepository.findById(id))
                .thenReturn(Optional.of(new DepartmentRecord(id, "SYSTEM", "SYSTEM", true, NOW, NOW)));

        ConflictException ex = assertThrows(ConflictException.class,
                () -> departmentService.updateStatus(id, false, "cleanup"));
        assertEquals(ErrorCode.ERR_CONFLICT, ex.getErrorCode());
    }

    @Test
    void deactivateDepartmentWithActiveUsersIsBlockedWithCount() {
        UUID id = UUID.randomUUID();
        when(departmentRepository.findById(id))
                .thenReturn(Optional.of(new DepartmentRecord(id, "PROD", "Production", true, NOW, NOW)));
        when(departmentRepository.countActiveUsers(id)).thenReturn(3L);

        ConflictException ex = assertThrows(ConflictException.class,
                () -> departmentService.updateStatus(id, false, "retire"));
        assertEquals(ErrorCode.ERR_CONFLICT, ex.getErrorCode());
        assertTrue(ex.getMessage().contains("3 active user(s)"));
    }

    @Test
    void deactivateSectionWithBlockersReportsAllCounts() {
        UUID id = UUID.randomUUID();
        when(sectionRepository.findById(id))
                .thenReturn(Optional.of(new SectionRecord(id, "CNC", "CNC Bay", true, NOW, NOW)));
        when(sectionRepository.countBlockingReferences(id))
                .thenReturn(new SectionRepository.SectionBlockingCounts(2L, 4L, 1L));

        ConflictException ex = assertThrows(ConflictException.class,
                () -> sectionService.updateStatus(id, false, "retire"));
        assertEquals(ErrorCode.ERR_CONFLICT, ex.getErrorCode());
        assertTrue(ex.getMessage().contains("2 active user(s)"));
        assertTrue(ex.getMessage().contains("4 active operation(s)"));
        assertTrue(ex.getMessage().contains("1 active machine(s)"));
    }

    @Test
    void deactivateSectionWithoutBlockersSucceedsAndAudits() {
        UUID id = UUID.randomUUID();
        when(sectionRepository.findById(id))
                .thenReturn(Optional.of(new SectionRecord(id, "CNC", "CNC Bay", true, NOW, NOW)));
        when(sectionRepository.countBlockingReferences(id))
                .thenReturn(new SectionRepository.SectionBlockingCounts(0L, 0L, 0L));
        when(sectionRepository.updateActive(id, false, NOW))
                .thenReturn(new SectionRecord(id, "CNC", "CNC Bay", false, NOW, NOW));

        SectionResponse response = sectionService.updateStatus(id, false, "retired");

        assertFalse(response.active());
        verify(cacheInvalidator).evictAfterCommit(CacheNames.SECTIONS, id);
        ArgumentCaptor<AuditEvent> eventCaptor = ArgumentCaptor.forClass(AuditEvent.class);
        verify(auditService).record(eventCaptor.capture());
        assertEquals(AuditAction.STATUS_CHANGE, eventCaptor.getValue().action());
        assertEquals("retired", eventCaptor.getValue().reason());
    }

    @Test
    void missingEntityAndUnsupportedSortReturnExpectedExceptions() {
        UUID missing = UUID.randomUUID();
        when(departmentRepository.findById(missing)).thenReturn(Optional.empty());
        assertThrows(NotFoundException.class, () -> departmentService.getById(missing));

        ValidationException ex = assertThrows(ValidationException.class,
                () -> sectionService.list(0, 20, "unknown,asc", null, null));
        assertEquals(ErrorCode.ERR_VALIDATION, ex.getErrorCode());
    }
}
