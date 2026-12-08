package com.velan.production.execution;

import com.velan.production.execution.api.OperatorWorklistResponse;
import com.velan.production.execution.api.PmBoardPiecesResponse;
import com.velan.production.execution.api.PmSectionBoardResponse;
import com.velan.production.execution.api.QcWorklistResponse;
import com.velan.production.execution.internal.application.WorklistRepository;
import com.velan.production.execution.internal.application.WorklistService;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.SectionScope;
import com.velan.production.shared.security.SectionScopeResolver;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WorklistServiceTests {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 8);
    private static final UUID PM_ID = UUID.randomUUID();
    private static final UUID OP1_ID = UUID.randomUUID();
    private static final UUID OP2_ID = UUID.randomUUID();
    private static final UUID QC_ID = UUID.randomUUID();
    private static final UUID SEC1_ID = UUID.randomUUID();

    private static final AuthenticatedUser PM_USER = new AuthenticatedUser(PM_ID, "pm", List.of("PM"), false);
    private static final AuthenticatedUser OP1_USER = new AuthenticatedUser(OP1_ID, "op1", List.of("OPERATOR"), false);
    private static final AuthenticatedUser QC_USER = new AuthenticatedUser(QC_ID, "qc", List.of("QC"), false);

    @Test
    void operator_sees_only_own_worklist_and_pm_can_specify_operatorId() {
        WorklistRepository repo = mock(WorklistRepository.class);
        SectionScopeResolver scopeResolver = mock(SectionScopeResolver.class);
        WorklistService service = new WorklistService(repo, scopeResolver);

        assertThrows(AccessDeniedException.class, () ->
                service.operatorWorklist(TODAY, OP2_ID, null, null, OP1_USER, false));
        assertThrows(ValidationException.class, () ->
                service.operatorWorklist(TODAY, null, null, null, PM_USER, true));

        var summary = new OperatorWorklistResponse.EntrySummary(
                UUID.randomUUID(), 1, UUID.randomUUID(), "SC-1", UUID.randomUUID(), "Flange",
                UUID.randomUUID(), 1, UUID.randomUUID(), "OP-10", "Turning", 5, "Urgent", 2, 1);
        var item1 = new OperatorWorklistResponse.PieceOperationItem(
                UUID.randomUUID(), UUID.randomUUID(), "SC-1/Flange/001", 1, "IN_PRODUCTION", "READY",
                summary.scId(), "SC-1", summary.scProductId(), "Flange", summary.snapshotStepId(), 1,
                summary.operationId(), "OP-10", "Turning", summary.entryId(), 1, 0L);
        var item2 = new OperatorWorklistResponse.PieceOperationItem(
                UUID.randomUUID(), UUID.randomUUID(), "SC-1/Flange/002", 2, "IN_PRODUCTION", "OPENED",
                summary.scId(), "SC-1", summary.scProductId(), "Flange", summary.snapshotStepId(), 1,
                summary.operationId(), "OP-10", "Turning", summary.entryId(), 1, 0L);

        when(repo.findOperatorEntrySummaries(TODAY, OP1_ID)).thenReturn(List.of(summary));
        when(repo.countOperatorWorklistItems(TODAY, OP1_ID)).thenReturn(2L);
        when(repo.findOperatorWorklistItems(TODAY, OP1_ID, 100, 0)).thenReturn(List.of(item1, item2));

        OperatorWorklistResponse opRes = service.operatorWorklist(TODAY, null, null, null, OP1_USER, false);
        assertEquals(OP1_ID, opRes.operatorId());
        assertEquals(100, opRes.size());
        assertEquals(2, opRes.items().size());
        assertEquals(1, opRes.items().get(0).serialNo());
        assertEquals(2, opRes.items().get(1).serialNo());

        OperatorWorklistResponse pmRes = service.operatorWorklist(TODAY, OP1_ID, 0, 50, PM_USER, true);
        assertEquals(OP1_ID, pmRes.operatorId());
    }

    @Test
    void operator_worklist_excludes_when_no_active_entries_exist() {
        WorklistRepository repo = mock(WorklistRepository.class);
        SectionScopeResolver scopeResolver = mock(SectionScopeResolver.class);
        WorklistService service = new WorklistService(repo, scopeResolver);

        when(repo.findOperatorEntrySummaries(TODAY, OP1_ID)).thenReturn(List.of());
        OperatorWorklistResponse res = service.operatorWorklist(TODAY, null, null, null, OP1_USER, false);
        assertEquals(0L, res.totalElements());
        assertEquals(0, res.items().size());
        verify(repo, never()).countOperatorWorklistItems(any(), any());
    }

    @Test
    void qc_worklist_respects_user_sections_fail_closed_and_all_sections_for_pm() {
        WorklistRepository repo = mock(WorklistRepository.class);
        SectionScopeResolver scopeResolver = mock(SectionScopeResolver.class);
        WorklistService service = new WorklistService(repo, scopeResolver);

        // Fail-closed: 0 user_sections -> returns empty without querying DB
        when(scopeResolver.resolve(QC_ID, QC_USER.roles())).thenReturn(SectionScope.none());
        QcWorklistResponse emptyQc = service.qcWorklist(TODAY, null, null, QC_USER);
        assertEquals(0L, emptyQc.totalElements());
        verify(repo, never()).countQcWorklistItems(any(), any());

        // Restricted to SEC1_ID
        when(scopeResolver.resolve(QC_ID, QC_USER.roles())).thenReturn(SectionScope.restricted(Set.of(SEC1_ID)));
        var qcItem = new QcWorklistResponse.QcWorklistItem(
                UUID.randomUUID(), UUID.randomUUID(), "SC-1/Flange/001", 1, "IN_PRODUCTION", "QC_PENDING",
                UUID.randomUUID(), "SC-1", Instant.now(), UUID.randomUUID(), "Flange", UUID.randomUUID(), 1,
                UUID.randomUUID(), "OP-10", "Turning", SEC1_ID, "SEC1", 0L);
        when(repo.countQcWorklistItems(TODAY, Set.of(SEC1_ID))).thenReturn(1L);
        when(repo.findQcWorklistItems(TODAY, Set.of(SEC1_ID), 100, 0)).thenReturn(List.of(qcItem));

        QcWorklistResponse qcRes = service.qcWorklist(TODAY, null, null, QC_USER);
        assertEquals(1L, qcRes.totalElements());
        assertEquals(SEC1_ID, qcRes.items().getFirst().sectionId());

        // PM sees all sections (null restrictedSections)
        when(scopeResolver.resolve(PM_ID, PM_USER.roles())).thenReturn(SectionScope.all());
        when(repo.countQcWorklistItems(isNull(), isNull())).thenReturn(1L);
        when(repo.findQcWorklistItems(isNull(), isNull(), eq(100), eq(0))).thenReturn(List.of(qcItem));
        QcWorklistResponse pmRes = service.qcWorklist(null, null, null, PM_USER);
        assertEquals(1L, pmRes.totalElements());
    }

    @Test
    void board_exposes_unassigned_and_assigneeInactive_and_blocks_operator() {
        WorklistRepository repo = mock(WorklistRepository.class);
        SectionScopeResolver scopeResolver = mock(SectionScopeResolver.class);
        WorklistService service = new WorklistService(repo, scopeResolver);

        assertThrows(AccessDeniedException.class, () -> service.sectionBoard(TODAY, null, OP1_USER, false));
        assertThrows(AccessDeniedException.class, () -> service.boardPieces(TODAY, null, null, null, null, null, OP1_USER, false));

        var stepSummary = new PmSectionBoardResponse.BoardStepSummary(
                SEC1_ID, "SEC1", "Turning", UUID.randomUUID(), "SC-1", UUID.randomUUID(), "Flange",
                UUID.randomUUID(), 1, UUID.randomUUID(), "OP-10", "Turning",
                1, 1, 4, 1, 0, 0, 3, 1);
        when(repo.findBoardStepSummaries(TODAY, SEC1_ID)).thenReturn(List.of(stepSummary));

        PmSectionBoardResponse board = service.sectionBoard(TODAY, SEC1_ID, PM_USER, true);
        assertEquals(1, board.items().size());
        assertEquals(3L, board.items().getFirst().unassignedReadyPieceCount());
        assertEquals(1L, board.items().getFirst().assigneeInactiveCount());

        when(repo.countBoardPieces(TODAY, SEC1_ID, null, "READY")).thenReturn(1L);
        when(repo.findBoardPieces(TODAY, SEC1_ID, null, "READY", 100, 0)).thenReturn(List.of());
        PmBoardPiecesResponse pieces = service.boardPieces(TODAY, SEC1_ID, null, "ready", null, null, PM_USER, true);
        assertEquals("READY", pieces.status());
    }

    @Test
    void paging_and_status_bounds_are_validated() {
        WorklistRepository repo = mock(WorklistRepository.class);
        SectionScopeResolver scopeResolver = mock(SectionScopeResolver.class);
        WorklistService service = new WorklistService(repo, scopeResolver);

        assertThrows(ValidationException.class, () ->
                service.operatorWorklist(TODAY, OP1_ID, -1, 100, PM_USER, true));
        assertThrows(ValidationException.class, () ->
                service.operatorWorklist(TODAY, OP1_ID, 0, 301, PM_USER, true));
        assertThrows(ValidationException.class, () ->
                service.qcWorklist(TODAY, 0, 0, QC_USER));
        assertThrows(ValidationException.class, () ->
                service.boardPieces(TODAY, null, null, "BOGUS_STATUS", 0, 100, PM_USER, true));
    }
}
