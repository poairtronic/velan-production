package com.velan.production.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.velan.production.execution.api.QcWorklistResponse;
import com.velan.production.execution.api.QcWorklistSummaryResponse;
import com.velan.production.execution.internal.application.WorklistRepository;
import com.velan.production.execution.internal.application.WorklistService;
import com.velan.production.execution.internal.infrastructure.JdbcWorklistRepository;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionRepository;
import com.velan.production.shared.security.SectionScope;
import com.velan.production.shared.security.SectionScopeResolver;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class QcWorklistTests {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 8);
    private static final UUID QC_ID = UUID.randomUUID();
    private static final UUID PM_ID = UUID.randomUUID();
    private static final UUID SEC1_ID = UUID.randomUUID();
    private static final AuthenticatedUser QC_USER = new AuthenticatedUser(QC_ID, "qc1", List.of("QC"), false);
    private static final AuthenticatedUser PM_USER = new AuthenticatedUser(PM_ID, "pm1", List.of("PM"), false);

    @Test
    void worklistFiltersAndNewFieldsAndUnchangedDefaults() {
        WorklistRepository repo = mock(WorklistRepository.class);
        SectionScopeResolver scopeResolver = mock(SectionScopeResolver.class);
        WorklistService service = new WorklistService(repo, scopeResolver);

        when(scopeResolver.resolve(QC_ID, QC_USER.roles())).thenReturn(SectionScope.restricted(Set.of(SEC1_ID)));

        UUID scId = UUID.randomUUID();
        UUID scProductId = UUID.randomUUID();
        UUID stepId = UUID.randomUUID();
        Instant submittedAt = Instant.parse("2026-12-08T10:00:00Z");
        Instant qcStartedAt = Instant.parse("2026-12-08T10:30:00Z");

        var item = new QcWorklistResponse.QcWorklistItem(
                UUID.randomUUID(), UUID.randomUUID(), "SC-1/P1/001", 1, "IN_PRODUCTION", "QC_IN_PROGRESS",
                scId, "SC-1", Instant.parse("2026-12-08T08:00:00Z"), scProductId, "Flange", stepId, 10,
                UUID.randomUUID(), "OP10", "Turning", SEC1_ID, "SEC1", 2L,
                submittedAt, QC_ID, qcStartedAt);

        when(repo.countQcWorklistItems(TODAY, scId, scProductId, stepId, "QC_IN_PROGRESS", Set.of(SEC1_ID)))
                .thenReturn(1L);
        when(repo.findQcWorklistItems(TODAY, scId, scProductId, stepId, "QC_IN_PROGRESS", Set.of(SEC1_ID), 100, 0))
                .thenReturn(List.of(item));

        QcWorklistResponse filtered = service.qcWorklist(
                TODAY, scId, scProductId, stepId, "qc_in_progress", null, null, QC_USER);
        assertEquals(1L, filtered.totalElements());
        assertEquals(submittedAt, filtered.items().getFirst().submittedAt());
        assertEquals(QC_ID, filtered.items().getFirst().qcStartedBy());
        assertEquals(qcStartedAt, filtered.items().getFirst().qcStartedAt());

        // Invalid status filter rejected
        assertThrows(ValidationException.class, () ->
                service.qcWorklist(TODAY, scId, null, null, "OPENED", null, null, QC_USER));

        // READY status filter accepted for QC-kind filtering
        when(repo.countQcWorklistItems(TODAY, null, null, null, "READY", Set.of(SEC1_ID))).thenReturn(1L);
        when(repo.findQcWorklistItems(TODAY, null, null, null, "READY", Set.of(SEC1_ID), 100, 0))
                .thenReturn(List.of(item));
        QcWorklistResponse readyRes = service.qcWorklist(TODAY, null, null, null, "ready", null, null, QC_USER);
        assertEquals(1L, readyRes.totalElements());

        // Unchanged default behavior (4-arg overload delegates to default methods without filters)
        when(repo.countQcWorklistItems(null, Set.of(SEC1_ID))).thenReturn(1L);
        when(repo.findQcWorklistItems(null, Set.of(SEC1_ID), 100, 0)).thenReturn(List.of(item));
        QcWorklistResponse defaults = service.qcWorklist(null, null, null, QC_USER);
        assertEquals(100, defaults.size());
        assertEquals(1L, defaults.totalElements());

        // Verify JdbcWorklistRepository SQL builds filters, new columns, and includes VENDOR
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<JdbcTemplate> jdbcProvider = mock(ObjectProvider.class);
        when(jdbcProvider.getIfAvailable()).thenReturn(jdbc);
        JdbcWorklistRepository jdbcRepo = new JdbcWorklistRepository(jdbcProvider);

        when(jdbc.queryForObject(anyString(), eq(Long.class), any(Object[].class))).thenReturn(1L);
        when(jdbc.query(anyString(), anyRowMapper(), any(Object[].class))).thenReturn(List.of(item));

        jdbcRepo.countQcWorklistItems(TODAY, scId, scProductId, stepId, "QC_PENDING", Set.of(SEC1_ID));
        jdbcRepo.findQcWorklistItems(TODAY, scId, scProductId, stepId, "QC_PENDING", Set.of(SEC1_ID), 50, 0);

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(sqlCaptor.capture(), anyRowMapper(), any(Object[].class));
        String sql = sqlCaptor.getValue();
        assertTrue(sql.contains("op.kind = 'IN_HOUSE'"));
        assertTrue(sql.contains("op.kind = 'QC'"));
        assertTrue(sql.contains("op.kind = 'VENDOR'"));
        assertTrue(sql.contains("sh.id = ?"));
        assertTrue(sql.contains("pc.sc_product_id = ?"));
        assertTrue(sql.contains("po.snapshot_step_id = ?"));
        assertTrue(sql.contains("po.status = ?"));
        assertTrue(sql.contains("po.submitted_at"));
        assertTrue(sql.contains("po.qc_started_by"));
        assertTrue(sql.contains("po.qc_started_at"));
    }

    @Test
    void summaryGroupsRespectsSectionsIncludesVendorAndUsesAtMostTwoSql() {
        // 1. Fail-closed on 0 sections (1 SQL in SectionScopeResolver, 0 in WorklistRepository)
        PermissionRepository permRepo = mock(PermissionRepository.class);
        when(permRepo.findUserSections(QC_ID)).thenReturn(Set.of());
        SectionScopeResolver scopeResolver = new SectionScopeResolver(permRepo);

        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<JdbcTemplate> jdbcProvider = mock(ObjectProvider.class);
        when(jdbcProvider.getIfAvailable()).thenReturn(jdbc);
        JdbcWorklistRepository jdbcRepo = new JdbcWorklistRepository(jdbcProvider);

        WorklistService service = new WorklistService(jdbcRepo, scopeResolver);
        QcWorklistSummaryResponse empty = service.qcSummary(null, QC_USER);
        assertTrue(empty.items().isEmpty());
        verify(jdbc, never()).query(anyString(), anyRowMapper(), any(Object[].class));

        // 2. Restricted sections -> 1 SQL in SectionScopeResolver + 1 SQL in JdbcWorklistRepository (<= 2 total)
        when(permRepo.findUserSections(QC_ID)).thenReturn(Set.of(SEC1_ID));
        var summaryItem = new QcWorklistSummaryResponse.QcSummaryItem(
                UUID.randomUUID(), "SC-1", UUID.randomUUID(), "Flange", UUID.randomUUID(), 10,
                UUID.randomUUID(), "OP10", "Turning", SEC1_ID, "SEC1", 4L, 2L, 1L);
        when(jdbc.query(anyString(), anySummaryMapper(), any(Object[].class))).thenReturn(List.of(summaryItem));

        QcWorklistSummaryResponse res = service.qcSummary(TODAY, QC_USER);
        assertEquals(1, res.items().size());
        assertEquals(4L, res.items().getFirst().qcPendingCount());
        assertEquals(2L, res.items().getFirst().qcInProgressCount());
        assertEquals(1L, res.items().getFirst().claimedByMeCount());

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        verify(jdbc, times(1)).query(sqlCaptor.capture(), anySummaryMapper(), any(Object[].class));
        String sql = sqlCaptor.getValue();
        assertTrue(sql.contains("op.kind = 'IN_HOUSE'"));
        assertTrue(sql.contains("op.kind = 'QC'"));
        assertTrue(sql.contains("po.status IN ('READY', 'QC_IN_PROGRESS')"));
        assertTrue(sql.contains("po.status IN ('QC_PENDING', 'QC_IN_PROGRESS')"));
        assertTrue(sql.contains("po.status IN ('QC_PENDING', 'READY')"));
        assertTrue(sql.contains("op.kind = 'VENDOR'"));
        assertTrue(sql.contains("op.section_id IN (?)"));
        assertTrue(sql.contains("po.qc_started_by = ?"));
        assertTrue(sql.contains("GROUP BY"));

        // 3. PM gets all sections (no section IN filter)
        when(jdbc.query(anyString(), anySummaryMapper(), any(Object[].class))).thenReturn(List.of(summaryItem));
        service.qcSummary(null, PM_USER);
        verify(jdbc, times(2)).query(sqlCaptor.capture(), anySummaryMapper(), any(Object[].class));
        assertTrue(!sqlCaptor.getValue().contains("op.section_id IN"));
        verify(permRepo, times(2)).findUserSections(any()); // Only called for QC_USER (twice), never for PM_USER
        verify(permRepo, never()).findRolePermissions(any());
        verify(permRepo, never()).findUserOverrides(any());
    }

    @Test
    void worklistAndSummaryConstructorsAndVendorManualSqlMatchRules() {
        UUID scId = UUID.randomUUID();
        UUID scProductId = UUID.randomUUID();
        UUID stepId = UUID.randomUUID();
        UUID opId = UUID.randomUUID();
        UUID trackerId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-09T09:00:00Z");

        var legacy19 = new QcWorklistResponse.QcWorklistItem(
                UUID.randomUUID(), UUID.randomUUID(), "SC-1/P1/001", 1, "IN_PRODUCTION", "QC_PENDING",
                scId, "SC-1", now, scProductId, "Flange", stepId, 10,
                opId, "OP10", "Turning", SEC1_ID, "SEC1", 1L);
        assertEquals(null, legacy19.qcRoute());
        assertEquals(false, legacy19.qcStartedByInactive());

        var legacy22 = new QcWorklistResponse.QcWorklistItem(
                UUID.randomUUID(), UUID.randomUUID(), "SC-1/P1/002", 2, "IN_PRODUCTION", "QC_IN_PROGRESS",
                scId, "SC-1", now, scProductId, "Flange", stepId, 10,
                opId, "OP10", "Turning", SEC1_ID, "SEC1", 2L, now, QC_ID, now);
        assertEquals(null, legacy22.operationKind());
        assertEquals(null, legacy22.qcRoute());
        assertEquals(false, legacy22.qcStartedByInactive());

        var rmVendorItem = new QcWorklistResponse.QcWorklistItem(
                UUID.randomUUID(), UUID.randomUUID(), "SC-1/P1/003", 3, "IN_PRODUCTION", "QC_PENDING",
                scId, "SC-1", now, scProductId, "Flange", stepId, 20,
                opId, "OP20", "Heat Treat", SEC1_ID, "SEC1", 1L, now, null, null,
                "VENDOR", trackerId, "DC-1001", "Acme Heat", "RM", null, false);
        assertEquals("VENDOR", rmVendorItem.operationKind());
        assertEquals("RM", rmVendorItem.qcRoute());
        assertEquals("DC-1001", rmVendorItem.dcNumber());
        assertEquals("Acme Heat", rmVendorItem.vendorName());

        var manualVendorItem = new QcWorklistResponse.QcWorklistItem(
                UUID.randomUUID(), UUID.randomUUID(), "SC-1/P1/004", 4, "IN_PRODUCTION", "QC_IN_PROGRESS",
                scId, "SC-1", now, scProductId, "Flange", stepId, 20,
                opId, "OP20", "Heat Treat", SEC1_ID, "SEC1", 1L, null, QC_ID, now,
                "VENDOR", null, null, null, "MANUAL", "Inspector Inactive", true);
        assertEquals("MANUAL", manualVendorItem.qcRoute());
        assertEquals("Inspector Inactive", manualVendorItem.qcStartedByName());
        assertTrue(manualVendorItem.qcStartedByInactive());

        var summary14 = new QcWorklistSummaryResponse.QcSummaryItem(
                scId, "SC-1", scProductId, "Flange", stepId, 10,
                opId, "OP10", "Turning", SEC1_ID, "SEC1", 3L, 1L, 0L);
        assertEquals(null, summary14.operationKind());
        assertEquals(0L, summary14.inactiveClaimCount());

        var summary16 = new QcWorklistSummaryResponse.QcSummaryItem(
                scId, "SC-1", scProductId, "Flange", stepId, 20,
                opId, "OP20", "Heat Treat", SEC1_ID, "SEC1", 2L, 1L, 0L, "VENDOR", 1L);
        assertEquals("VENDOR", summary16.operationKind());
        assertEquals(1L, summary16.inactiveClaimCount());

        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<JdbcTemplate> jdbcProvider = mock(ObjectProvider.class);
        when(jdbcProvider.getIfAvailable()).thenReturn(jdbc);
        JdbcWorklistRepository jdbcRepo = new JdbcWorklistRepository(jdbcProvider);

        when(jdbc.query(anyString(), anyRowMapper(), any(Object[].class))).thenReturn(List.of(rmVendorItem));
        when(jdbc.query(anyString(), anySummaryMapper(), any(Object[].class))).thenReturn(List.of(summary16));

        jdbcRepo.findQcWorklistItems(TODAY, scId, scProductId, stepId, null, Set.of(SEC1_ID), 50, 0);
        jdbcRepo.findQcWorklistSummary(TODAY, QC_ID, Set.of(SEC1_ID));

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        verify(jdbc, times(2)).query(sqlCaptor.capture(), anySummaryMapper(), any(Object[].class));
        String itemsSql = sqlCaptor.getAllValues().get(0);
        assertTrue(itemsSql.contains("po.vendor_dc_tracker_id IS NULL"));
        assertTrue(itemsSql.contains("IN ('IN_PRODUCTION', 'IN_PRODUCTION_REWORK', 'IN_PRODUCTION_EXTRA_PROCESS')"));
        assertTrue(itemsSql.contains("COALESCE("));
        assertTrue(itemsSql.contains("'PASSED'"));
        assertTrue(itemsSql.contains("AS qc_route"));
        assertTrue(itemsSql.contains("AS qc_started_by_inactive"));
        assertTrue(itemsSql.contains("op.section_id IN (?)"));

        String sumSql = sqlCaptor.getAllValues().get(1);
        assertTrue(sumSql.contains("op.kind = 'VENDOR'"));
        assertTrue(sumSql.contains("AS inactive_claim_count"));
        assertTrue(sumSql.contains("qcu.active = FALSE"));
    }

    @SuppressWarnings("unchecked")
    private static RowMapper<QcWorklistResponse.QcWorklistItem> anyRowMapper() {
        return any(RowMapper.class);
    }

    @SuppressWarnings("unchecked")
    private static RowMapper<QcWorklistSummaryResponse.QcSummaryItem> anySummaryMapper() {
        return any(RowMapper.class);
    }
}
