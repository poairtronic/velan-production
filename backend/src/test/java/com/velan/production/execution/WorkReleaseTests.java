package com.velan.production.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.velan.production.execution.api.ReleaseWorkRequest;
import com.velan.production.execution.api.ReleaseWorkResponse;
import com.velan.production.execution.api.SaveOperatorGridRequest;
import com.velan.production.execution.internal.application.OperatorExecutionService;
import com.velan.production.execution.internal.application.WorkReleaseService;
import com.velan.production.execution.internal.domain.DailyPriorityEntry;
import com.velan.production.execution.internal.domain.DailyPriorityStatus;
import com.velan.production.execution.internal.domain.OperatorExecutionRepository;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.security.AuthenticatedUser;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

class WorkReleaseTests {

    private static final UUID ACTOR_ID = UUID.fromString("00000000-0000-0000-0000-000000000010");
    private static final UUID OP_ID = UUID.fromString("00000000-0000-0000-0000-000000000020");
    private static final UUID SC_ID = UUID.fromString("00000000-0000-0000-0000-000000000030");
    private static final UUID SC_PRODUCT_ID = UUID.fromString("00000000-0000-0000-0000-000000000040");
    private static final UUID STEP_ID = UUID.fromString("00000000-0000-0000-0000-000000000050");
    private static final UUID OP_MASTER_ID = UUID.fromString("00000000-0000-0000-0000-000000000060");
    private static final UUID ENTRY_ID = UUID.fromString("00000000-0000-0000-0000-000000000070");
    private static final UUID ASSIGNED_BY = UUID.fromString("00000000-0000-0000-0000-000000000080");

    private static final AuthenticatedUser RELEASER = new AuthenticatedUser(
            ACTOR_ID, "releaser", List.of("PM"), false);
    private static final AuthenticatedUser OPERATOR = new AuthenticatedUser(
            OP_ID, "op1", List.of("OPERATOR"), false);

    private static Map<String, Object> unreleasedRow() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", ENTRY_ID);
        m.put("sc_id", SC_ID);
        m.put("sc_product_id", SC_PRODUCT_ID);
        m.put("snapshot_step_id", STEP_ID);
        m.put("operation_id", OP_MASTER_ID);
        m.put("operator_id", OP_ID);
        m.put("pm_note", "note");
        m.put("created_by", ASSIGNED_BY);
        m.put("target_quantity", 3);
        m.put("status", "ACTIVE");
        m.put("is_released", Boolean.FALSE);
        return m;
    }

    @Test
    void release_rejects_past_date() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        AuditService audit = mock(AuditService.class);
        WorkReleaseService service = new WorkReleaseService(jdbc, audit);

        LocalDate yesterday = LocalDate.now(WorkReleaseService.IST_ZONE).minusDays(1);
        ReleaseWorkRequest req = new ReleaseWorkRequest(
                yesterday, List.of(new ReleaseWorkRequest.ReleaseLine(ENTRY_ID, 1)));

        assertThrows(ValidationException.class, () -> service.release(req, RELEASER));
    }

    @Test
    void release_full_releases_entry_in_place_at_end_and_audits() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        AuditService audit = mock(AuditService.class);
        WorkReleaseService service = new WorkReleaseService(jdbc, audit);

        UUID po1 = UUID.randomUUID();
        UUID po2 = UUID.randomUUID();
        UUID po3 = UUID.randomUUID();
        when(jdbc.queryForList(anyString(), any(MapSqlParameterSource.class)))
                .thenReturn(List.of(unreleasedRow()));
        when(jdbc.queryForList(anyString(), any(MapSqlParameterSource.class), eq(UUID.class)))
                .thenReturn(List.of(po1, po2, po3))
                .thenReturn(List.of());
        when(jdbc.queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Integer.class)))
                .thenReturn(4);
        when(jdbc.update(anyString(), any(MapSqlParameterSource.class))).thenReturn(1);

        LocalDate today = LocalDate.now(WorkReleaseService.IST_ZONE);
        ReleaseWorkResponse res = service.release(
                new ReleaseWorkRequest(today, List.of(new ReleaseWorkRequest.ReleaseLine(ENTRY_ID, 3))),
                RELEASER);

        assertEquals(3, res.totalReleasedPieces());
        assertEquals(1, res.entriesProcessed());
        assertEquals(ENTRY_ID, res.items().get(0).targetEntryId());
        assertFalse(res.items().get(0).partial());
        assertFalse(res.items().get(0).merged());
        assertEquals(0, res.items().get(0).remainingUnreleasedQuantity());
        verify(audit).record(any(AuditEvent.class));
    }

    @Test
    void release_partial_splits_entry_and_keeps_remaining_unreleased() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        AuditService audit = mock(AuditService.class);
        WorkReleaseService service = new WorkReleaseService(jdbc, audit);

        UUID po1 = UUID.randomUUID();
        UUID po2 = UUID.randomUUID();
        UUID po3 = UUID.randomUUID();
        when(jdbc.queryForList(anyString(), any(MapSqlParameterSource.class)))
                .thenReturn(List.of(unreleasedRow()));
        when(jdbc.queryForList(anyString(), any(MapSqlParameterSource.class), eq(UUID.class)))
                .thenReturn(List.of(po1, po2, po3))
                .thenReturn(List.of());
        when(jdbc.queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Integer.class)))
                .thenReturn(2);
        when(jdbc.update(anyString(), any(MapSqlParameterSource.class))).thenReturn(1);

        LocalDate today = LocalDate.now(WorkReleaseService.IST_ZONE);
        ReleaseWorkResponse res = service.release(
                new ReleaseWorkRequest(today, List.of(new ReleaseWorkRequest.ReleaseLine(ENTRY_ID, 2))),
                RELEASER);

        assertEquals(2, res.totalReleasedPieces());
        assertTrue(res.items().get(0).partial());
        assertFalse(res.items().get(0).merged());
        assertEquals(1, res.items().get(0).remainingUnreleasedQuantity());
        assertTrue(!ENTRY_ID.equals(res.items().get(0).targetEntryId()));
        verify(audit).record(any(AuditEvent.class));
    }

    @Test
    void pullBack_rejects_when_saved_or_draft_values_exist() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        AuditService audit = mock(AuditService.class);
        WorkReleaseService service = new WorkReleaseService(jdbc, audit);

        Map<String, Object> releasedRow = unreleasedRow();
        releasedRow.put("is_released", Boolean.TRUE);
        when(jdbc.queryForList(anyString(), any(MapSqlParameterSource.class)))
                .thenReturn(List.of(releasedRow));
        when(jdbc.queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Integer.class)))
                .thenReturn(0) // progressed count = 0
                .thenReturn(2); // operator_values count = 2 (saved/draft values exist)

        assertThrows(ConflictException.class, () -> service.pullBack(ENTRY_ID, RELEASER));
    }

    @Test
    void domain_record_preserves_released_state_on_reassign_or_split() {
        Instant now = Instant.parse("2027-01-02T05:00:00Z");
        DailyPriorityEntry released = new DailyPriorityEntry(
                ENTRY_ID, SC_ID, SC_PRODUCT_ID, STEP_ID, OP_MASTER_ID, OP_ID,
                LocalDate.of(2027, 1, 2), 1, 3, null, DailyPriorityStatus.ACTIVE,
                null, null, null, null, null,
                ASSIGNED_BY, ACTOR_ID, 1L, now, now,
                true, ACTOR_ID, now);

        assertTrue(released.isReleased());
        assertEquals(ACTOR_ID, released.releasedBy());
        assertEquals(now, released.releasedAt());
        assertEquals(ASSIGNED_BY, released.createdBy());

        DailyPriorityEntry unreleased = new DailyPriorityEntry(
                ENTRY_ID, SC_ID, SC_PRODUCT_ID, STEP_ID, OP_MASTER_ID, OP_ID,
                LocalDate.of(2027, 1, 2), 1, 3, null, DailyPriorityStatus.ACTIVE,
                null, null, null, null, null,
                ASSIGNED_BY, null, 0L, now, now,
                false, null, null);

        assertFalse(unreleased.isReleased());
    }

    @Test
    void operator_getGrid_and_saveGrid_blocked_for_unreleased_entry() {
        OperatorExecutionRepository repo = mock(OperatorExecutionRepository.class);
        OperatorExecutionService service = new OperatorExecutionService(
                repo,
                null,
                mock(AuditService.class),
                null,
                Clock.fixed(Instant.parse("2027-01-02T05:00:00Z"), ZoneOffset.UTC),
                mock(com.velan.production.order.api.StepTolerancesReadPort.class),
                null,
                null,
                null,
                null);

        OperatorExecutionRepository.DailyPriorityEntryLockRow unreleased =
                new OperatorExecutionRepository.DailyPriorityEntryLockRow(
                        ENTRY_ID, SC_ID, SC_PRODUCT_ID, STEP_ID, OP_MASTER_ID, OP_ID,
                        "ACTIVE", 2, "ACTIVE", "ISSUED", "IN_HOUSE", null,
                        LocalDate.now(WorkReleaseService.IST_ZONE), false);
        when(repo.findDailyPriorityEntry(ENTRY_ID)).thenReturn(Optional.of(unreleased));
        when(repo.lockDailyPriorityEntry(ENTRY_ID)).thenReturn(Optional.of(unreleased));

        BusinessRuleException gridEx = assertThrows(BusinessRuleException.class,
                () -> service.getGrid(ENTRY_ID, OPERATOR));
        assertTrue(gridEx.getMessage().toLowerCase().contains("not been released"));

        SaveOperatorGridRequest saveReq = new SaveOperatorGridRequest(
                ENTRY_ID,
                List.of(new SaveOperatorGridRequest.RowInput(UUID.randomUUID(), 0L, List.of())));
        BusinessRuleException saveEx = assertThrows(BusinessRuleException.class,
                () -> service.saveGrid(saveReq, OPERATOR));
        assertTrue(saveEx.getMessage().toLowerCase().contains("not been released"));
    }

    @Test
    void operator_getGrid_and_saveGrid_blocked_for_future_release_date() {
        OperatorExecutionRepository repo = mock(OperatorExecutionRepository.class);
        OperatorExecutionService service = new OperatorExecutionService(
                repo,
                null,
                mock(AuditService.class),
                null,
                Clock.fixed(Instant.parse("2027-01-02T05:00:00Z"), ZoneOffset.UTC),
                mock(com.velan.production.order.api.StepTolerancesReadPort.class),
                null,
                null,
                null,
                null);

        LocalDate tomorrow = LocalDate.now(WorkReleaseService.IST_ZONE).plusDays(1);
        OperatorExecutionRepository.DailyPriorityEntryLockRow futureEntry =
                new OperatorExecutionRepository.DailyPriorityEntryLockRow(
                        ENTRY_ID, SC_ID, SC_PRODUCT_ID, STEP_ID, OP_MASTER_ID, OP_ID,
                        "ACTIVE", 2, "ACTIVE", "ISSUED", "IN_HOUSE", null,
                        tomorrow, true);
        when(repo.findDailyPriorityEntry(ENTRY_ID)).thenReturn(Optional.of(futureEntry));
        when(repo.lockDailyPriorityEntry(ENTRY_ID)).thenReturn(Optional.of(futureEntry));

        BusinessRuleException gridEx = assertThrows(BusinessRuleException.class,
                () -> service.getGrid(ENTRY_ID, OPERATOR));
        assertTrue(gridEx.getMessage().contains(tomorrow.toString()));

        SaveOperatorGridRequest saveReq = new SaveOperatorGridRequest(
                ENTRY_ID,
                List.of(new SaveOperatorGridRequest.RowInput(UUID.randomUUID(), 0L, List.of())));
        BusinessRuleException saveEx = assertThrows(BusinessRuleException.class,
                () -> service.saveGrid(saveReq, OPERATOR));
        assertTrue(saveEx.getMessage().contains(tomorrow.toString()));
    }

    @Test
    void reassignContext_query_selects_and_groups_by_release_columns() {
        org.springframework.jdbc.core.JdbcTemplate jdbc = mock(org.springframework.jdbc.core.JdbcTemplate.class);
        org.springframework.beans.factory.ObjectProvider<org.springframework.jdbc.core.JdbcTemplate> provider =
                new org.springframework.beans.factory.ObjectProvider<>() {
                    @Override
                    public org.springframework.jdbc.core.JdbcTemplate getIfAvailable() {
                        return jdbc;
                    }

                    @Override
                    public org.springframework.jdbc.core.JdbcTemplate getObject() {
                        return jdbc;
                    }

                    @Override
                    public org.springframework.jdbc.core.JdbcTemplate getObject(Object... args) {
                        return jdbc;
                    }

                    @Override
                    public org.springframework.jdbc.core.JdbcTemplate getIfUnique() {
                        return jdbc;
                    }
                };
        org.mockito.ArgumentCaptor<String> sqlCaptor = org.mockito.ArgumentCaptor.forClass(String.class);
        when(jdbc.query(
                sqlCaptor.capture(),
                org.mockito.ArgumentMatchers.<org.springframework.jdbc.core.RowMapper<Object>>any(),
                eq(ENTRY_ID))).thenReturn(List.of());

        var repo = new com.velan.production.execution.internal.infrastructure.JdbcDailyPriorityRepository(provider);
        repo.findEntryReassignContext(ENTRY_ID);

        String sql = sqlCaptor.getValue();
        assertTrue(sql.contains("d.is_released"), "SELECT/GROUP BY must include d.is_released");
        assertTrue(sql.contains("d.released_by"), "SELECT/GROUP BY must include d.released_by");
        assertTrue(sql.contains("d.released_at"), "SELECT/GROUP BY must include d.released_at");
        assertTrue(sql.contains("o.is_released = d.is_released"), "other_active_operator_exists must match release state");
    }

    @Test
    void midnight_ist_boundary_uses_fixed_clock_for_release_and_operator_visibility() {
        // 2027-01-01T18:29:59Z == 2027-01-01T23:59:59+05:30 (still Jan 1 IST)
        Clock beforeMidnightIst = Clock.fixed(Instant.parse("2027-01-01T18:29:59Z"), ZoneOffset.UTC);
        // 2027-01-01T18:30:00Z == 2027-01-02T00:00:00+05:30 (now Jan 2 IST)
        Clock atMidnightIst = Clock.fixed(Instant.parse("2027-01-01T18:30:00Z"), ZoneOffset.UTC);

        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        AuditService audit = mock(AuditService.class);
        WorkReleaseService releaseAfterMidnight = new WorkReleaseService(jdbc, audit, atMidnightIst);

        // At 00:00:00 IST on Jan 2, releasing for Jan 1 must be rejected as past date
        assertThrows(ValidationException.class, () -> releaseAfterMidnight.release(
                new ReleaseWorkRequest(LocalDate.of(2027, 1, 1),
                        List.of(new ReleaseWorkRequest.ReleaseLine(ENTRY_ID, 1))),
                RELEASER));

        // At 23:59:59 IST on Jan 1, a job dated Jan 2 is still FUTURE -> blocked for operator
        OperatorExecutionRepository repo = mock(OperatorExecutionRepository.class);
        OperatorExecutionRepository.DailyPriorityEntryLockRow jan2Entry =
                new OperatorExecutionRepository.DailyPriorityEntryLockRow(
                        ENTRY_ID, SC_ID, SC_PRODUCT_ID, STEP_ID, OP_MASTER_ID, OP_ID,
                        "ACTIVE", 1, "ACTIVE", "ISSUED", "IN_HOUSE", null,
                        LocalDate.of(2027, 1, 2), true);
        when(repo.findDailyPriorityEntry(ENTRY_ID)).thenReturn(Optional.of(jan2Entry));

        OperatorExecutionService opBefore = new OperatorExecutionService(
                repo, null, mock(AuditService.class), null, beforeMidnightIst,
                mock(com.velan.production.order.api.StepTolerancesReadPort.class),
                null, null, null, null);
        BusinessRuleException ex = assertThrows(BusinessRuleException.class,
                () -> opBefore.getGrid(ENTRY_ID, OPERATOR));
        assertTrue(ex.getMessage().contains("2027-01-02"));

        // At 00:00:00 IST on Jan 2, the Jan 2 job is no longer future (passes validateActiveOwnEntry)
        OperatorExecutionService opAt = new OperatorExecutionService(
                repo, null, mock(AuditService.class), null, atMidnightIst,
                mock(com.velan.production.order.api.StepTolerancesReadPort.class),
                null, null, null, null);
        opAt.getGrid(ENTRY_ID, OPERATOR);
    }
}
