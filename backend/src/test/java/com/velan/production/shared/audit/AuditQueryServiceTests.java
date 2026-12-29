package com.velan.production.shared.audit;

import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.persistence.PageQuery;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuditQueryServiceTests {

    private static final Instant NOW = Instant.parse("2026-12-29T08:00:00Z");

    @Mock
    private AuditLogRepository repository;
    @Mock
    private AuditService auditService;

    private AuditQueryService service;

    @BeforeEach
    void setUp() {
        service = new AuditQueryService(repository, auditService, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void searchSupportsDepartmentAndKeywordFiltering() {
        UUID deptId = UUID.randomUUID();
        when(repository.count(any(), any())).thenReturn(1L);
        when(repository.queryEnriched(any(), any())).thenReturn(List.of(
                new AuditQueryService.AuditRecord(
                        UUID.randomUUID(), null, "req-1", UUID.randomUUID(), "PM",
                        "Arun Kumar", "arun.k", deptId, "PROD", "Production",
                        "UPDATE", "SIZE_CARDS", "sc-1", "{\"newValue\":{\"status\":\"ACTIVE\"}}", NOW)));

        PageQuery.PageResult<AuditQueryService.AuditRecord> res = service.search(
                null, null, null, null, deptId, AuditAction.UPDATE, "arun", null, null,
                PageQuery.of(0, 20, "created_at,desc"));

        assertEquals(1, res.items().size());
        assertEquals("Arun Kumar", res.items().getFirst().actorName());
        assertEquals("Production", res.items().getFirst().departmentName());

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        verify(repository).queryEnriched(sqlCaptor.capture(), any());
        assertTrue(sqlCaptor.getValue().contains("u.department_id = ?"));
        assertTrue(sqlCaptor.getValue().contains("LOWER(COALESCE(u.name, '')) LIKE ?"));
    }

    @Test
    void purgeOlderThanRejectsLessThan30DaysAndDeletesExpiredWithAudit() {
        UUID adminId = UUID.randomUUID();
        assertThrows(ValidationException.class, () -> service.purgeOlderThan(29, adminId, "ADMIN", "too early"));
        assertThrows(ValidationException.class, () -> service.purgeOlderThan(0, adminId, "ADMIN", "wipe all"));

        Instant expectedCutoff = NOW.minusSeconds(30L * 86_400L);
        when(repository.deleteBefore(expectedCutoff)).thenReturn(42);

        AuditQueryService.PurgeResult result = service.purgeOlderThan(30, adminId, "ADMIN", "monthly cleanup");
        assertEquals(42, result.deletedCount());
        assertEquals(expectedCutoff, result.cutoff());
        verify(repository).deleteBefore(expectedCutoff);
        verify(auditService).record(any(AuditEvent.class), eq(adminId), eq("ADMIN"));
    }

    @Test
    void exportCsvEscapesQuotesAndIncludesEnrichedColumns() {
        when(repository.queryEnriched(any(), any())).thenReturn(List.of(
                new AuditQueryService.AuditRecord(
                        UUID.randomUUID(), null, "req-2", UUID.randomUUID(), "ADMIN",
                        "Admin User", "admin", null, null, "System",
                        "UPDATE", "USERS", "u-1", "{\"reason\":\"changed, role\"}", NOW)));

        String csv = service.exportCsv(null, null, null, null, null, null, null, null, null);
        assertTrue(csv.startsWith("Timestamp,Actor Name,Actor Login,Role,Department,Action,Entity Type,Entity ID,Request ID,Details\n"));
        assertTrue(csv.contains("Admin User"));
        assertTrue(csv.contains("\"{\"\"reason\"\":\"\"changed, role\"\"}\""));
    }

    @Test
    void statsCountsRetentionEligibleRows() {
        when(repository.count(eq("SELECT COUNT(*) FROM audit_logs"), any())).thenReturn(100L);
        when(repository.count(contains("created_at >= ?"), any())).thenReturn(25L);
        when(repository.count(contains("actor_id <> ?"), any())).thenReturn(4L);
        when(repository.count(contains("created_at < ?"), any())).thenReturn(18L);

        AuditQueryService.AuditStats stats = service.getStats();
        assertEquals(100L, stats.total());
        assertEquals(25L, stats.last24Hours());
        assertEquals(4L, stats.activeActors24h());
        assertEquals(18L, stats.olderThan30Days());
        assertEquals(30, stats.retentionDays());
    }
}
