package com.velan.production.quality.internal.application;

import com.velan.production.execution.api.DailyPriorityEntryCompletionPort;
import com.velan.production.quality.api.ExceptionExecutionCommand;
import com.velan.production.quality.api.ExceptionExecutionResult;
import com.velan.production.quality.api.RejectAndRestartExecutedEvent;
import com.velan.production.quality.api.domain.ExecutionType;
import com.velan.production.quality.api.domain.QcExceptionStatus;
import com.velan.production.quality.internal.domain.ExceptionExecutionRepository;
import com.velan.production.quality.internal.infrastructure.JdbcExceptionExecutionRepository;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionService;
import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RejectAndRestartExecutionServiceTests {

    private static final UUID ACTOR_ID = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-09T10:00:00Z");

    @AfterEach
    void cleanupSync() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void happySinglePublishesEventAfterCommitAndAuditsAndCallsCompletionHook() {
        UUID exId = UUID.randomUUID();
        UUID pieceId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID prodId = UUID.randomUUID();
        UUID stepId = UUID.randomUUID();

        AuditService audit = Mockito.mock(AuditService.class);
        ApplicationEventPublisher publisher = Mockito.mock(ApplicationEventPublisher.class);
        DailyPriorityEntryCompletionPort completionPort = Mockito.mock(DailyPriorityEntryCompletionPort.class);

        SqlCountingHarness harness = new SqlCountingHarness(List.of(
                row(exId, scId, pieceId, prodId, stepId, "SC-1/Body/005", "DECIDED", "REJECT_AND_RESTART", "ACTIVE", "ON_HOLD_QC_FAILED", false, 0, 1L)
        ), Map.of(prodId, 5));

        RejectAndRestartExecutionService service = buildService(harness.repo(), true, audit, publisher, completionPort);

        TransactionSynchronizationManager.initSynchronization();
        ExceptionExecutionResult result = service.execute(
                cmd(exId, 1L), "key-single", actor());

        assertEquals(QcExceptionStatus.EXECUTED, result.status());
        assertEquals(ExecutionType.REJECT_AND_RESTART, result.executionType());
        assertNotNull(result.replacementPieceId());
        assertEquals(2L, result.version());
        assertTrue(harness.sqlStatements().size() <= 10, "Expected <= 10 SQL statements, got " + harness.sqlStatements().size());
        assertEquals(10, harness.sqlStatements().size());

        // Event must NOT be published before commit
        verify(publisher, never()).publishEvent(any(Object.class));
        verify(completionPort, times(1)).markDoneIfCompleted(prodId, stepId, ACTOR_ID, NOW);
        verify(audit, times(1)).record(any(AuditEvent.class));

        // Simulate commit
        for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
            sync.afterCommit();
        }
        ArgumentCaptor<RejectAndRestartExecutedEvent> eventCaptor = ArgumentCaptor.forClass(RejectAndRestartExecutedEvent.class);
        verify(publisher, times(1)).publishEvent(eventCaptor.capture());
        RejectAndRestartExecutedEvent ev = eventCaptor.getValue();
        assertEquals(exId, ev.exceptionId());
        assertEquals(pieceId, ev.pieceId());
        assertEquals(result.replacementPieceId(), ev.replacementPieceId());
        assertEquals(scId, ev.scId());
        assertEquals(prodId, ev.scProductId());
        assertEquals(stepId, ev.snapshotStepId());
        assertEquals(ACTOR_ID, ev.actor());
        assertEquals(NOW, ev.occurredAt());

        // No outbox_events or direct daily_priority_entries SQL
        for (String sql : harness.sqlStatements()) {
            assertFalse(sql.toLowerCase().contains("outbox_events"), "Phase 30 must not touch outbox_events");
            assertFalse(sql.toLowerCase().contains("daily_priority_entries"), "Repo must not touch daily_priority_entries");
        }
    }

    @Test
    void mixedBatchOf150KeepsConstant10SqlStatementsAndDeduplicatesCompletionHook() {
        UUID scId = UUID.randomUUID();
        UUID prod1 = UUID.randomUUID();
        UUID prod2 = UUID.randomUUID();
        UUID step1 = UUID.randomUUID();
        UUID step2 = UUID.randomUUID();

        List<Map<String, Object>> rows = new ArrayList<>(150);
        List<ExceptionExecutionCommand> commands = new ArrayList<>(150);
        for (int i = 0; i < 150; i++) {
            UUID exId = UUID.randomUUID();
            UUID pieceId = UUID.randomUUID();
            UUID prodId = (i % 2 == 0) ? prod1 : prod2;
            UUID stepId = (i % 2 == 0) ? step1 : step2;
            rows.add(row(exId, scId, pieceId, prodId, stepId, "SC-1/Prod/" + String.format("%03d", i + 1),
                    "DECIDED", "REJECT_AND_RESTART", "ACTIVE", "ON_HOLD_QC_FAILED", false, 0, 1L));
            commands.add(cmd(exId, 1L));
        }

        ApplicationEventPublisher publisher = Mockito.mock(ApplicationEventPublisher.class);
        DailyPriorityEntryCompletionPort completionPort = Mockito.mock(DailyPriorityEntryCompletionPort.class);
        SqlCountingHarness harness = new SqlCountingHarness(rows, Map.of(prod1, 100, prod2, 100));
        RejectAndRestartExecutionService service = buildService(
                harness.repo(), true, Mockito.mock(AuditService.class), publisher, completionPort);

        List<ExceptionExecutionResult> results = service.executeBulk(commands, "key-150", actor());
        assertEquals(150, results.size());
        assertEquals(10, harness.sqlStatements().size(), "SQL statement count must stay constant at 10 for 150 exceptions");
        verify(publisher, times(150)).publishEvent(any(RejectAndRestartExecutedEvent.class));
        verify(completionPort, times(1)).markDoneIfCompleted(prod1, step1, ACTOR_ID, NOW);
        verify(completionPort, times(1)).markDoneIfCompleted(prod2, step2, ACTOR_ID, NOW);
    }

    @Test
    void rejects151CommandsDuplicatesMissingPermissionAndWrongType() {
        RejectAndRestartExecutionService service = buildService(
                Mockito.mock(ExceptionExecutionRepository.class), true, Mockito.mock(AuditService.class), null, null);

        List<ExceptionExecutionCommand> tooMany = new ArrayList<>(151);
        for (int i = 0; i < 151; i++) {
            tooMany.add(cmd(UUID.randomUUID(), 1L));
        }
        assertThrows(ValidationException.class, () -> service.executeBulk(tooMany, "k-151", actor()));

        UUID dupId = UUID.randomUUID();
        assertThrows(ValidationException.class, () -> service.executeBulk(List.of(cmd(dupId, 1L), cmd(dupId, 1L)), "k-dup", actor()));

        ExceptionExecutionCommand wrongType = new ExceptionExecutionCommand(
                UUID.randomUUID(), ExecutionType.RETURN, UUID.randomUUID(), null, null, 1L);
        assertThrows(ValidationException.class, () -> service.executeBulk(List.of(wrongType), "k-type", actor()));

        RejectAndRestartExecutionService noPerm = buildService(
                Mockito.mock(ExceptionExecutionRepository.class), false, Mockito.mock(AuditService.class), null, null);
        assertThrows(AccessDeniedException.class, () -> noPerm.execute(cmd(UUID.randomUUID(), 1L), "k-perm", actor()));
    }

    @Test
    void rejectsInvalidStatesBeforeAnyWrite() {
        UUID exId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID pieceId = UUID.randomUUID();
        UUID prodId = UUID.randomUUID();
        UUID stepId = UUID.randomUUID();

        // Not DECIDED
        assertFailsWithNoWrites(row(exId, scId, pieceId, prodId, stepId, "SC-1/P/001", "OPEN", "REJECT_AND_RESTART", "ACTIVE", "ON_HOLD_QC_FAILED", false, 0, 1L),
                ConflictException.class, exId, prodId);
        // Wrong disposition
        assertFailsWithNoWrites(row(exId, scId, pieceId, prodId, stepId, "SC-1/P/001", "DECIDED", "RETURN", "ACTIVE", "ON_HOLD_QC_FAILED", false, 0, 1L),
                ConflictException.class, exId, prodId);
        // SC not ACTIVE
        assertFailsWithNoWrites(row(exId, scId, pieceId, prodId, stepId, "SC-1/P/001", "DECIDED", "REJECT_AND_RESTART", "CANCELLED", "ON_HOLD_QC_FAILED", false, 0, 1L),
                ConflictException.class, exId, prodId);
        // Piece not ON_HOLD_QC_FAILED
        assertFailsWithNoWrites(row(exId, scId, pieceId, prodId, stepId, "SC-1/P/001", "DECIDED", "REJECT_AND_RESTART", "ACTIVE", "IN_PRODUCTION", false, 0, 1L),
                ConflictException.class, exId, prodId);
        // Started operation present
        assertFailsWithNoWrites(row(exId, scId, pieceId, prodId, stepId, "SC-1/P/001", "DECIDED", "REJECT_AND_RESTART", "ACTIVE", "ON_HOLD_QC_FAILED", true, 0, 1L),
                ConflictException.class, exId, prodId);
        // Serial over 255 chars
        String longSerial = "S".repeat(253);
        assertFailsWithNoWrites(row(exId, scId, pieceId, prodId, stepId, longSerial, "DECIDED", "REJECT_AND_RESTART", "ACTIVE", "ON_HOLD_QC_FAILED", false, 0, 1L),
                BusinessRuleException.class, exId, prodId);
    }

    @Test
    void computesDepth1AndDepth2SerialLabelsOnSameBase() {
        UUID ex1 = UUID.randomUUID();
        UUID ex2 = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID prodId = UUID.randomUUID();
        UUID stepId = UUID.randomUUID();

        SqlCountingHarness harness1 = new SqlCountingHarness(List.of(
                row(ex1, scId, UUID.randomUUID(), prodId, stepId, "SC-10/Shaft/005", "DECIDED", "REJECT_AND_RESTART", "ACTIVE", "ON_HOLD_QC_FAILED", false, 0, 1L)
        ), Map.of(prodId, 5));
        RejectAndRestartExecutionService svc1 = buildService(harness1.repo(), true, Mockito.mock(AuditService.class), null, null);
        svc1.execute(cmd(ex1, 1L), "k-d1", actor());
        assertEquals("SC-10/Shaft/005-R1", harness1.capturedReplacementSerials().get(0));
        assertEquals(6, harness1.capturedReplacementSerialNos().get(0));

        SqlCountingHarness harness2 = new SqlCountingHarness(List.of(
                row(ex2, scId, UUID.randomUUID(), prodId, stepId, "SC-10/Shaft/005-R1", "DECIDED", "REJECT_AND_RESTART", "ACTIVE", "ON_HOLD_QC_FAILED", false, 1, 1L)
        ), Map.of(prodId, 6));
        RejectAndRestartExecutionService svc2 = buildService(harness2.repo(), true, Mockito.mock(AuditService.class), null, null);
        svc2.execute(cmd(ex2, 1L), "k-d2", actor());
        assertEquals("SC-10/Shaft/005-R2", harness2.capturedReplacementSerials().get(0));
        assertEquals(7, harness2.capturedReplacementSerialNos().get(0));
    }

    @Test
    void eventIsNotPublishedWhenTransactionRollsBack() {
        UUID exId = UUID.randomUUID();
        UUID prodId = UUID.randomUUID();
        ApplicationEventPublisher publisher = Mockito.mock(ApplicationEventPublisher.class);
        SqlCountingHarness harness = new SqlCountingHarness(List.of(
                row(exId, UUID.randomUUID(), UUID.randomUUID(), prodId, UUID.randomUUID(), "SC-1/P/001", "OPEN", "REJECT_AND_RESTART", "ACTIVE", "ON_HOLD_QC_FAILED", false, 0, 1L)
        ), Map.of(prodId, 1));
        RejectAndRestartExecutionService service = buildService(harness.repo(), true, Mockito.mock(AuditService.class), publisher, null);

        TransactionSynchronizationManager.initSynchronization();
        assertThrows(ConflictException.class, () -> service.execute(cmd(exId, 1L), "k-rb", actor()));
        verify(publisher, never()).publishEvent(any(Object.class));
    }

    private static void assertFailsWithNoWrites(
            Map<String, Object> row,
            Class<? extends RuntimeException> expectedEx,
            UUID exId,
            UUID prodId) {
        SqlCountingHarness harness = new SqlCountingHarness(List.of(row), Map.of(prodId, 1));
        RejectAndRestartExecutionService service = buildService(
                harness.repo(), true, Mockito.mock(AuditService.class), null, null);
        assertThrows(expectedEx, () -> service.execute(cmd(exId, 1L), "k-fail", actor()));
        assertEquals(0, harness.writeCount(), "No write SQL must execute when validation fails");
    }

    private static ExceptionExecutionCommand cmd(UUID exId, Long version) {
        return new ExceptionExecutionCommand(exId, ExecutionType.REJECT_AND_RESTART, null, null, null, version);
    }

    private static AuthenticatedUser actor() {
        return new AuthenticatedUser(ACTOR_ID, "pm", List.of("PM"), false);
    }

    private static Map<String, Object> row(
            UUID exId,
            UUID scId,
            UUID pieceId,
            UUID prodId,
            UUID stepId,
            String serialNumber,
            String exStatus,
            String disposition,
            String scStatus,
            String pieceStatus,
            boolean hasStartedOp,
            int parentDepth,
            long version) {
        Map<String, Object> m = new HashMap<>();
        m.put("ex_id", exId);
        m.put("sc_id", scId);
        m.put("piece_id", pieceId);
        m.put("sc_product_id", prodId);
        m.put("snapshot_step_id", stepId);
        m.put("serial_number", serialNumber);
        m.put("ex_status", exStatus);
        m.put("disposition", disposition);
        m.put("sc_status", scStatus);
        m.put("piece_status", pieceStatus);
        m.put("has_started_op", hasStartedOp);
        m.put("parent_depth", parentDepth);
        m.put("version", version);
        return m;
    }

    private static RejectAndRestartExecutionService buildService(
            ExceptionExecutionRepository repo,
            boolean hasPerm,
            AuditService audit,
            ApplicationEventPublisher publisher,
            DailyPriorityEntryCompletionPort completionPort) {
        PermissionService perm = Mockito.mock(PermissionService.class);
        when(perm.has(anyString())).thenReturn(hasPerm);
        return new RejectAndRestartExecutionService(
                repo, perm, null, audit, publisher, completionPort, null, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    /**
     * Offline JdbcTemplate harness that counts every SQL statement and captures inserted serials.
     */
    private static final class SqlCountingHarness {
        private final List<String> sqlStatements = new ArrayList<>();
        private final List<String> capturedSerials = new ArrayList<>();
        private final List<Integer> capturedSerialNos = new ArrayList<>();
        private final AtomicInteger writeCount = new AtomicInteger();
        private final JdbcExceptionExecutionRepository repo;

        @SuppressWarnings("unchecked")
        SqlCountingHarness(List<Map<String, Object>> lockedRows, Map<UUID, Integer> maxSerials) {
            JdbcTemplate jdbc = Mockito.mock(JdbcTemplate.class);
            Connection conn = Mockito.mock(Connection.class);
            PreparedStatement ps = Mockito.mock(PreparedStatement.class);

            doAnswer(inv -> {
                String sql = inv.getArgument(0);
                sqlStatements.add(sql);
                RowCallbackHandler rch = inv.getArgument(1);
                for (Map.Entry<UUID, Integer> e : maxSerials.entrySet()) {
                    var rs = Mockito.mock(java.sql.ResultSet.class);
                    when(rs.getObject("sc_product_id", UUID.class)).thenReturn(e.getKey());
                    when(rs.getInt("max_serial_no")).thenReturn(e.getValue());
                    rch.processRow(rs);
                }
                return null;
            }).when(jdbc).query(anyString(), any(RowCallbackHandler.class), any(Object[].class));

            when(jdbc.queryForList(anyString(), Mockito.eq(UUID.class), any(Object[].class))).thenAnswer(inv -> {
                String sql = inv.getArgument(0);
                sqlStatements.add(sql);
                if (sql.contains("FROM sc_products")) {
                    return List.copyOf(maxSerials.keySet());
                }
                return List.of();
            });

            when(jdbc.queryForList(anyString(), any(Object[].class))).thenAnswer(inv -> {
                sqlStatements.add(inv.getArgument(0));
                return lockedRows;
            });

            when(jdbc.update(anyString(), any(Object[].class))).thenAnswer(inv -> {
                String sql = inv.getArgument(0);
                sqlStatements.add(sql);
                writeCount.incrementAndGet();
                if (sql.startsWith("INSERT INTO pieces ")) {
                    Object[] allArgs = inv.getArguments();
                    for (int i = 1; i < allArgs.length; i += 7) {
                        capturedSerialNos.add((Integer) allArgs[i + 3]);
                        capturedSerials.add((String) allArgs[i + 4]);
                    }
                }
                return lockedRows.size();
            });

            when(jdbc.update(any(PreparedStatementCreator.class))).thenAnswer(inv -> {
                PreparedStatementCreator psc = inv.getArgument(0);
                Mockito.reset(conn, ps);
                when(conn.prepareStatement(anyString())).thenAnswer(psInv -> {
                    sqlStatements.add(psInv.getArgument(0));
                    return ps;
                });
                when(conn.createArrayOf(anyString(), any(Object[].class))).thenReturn(Mockito.mock(Array.class));
                psc.createPreparedStatement(conn);
                writeCount.incrementAndGet();
                return lockedRows.size();
            });

            ObjectProvider<JdbcTemplate> provider = Mockito.mock(ObjectProvider.class);
            when(provider.getIfAvailable()).thenReturn(jdbc);
            this.repo = new JdbcExceptionExecutionRepository(provider);
        }

        JdbcExceptionExecutionRepository repo() {
            return repo;
        }

        List<String> sqlStatements() {
            return sqlStatements;
        }

        List<String> capturedReplacementSerials() {
            return capturedSerials;
        }

        List<Integer> capturedReplacementSerialNos() {
            return capturedSerialNos;
        }

        int writeCount() {
            return writeCount.get();
        }
    }
}
