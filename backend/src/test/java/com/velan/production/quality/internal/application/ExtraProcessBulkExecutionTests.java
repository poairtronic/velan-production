package com.velan.production.quality.internal.application;

import com.velan.production.quality.api.DynamicLimitInput;
import com.velan.production.quality.api.ExceptionExecutionCommand;
import com.velan.production.quality.api.ExceptionExecutionResult;
import com.velan.production.quality.api.domain.ExecutionType;
import com.velan.production.quality.api.domain.QcExceptionStatus;
import com.velan.production.quality.internal.domain.ExceptionExecutionRepository;
import com.velan.production.quality.internal.domain.QcExceptionRepository;
import com.velan.production.quality.internal.infrastructure.JdbcExceptionExecutionRepository;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.idempotency.IdempotencyService;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionService;
import java.math.BigDecimal;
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
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.security.access.AccessDeniedException;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExtraProcessBulkExecutionTests {

    private static final UUID ACTOR_ID = UUID.randomUUID();
    private static final UUID OP_ID = UUID.randomUUID();
    private static final UUID DYN_PARAM_ID = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-09T12:00:00Z");

    @Test
    void bulk1And150UseConstant10SqlStatementsAndSingleAuditRow() {
        UUID scId = UUID.randomUUID();
        UUID prodId = UUID.randomUUID();

        // 1 exception
        UUID ex1 = UUID.randomUUID();
        SqlHarness h1 = new SqlHarness(
                List.of(exRow(ex1, scId, prodId, UUID.randomUUID(), "DECIDED", "EXTRA_PROCESS", "ON_HOLD_QC_FAILED", 1L)),
                List.of(paramRow()));
        AuditService audit1 = Mockito.mock(AuditService.class);
        ExtraProcessExecutionService svc1 = buildService(h1.repo(), true, null, audit1, "IN_HOUSE", true);

        List<ExceptionExecutionResult> res1 = svc1.executeBulk(List.of(cmd(ex1, 1L)), "k-1", actor());
        assertEquals(1, res1.size());
        assertEquals(QcExceptionStatus.EXECUTED, res1.get(0).status());
        assertEquals(11, h1.sqlCount(), "1-exception bulk EXTRA_PROCESS must be <= 12 SQL (expected 11)");
        verify(audit1, times(1)).record(any(AuditEvent.class));

        // 150 exceptions
        List<Map<String, Object>> rows150 = new ArrayList<>(150);
        List<ExceptionExecutionCommand> cmds150 = new ArrayList<>(150);
        for (int i = 0; i < 150; i++) {
            UUID exId = UUID.randomUUID();
            rows150.add(exRow(exId, scId, prodId, UUID.randomUUID(), "DECIDED", "EXTRA_PROCESS", "ON_HOLD_QC_FAILED", 1L));
            cmds150.add(cmd(exId, 1L));
        }
        SqlHarness h150 = new SqlHarness(rows150, List.of(paramRow()));
        AuditService audit150 = Mockito.mock(AuditService.class);
        ExtraProcessExecutionService svc150 = buildService(h150.repo(), true, null, audit150, "QC", true);

        List<ExceptionExecutionResult> res150 = svc150.executeBulk(cmds150, "k-150", actor());
        assertEquals(150, res150.size());
        assertEquals(11, h150.sqlCount(), "150-exception bulk EXTRA_PROCESS must stay constant at 11 SQL (<= 12)");
        verify(audit150, times(1)).record(any(AuditEvent.class));
    }

    @Test
    void idempotencyReplayReturnsStoredResultWithoutReexecutingRepository() throws Exception {
        UUID exId = UUID.randomUUID();
        ExceptionExecutionRepository repo = Mockito.mock(ExceptionExecutionRepository.class);
        IdempotencyService idem = Mockito.mock(IdempotencyService.class);
        List<ExceptionExecutionResult> stored = List.of(new ExceptionExecutionResult(
                exId, UUID.randomUUID(), ExecutionType.EXTRA_PROCESS, QcExceptionStatus.EXECUTED,
                null, UUID.randomUUID(), UUID.randomUUID(), null, ACTOR_ID, NOW, 2L));
        String json = JsonMapper.builder().build().writeValueAsString(stored);
        when(idem.begin(anyString(), anyString())).thenReturn(Optional.of(json));

        ExtraProcessExecutionService svc = buildService(repo, true, idem, Mockito.mock(AuditService.class), "IN_HOUSE", true);
        List<ExceptionExecutionResult> replayed = svc.executeBulk(List.of(cmd(exId, 1L)), "k-replay", actor());
        assertEquals(1, replayed.size());
        assertEquals(exId, replayed.get(0).exceptionId());
        verify(repo, never()).executeExtraProcessBulk(any(), any(), any());
    }

    @Test
    void rejects151DuplicatesMissingKeyForbiddenInactiveVendorAndMissingDynamicLimits() {
        ExtraProcessExecutionService svc = buildService(
                Mockito.mock(ExceptionExecutionRepository.class), true, null, Mockito.mock(AuditService.class), "IN_HOUSE", true);

        List<ExceptionExecutionCommand> tooMany = new ArrayList<>(151);
        for (int i = 0; i < 151; i++) tooMany.add(cmd(UUID.randomUUID(), 1L));
        assertThrows(ValidationException.class, () -> svc.executeBulk(tooMany, "k-151", actor()));

        UUID dup = UUID.randomUUID();
        assertThrows(ValidationException.class, () -> svc.executeBulk(List.of(cmd(dup, 1L), cmd(dup, 1L)), "k-dup", actor()));
        assertThrows(ValidationException.class, () -> svc.executeBulk(List.of(cmd(dup, 1L)), " ", actor()));

        ExtraProcessExecutionService noPerm = buildService(
                Mockito.mock(ExceptionExecutionRepository.class), false, null, Mockito.mock(AuditService.class), "IN_HOUSE", true);
        assertThrows(AccessDeniedException.class, () -> noPerm.executeBulk(List.of(cmd(dup, 1L)), "k-perm", actor()));

        ExtraProcessExecutionService inactive = buildService(
                Mockito.mock(ExceptionExecutionRepository.class), true, null, Mockito.mock(AuditService.class), "IN_HOUSE", false);
        assertThrows(ValidationException.class, () -> inactive.executeBulk(List.of(cmd(dup, 1L)), "k-inact", actor()));

        ExtraProcessExecutionService vendor = buildService(
                Mockito.mock(ExceptionExecutionRepository.class), true, null, Mockito.mock(AuditService.class), "VENDOR", true);
        assertThrows(ValidationException.class, () -> vendor.executeBulk(List.of(cmd(dup, 1L)), "k-vend", actor()));

        ExceptionExecutionCommand missingDyn = new ExceptionExecutionCommand(
                dup, ExecutionType.EXTRA_PROCESS, null, OP_ID, "note", 1L, List.of());
        assertThrows(ValidationException.class, () -> svc.executeBulk(List.of(missingDyn), "k-dyn", actor()));
    }

    @Test
    void allOrNothingWritesNothingWhenOneExceptionInBatchFails() {
        UUID scId = UUID.randomUUID();
        UUID prodId = UUID.randomUUID();
        UUID goodEx = UUID.randomUUID();
        UUID badEx = UUID.randomUUID();

        SqlHarness harness = new SqlHarness(
                List.of(
                        exRow(goodEx, scId, prodId, UUID.randomUUID(), "DECIDED", "EXTRA_PROCESS", "ON_HOLD_QC_FAILED", 1L),
                        exRow(badEx, scId, prodId, UUID.randomUUID(), "DECIDED", "RETURN", "ON_HOLD_QC_FAILED", 1L)),
                List.of(paramRow()));

        ExtraProcessExecutionService svc = buildService(
                harness.repo(), true, null, Mockito.mock(AuditService.class), "IN_HOUSE", true);
        assertThrows(ConflictException.class, () -> svc.executeBulk(List.of(cmd(goodEx, 1L), cmd(badEx, 1L)), "k-aon", actor()));
        assertEquals(0, harness.writeCount(), "All-or-nothing validation failure must execute 0 writes");
    }

    private static ExceptionExecutionCommand cmd(UUID exId, Long ver) {
        return new ExceptionExecutionCommand(
                exId,
                ExecutionType.EXTRA_PROCESS,
                null,
                OP_ID,
                "Skim grind",
                ver,
                List.of(new DynamicLimitInput(DYN_PARAM_ID, new BigDecimal("10.0"), new BigDecimal("10.5"), new BigDecimal("10.2"))));
    }

    private static AuthenticatedUser actor() {
        return new AuthenticatedUser(ACTOR_ID, "pm", List.of("PM"), false);
    }

    private static Map<String, Object> exRow(
            UUID exId, UUID scId, UUID prodId, UUID pieceId, String exStatus, String disp, String pieceStatus, long ver) {
        Map<String, Object> m = new HashMap<>();
        m.put("ex_id", exId);
        m.put("sc_id", scId);
        m.put("sc_product_id", prodId);
        m.put("piece_id", pieceId);
        m.put("ex_status", exStatus);
        m.put("disposition", disp);
        m.put("piece_status", pieceStatus);
        m.put("failed_step_order", 2);
        m.put("version", ver);
        return m;
    }

    private static Map<String, Object> paramRow() {
        Map<String, Object> m = new HashMap<>();
        m.put("source_parameter_id", DYN_PARAM_ID);
        m.put("code", "P1");
        m.put("name", "Dia");
        m.put("kind", "DYNAMIC");
        m.put("data_type", "NUMERIC");
        m.put("param_order", 1);
        m.put("is_optional", false);
        return m;
    }

    private static ExtraProcessExecutionService buildService(
            ExceptionExecutionRepository execRepo,
            boolean hasPerm,
            IdempotencyService idem,
            AuditService audit,
            String opKind,
            boolean active) {
        ExtraProcessExecutionService.MasterOperationLookup lookup = new ExtraProcessExecutionService.MasterOperationLookup() {
            @Override
            public Optional<ExtraProcessExecutionService.MasterOperationInfo> findOperation(UUID operationId) {
                return Optional.of(new ExtraProcessExecutionService.MasterOperationInfo(operationId, opKind, active));
            }
            @Override
            public List<ExtraProcessExecutionService.MasterParameterInfo> findOperationParameters(UUID operationId) {
                return List.of(new ExtraProcessExecutionService.MasterParameterInfo(DYN_PARAM_ID, "DYNAMIC", "NUMERIC"));
            }
        };
        PermissionService perm = Mockito.mock(PermissionService.class);
        when(perm.has(anyString())).thenReturn(hasPerm);
        return new ExtraProcessExecutionService(
                Mockito.mock(QcExceptionRepository.class),
                execRepo,
                lookup,
                perm,
                idem,
                audit,
                JsonMapper.builder().build(),
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static final class SqlHarness {
        private final AtomicInteger sqlCount = new AtomicInteger();
        private final AtomicInteger writeCount = new AtomicInteger();
        private final JdbcExceptionExecutionRepository repo;

        @SuppressWarnings("unchecked")
        SqlHarness(List<Map<String, Object>> exRows, List<Map<String, Object>> paramRows) {
            JdbcTemplate jdbc = Mockito.mock(JdbcTemplate.class);
            Connection conn = Mockito.mock(Connection.class);
            PreparedStatement ps = Mockito.mock(PreparedStatement.class);

            when(jdbc.queryForList(anyString(), Mockito.eq(UUID.class), any(Object[].class))).thenAnswer(inv -> {
                sqlCount.incrementAndGet();
                return List.of();
            });
            when(jdbc.queryForList(anyString(), any(Object[].class))).thenAnswer(inv -> {
                sqlCount.incrementAndGet();
                String sql = inv.getArgument(0);
                return sql.contains("operation_parameters") ? paramRows : exRows;
            });
            when(jdbc.update(anyString(), any(Object[].class))).thenAnswer(inv -> {
                sqlCount.incrementAndGet();
                writeCount.incrementAndGet();
                return exRows.size();
            });
            when(jdbc.update(any(PreparedStatementCreator.class))).thenAnswer(inv -> {
                PreparedStatementCreator psc = inv.getArgument(0);
                Mockito.reset(conn, ps);
                when(conn.prepareStatement(anyString())).thenAnswer(psInv -> {
                    sqlCount.incrementAndGet();
                    return ps;
                });
                when(conn.createArrayOf(anyString(), any(Object[].class))).thenReturn(Mockito.mock(Array.class));
                psc.createPreparedStatement(conn);
                writeCount.incrementAndGet();
                return exRows.size();
            });

            ObjectProvider<JdbcTemplate> provider = Mockito.mock(ObjectProvider.class);
            when(provider.getIfAvailable()).thenReturn(jdbc);
            this.repo = new JdbcExceptionExecutionRepository(provider);
        }

        JdbcExceptionExecutionRepository repo() {
            return repo;
        }

        int sqlCount() {
            return sqlCount.get();
        }

        int writeCount() {
            return writeCount.get();
        }
    }
}
