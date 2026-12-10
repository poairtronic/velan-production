package com.velan.production.quality.internal.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.velan.production.quality.api.ReleaseReplacementCommand;
import com.velan.production.quality.api.ReleaseReplacementResult;
import com.velan.production.quality.internal.application.ReplacementReleaseService;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionService;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.ResultSet;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.RowMapper;
import tools.jackson.databind.json.JsonMapper;

class JdbcReplacementReleaseRepositoryTests {

    private static final Instant NOW = Instant.parse("2026-12-10T11:30:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final AuthenticatedUser PM = new AuthenticatedUser(
            UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"),
            "pm@velan.test",
            List.of("PM"),
            false);

    @SuppressWarnings("unchecked")
    private static JdbcReplacementReleaseRepository repoWithJdbc(JdbcTemplate jdbc) {
        ObjectProvider<JdbcTemplate> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(jdbc);
        return new JdbcReplacementReleaseRepository(provider);
    }

    private static Object lockedRow(
            JdbcReplacementReleaseRepository repo,
            UUID pieceId, UUID scId, String serial, String status, boolean isReplacement, long ver, String scStatus)
            throws Exception {
        var ctor = Class.forName(JdbcReplacementReleaseRepository.class.getName() + "$LockedPieceRow")
                .getDeclaredConstructor(UUID.class, UUID.class, String.class, String.class, boolean.class, long.class, String.class);
        ctor.setAccessible(true);
        return ctor.newInstance(pieceId, scId, serial, status, isReplacement, ver, scStatus);
    }

    @Test
    @SuppressWarnings("unchecked")
    void releaseOnePieceTransitionsToInProductionReadiesFirstOpAndWritesEventAndAudit() throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        UUID pieceId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID opId = UUID.randomUUID();
        JdbcReplacementReleaseRepository repo = repoWithJdbc(jdbc);

        when(jdbc.query(any(PreparedStatementCreator.class), any(RowMapper.class)))
                .thenReturn(List.of(lockedRow(repo, pieceId, scId, "SC-1-P001-R1", "AWAITING_REPLACEMENT_RELEASE", true, 0L, "ACTIVE")));
        doAnswer(inv -> {
            RowCallbackHandler rch = inv.getArgument(1);
            ResultSet rs = mock(ResultSet.class);
            when(rs.getObject("piece_id", UUID.class)).thenReturn(pieceId);
            when(rs.getObject("piece_operation_id", UUID.class)).thenReturn(opId);
            rch.processRow(rs);
            return null;
        }).when(jdbc).query(any(PreparedStatementCreator.class), any(RowCallbackHandler.class));
        when(jdbc.update(any(PreparedStatementCreator.class))).thenReturn(1, 1);

        AuditService audit = mock(AuditService.class);
        PermissionService perms = mock(PermissionService.class);
        when(perms.has(ReplacementReleaseService.PERMISSION_REPLACEMENT_PIECE_RELEASE)).thenReturn(true);
        ReplacementReleaseService service = new ReplacementReleaseService(
                repo, perms, null, audit, JsonMapper.builder().build(), FIXED_CLOCK);

        List<ReleaseReplacementResult> res = service.releaseBulk(
                new ReleaseReplacementCommand(List.of(pieceId), "Urgent"), "k1", PM);

        assertEquals(1, res.size());
        assertEquals(pieceId, res.get(0).pieceId());
        assertEquals(opId, res.get(0).readiedPieceOperationId());
        assertEquals(1L, res.get(0).version());
        verify(audit, times(1)).record(any());
        verify(jdbc, times(2)).update(any(PreparedStatementCreator.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void release150PiecesUsesSameConstant4SqlCountAsOne() throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        JdbcReplacementReleaseRepository repo = repoWithJdbc(jdbc);
        UUID scId = UUID.randomUUID();
        List<UUID> ids = IntStream.range(0, 150).mapToObj(i -> UUID.randomUUID()).toList();
        List<Object> rows = new java.util.ArrayList<>(150);
        for (int i = 0; i < 150; i++) {
            rows.add(lockedRow(repo, ids.get(i), scId, "SC-1-P" + i + "-R1", "AWAITING_REPLACEMENT_RELEASE", true, 0L, "ACTIVE"));
        }

        when(jdbc.query(any(PreparedStatementCreator.class), any(RowMapper.class))).thenReturn(rows);
        doAnswer(inv -> {
            RowCallbackHandler rch = inv.getArgument(1);
            for (UUID pid : ids) {
                ResultSet rs = mock(ResultSet.class);
                when(rs.getObject("piece_id", UUID.class)).thenReturn(pid);
                when(rs.getObject("piece_operation_id", UUID.class)).thenReturn(UUID.randomUUID());
                rch.processRow(rs);
            }
            return null;
        }).when(jdbc).query(any(PreparedStatementCreator.class), any(RowCallbackHandler.class));
        when(jdbc.update(any(PreparedStatementCreator.class))).thenReturn(150, 150);

        List<ReleaseReplacementResult> res = repo.releaseBulk(
                new ReleaseReplacementCommand(ids, null), PM.userId(), NOW);

        assertEquals(150, res.size());
        // SQL 1 (lock) + SQL 2 (update pieces) + SQL 3 (ready first op) + SQL 4 (insert piece_events) = 4 SQL
        verify(jdbc, times(1)).query(any(PreparedStatementCreator.class), any(RowMapper.class));
        verify(jdbc, times(1)).query(any(PreparedStatementCreator.class), any(RowCallbackHandler.class));
        verify(jdbc, times(2)).update(any(PreparedStatementCreator.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void nonReplacementPieceThrows409AndWritesNothing() throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        JdbcReplacementReleaseRepository repo = repoWithJdbc(jdbc);
        UUID pieceId = UUID.randomUUID();
        when(jdbc.query(any(PreparedStatementCreator.class), any(RowMapper.class)))
                .thenReturn(List.of(lockedRow(repo, pieceId, UUID.randomUUID(), "SC-1-P001", "AWAITING_REPLACEMENT_RELEASE", false, 0L, "ACTIVE")));

        assertThrows(ConflictException.class,
                () -> repo.releaseBulk(new ReleaseReplacementCommand(List.of(pieceId), null), PM.userId(), NOW));
        verify(jdbc, never()).update(any(PreparedStatementCreator.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void alreadyReleasedPieceThrows409AndWritesNothing() throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        JdbcReplacementReleaseRepository repo = repoWithJdbc(jdbc);
        UUID pieceId = UUID.randomUUID();
        when(jdbc.query(any(PreparedStatementCreator.class), any(RowMapper.class)))
                .thenReturn(List.of(lockedRow(repo, pieceId, UUID.randomUUID(), "SC-1-P001-R1", "IN_PRODUCTION", true, 1L, "ACTIVE")));

        assertThrows(ConflictException.class,
                () -> repo.releaseBulk(new ReleaseReplacementCommand(List.of(pieceId), null), PM.userId(), NOW));
        verify(jdbc, never()).update(any(PreparedStatementCreator.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void scDraftIntakeThrows422AndWritesNothing() throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        JdbcReplacementReleaseRepository repo = repoWithJdbc(jdbc);
        UUID pieceId = UUID.randomUUID();
        when(jdbc.query(any(PreparedStatementCreator.class), any(RowMapper.class)))
                .thenReturn(List.of(lockedRow(repo, pieceId, UUID.randomUUID(), "SC-1-P001-R1", "AWAITING_REPLACEMENT_RELEASE", true, 0L, "DRAFT_INTAKE")));

        assertThrows(BusinessRuleException.class,
                () -> repo.releaseBulk(new ReleaseReplacementCommand(List.of(pieceId), null), PM.userId(), NOW));
        verify(jdbc, never()).update(any(PreparedStatementCreator.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void scArchivedThrows422AndWritesNothing() throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        JdbcReplacementReleaseRepository repo = repoWithJdbc(jdbc);
        UUID pieceId = UUID.randomUUID();
        when(jdbc.query(any(PreparedStatementCreator.class), any(RowMapper.class)))
                .thenReturn(List.of(lockedRow(repo, pieceId, UUID.randomUUID(), "SC-1-P001-R1", "AWAITING_REPLACEMENT_RELEASE", true, 0L, "ARCHIVED")));

        assertThrows(BusinessRuleException.class,
                () -> repo.releaseBulk(new ReleaseReplacementCommand(List.of(pieceId), null), PM.userId(), NOW));
        verify(jdbc, never()).update(any(PreparedStatementCreator.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void scCancelledThrows422AndWritesNothing() throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        JdbcReplacementReleaseRepository repo = repoWithJdbc(jdbc);
        UUID pieceId = UUID.randomUUID();
        when(jdbc.query(any(PreparedStatementCreator.class), any(RowMapper.class)))
                .thenReturn(List.of(lockedRow(repo, pieceId, UUID.randomUUID(), "SC-1-P001-R1", "AWAITING_REPLACEMENT_RELEASE", true, 0L, "CANCELLED")));

        assertThrows(BusinessRuleException.class,
                () -> repo.releaseBulk(new ReleaseReplacementCommand(List.of(pieceId), null), PM.userId(), NOW));
        verify(jdbc, never()).update(any(PreparedStatementCreator.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void mixedValidAndInvalidThrowsAllOrNothingAndWritesNothing() throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        JdbcReplacementReleaseRepository repo = repoWithJdbc(jdbc);
        UUID validId = UUID.randomUUID();
        UUID badId = UUID.randomUUID();
        when(jdbc.query(any(PreparedStatementCreator.class), any(RowMapper.class))).thenReturn(List.of(
                lockedRow(repo, validId, UUID.randomUUID(), "SC-1-P001-R1", "AWAITING_REPLACEMENT_RELEASE", true, 0L, "ACTIVE"),
                lockedRow(repo, badId, UUID.randomUUID(), "SC-1-P002-R1", "IN_PRODUCTION", true, 1L, "ACTIVE")));

        assertThrows(ConflictException.class,
                () -> repo.releaseBulk(new ReleaseReplacementCommand(List.of(validId, badId), null), PM.userId(), NOW));
        verify(jdbc, never()).update(any(PreparedStatementCreator.class));
    }

    @Test
    void selectedFirstOpMatchesReadyFirstPendingOperationsSelectionAndLeavesSiblingsUntouched() throws Exception {
        String src = Files.readString(Path.of(
                "src/main/java/com/velan/production/quality/internal/infrastructure/JdbcReplacementReleaseRepository.java"));
        assertTrue(src.contains("s.node_type IN ('OPERATION', 'QC')"));
        assertTrue(src.contains("s.is_extra_process = FALSE"));
        assertTrue(src.contains("AND f.attempt_no = 1"));
        assertTrue(src.contains("ORDER BY po.piece_id ASC, s.step_order ASC, po.attempt_no DESC"));
        assertTrue(src.contains("WHERE id = ANY(?)"));
        assertTrue(src.contains("WHERE po.piece_id = ANY(?)"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void readiedCountMismatchThrowsConflictAndRollsBackBeforePieceEvents() throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        JdbcReplacementReleaseRepository repo = repoWithJdbc(jdbc);
        UUID piece1 = UUID.randomUUID();
        UUID piece2 = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        when(jdbc.query(any(PreparedStatementCreator.class), any(RowMapper.class))).thenReturn(List.of(
                lockedRow(repo, piece1, scId, "SC-1-P001-R1", "AWAITING_REPLACEMENT_RELEASE", true, 0L, "ACTIVE"),
                lockedRow(repo, piece2, scId, "SC-1-P002-R1", "AWAITING_REPLACEMENT_RELEASE", true, 0L, "ACTIVE")));
        doAnswer(inv -> {
            RowCallbackHandler rch = inv.getArgument(1);
            ResultSet rs = mock(ResultSet.class);
            when(rs.getObject("piece_id", UUID.class)).thenReturn(piece1);
            when(rs.getObject("piece_operation_id", UUID.class)).thenReturn(UUID.randomUUID());
            rch.processRow(rs);
            return null;
        }).when(jdbc).query(any(PreparedStatementCreator.class), any(RowCallbackHandler.class));
        when(jdbc.update(any(PreparedStatementCreator.class))).thenReturn(2);

        assertThrows(ConflictException.class,
                () -> repo.releaseBulk(new ReleaseReplacementCommand(List.of(piece1, piece2), null), PM.userId(), NOW));
        // Only SQL 2 (UPDATE pieces) ran; SQL 4 (INSERT piece_events) never ran
        verify(jdbc, times(1)).update(any(PreparedStatementCreator.class));
    }
}
