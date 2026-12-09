package com.velan.production.quality;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.velan.production.execution.api.DailyPriorityEntryCompletionPort;
import com.velan.production.execution.internal.application.DailyPriorityEntryCompletionService;
import com.velan.production.execution.internal.infrastructure.JdbcOperatorExecutionRepository;
import com.velan.production.order.api.StepTolerancesReadPort;
import com.velan.production.quality.api.DecideQcExceptionCommand;
import com.velan.production.quality.api.DecideQcExceptionResponse;
import com.velan.production.quality.api.OpenQcPieceOperationsRequest;
import com.velan.production.quality.api.domain.PmDispositionType;
import com.velan.production.quality.api.domain.QcExceptionStatus;
import com.velan.production.quality.api.SaveQcGridRequest;
import com.velan.production.quality.api.SubmitQcPieceOperationsRequest;
import com.velan.production.quality.internal.application.QcExceptionService;
import com.velan.production.quality.internal.application.QcExecutionService;
import com.velan.production.quality.internal.domain.QcExceptionRepository;
import com.velan.production.quality.internal.infrastructure.JdbcQcExceptionRepository;
import com.velan.production.quality.internal.infrastructure.JdbcQcExecutionRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.idempotency.IdempotencyProperties;
import com.velan.production.shared.idempotency.IdempotencyService;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionRepository;
import com.velan.production.shared.security.PermissionService;
import com.velan.production.shared.security.SectionScopeResolver;
import com.velan.production.shared.storage.FileService;
import com.velan.production.shared.storage.InMemoryFileStorage;
import com.velan.production.shared.storage.StorageProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class QcPhase28IntegrationTests {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final UUID DEPT_ID = UUID.fromString("11111111-1111-4111-8111-111111111001");

    private static <T> ObjectProvider<T> providerOf(T instance) {
        return new ObjectProvider<>() {
            @Override public T getObject() { return instance; }
            @Override public T getObject(Object... args) { return instance; }
            @Override public T getIfAvailable() { return instance; }
            @Override public T getIfUnique() { return instance; }
        };
    }

    private record Harness(
            JdbcTemplate jdbc,
            TransactionTemplate tx,
            QcExecutionService qcService,
            QcExceptionService exceptionService,
            UUID sectionId,
            UUID qcUserId,
            UUID pmUserId,
            UUID pmUser2Id,
            UUID scId,
            UUID scProductId,
            UUID stepId,
            UUID paramId,
            UUID opId,
            UUID entryId) {
    }

    private Harness createHarness(DataSource ds) {
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));

        PermissionRepository permRepo = new PermissionRepository() {
            @Override public boolean isUserActive(UUID userId) { return true; }
            @Override public Set<String> findRolePermissions(UUID userId) {
                return new HashSet<>(jdbc.queryForList(
                        "SELECT rp.permission FROM user_roles ur JOIN role_permissions rp ON rp.role_id = ur.role_id WHERE ur.user_id = ?",
                        String.class, userId));
            }
            @Override public Map<String, String> findUserOverrides(UUID userId) { return Map.of(); }
            @Override public Set<UUID> findUserSections(UUID userId) {
                return new HashSet<>(jdbc.queryForList(
                        "SELECT section_id FROM user_sections WHERE user_id = ?", UUID.class, userId));
            }
        };
        PermissionService permService = new PermissionService(permRepo);
        SectionScopeResolver scopeResolver = new SectionScopeResolver(permRepo);
        AuditService auditService = AuditService.forJdbc(jdbc, MAPPER);
        IdempotencyService idempotencyService = new IdempotencyService(jdbc, new IdempotencyProperties(Duration.ofHours(24)));
        InMemoryFileStorage mem = new InMemoryFileStorage();
        StorageProperties props = new StorageProperties("memory", 1024L * 1024L, Duration.ofMinutes(5), 20, null, null);
        FileService fileService = FileService.forJdbc(mem, providerOf(jdbc));
        DailyPriorityEntryCompletionPort dpPort = new DailyPriorityEntryCompletionService(
                new JdbcOperatorExecutionRepository(providerOf(jdbc)));
        StepTolerancesReadPort tolerancesPort = scProductId -> List.of();

        QcExceptionRepository excRepo = new JdbcQcExceptionRepository(providerOf(jdbc));
        QcExceptionService exceptionService = new QcExceptionService(
                excRepo, permService, idempotencyService, auditService, MAPPER, Clock.systemUTC());
        QcExecutionService qcService = new QcExecutionService(
                new JdbcQcExecutionRepository(providerOf(jdbc)), scopeResolver, idempotencyService, auditService,
                MAPPER, Clock.systemUTC(), tolerancesPort, mem, fileService, props, tx, dpPort, exceptionService);

        UUID sectionId = UUID.randomUUID();
        jdbc.update("INSERT INTO sections (id, code, name, active) VALUES (?, ?, 'P28 Section', TRUE)",
                sectionId, "SEC-" + sectionId.toString().substring(0, 6));

        UUID qcUserId = seedUser(jdbc, "qc", "QC", sectionId);
        UUID pmUserId = seedUser(jdbc, "pm1", "PM", sectionId);
        UUID pmUser2Id = seedUser(jdbc, "pm2", "PM", sectionId);

        UUID productId = UUID.randomUUID();
        jdbc.update("INSERT INTO products (id, name, active) VALUES (?, ?, TRUE)", productId, "P28 Product " + productId.toString().substring(0, 6));
        UUID opId = UUID.randomUUID();
        jdbc.update("INSERT INTO operations (id, code, name, kind, section_id, active) VALUES (?, ?, 'QC Op', 'QC', ?, TRUE)",
                opId, "OPQ-" + opId.toString().substring(0, 5), sectionId);

        UUID scId = UUID.randomUUID();
        UUID scProductId = UUID.randomUUID();
        UUID stepId = UUID.randomUUID();
        UUID paramId = UUID.randomUUID();
        UUID entryId = UUID.randomUUID();

        jdbc.update("INSERT INTO sc_headers (id, sc_number, source, status, created_by) VALUES (?, ?, 'MANUAL', 'ACTIVE', ?)",
                scId, "SC-P28-" + scId.toString().substring(0, 6), pmUserId);
        jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 10)", scProductId, scId, productId);
        jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id) VALUES (?, ?, ?, 1, 'OPERATION', ?)",
                stepId, scId, scProductId, opId);
        jdbc.update("""
                INSERT INTO sc_product_step_parameters
                  (id, sc_id, sc_product_id, snapshot_step_id, code, name, kind, data_type, param_order, is_optional)
                VALUES (?, ?, ?, ?, 'DIA', 'Diameter', 'DYNAMIC', 'NUMERIC', 1, FALSE)
                """, paramId, scId, scProductId, stepId);
        jdbc.update("""
                INSERT INTO sc_product_dynamic_values
                  (id, sc_id, sc_product_id, snapshot_step_id, step_parameter_id, min_value, max_value, target_value, updated_by)
                VALUES (?, ?, ?, ?, ?, 9.5, 10.5, 10.0, ?)
                """, UUID.randomUUID(), scId, scProductId, stepId, paramId, pmUserId);
        jdbc.update("""
                INSERT INTO daily_priority_entries
                  (id, sc_id, sc_product_id, snapshot_step_id, operation_id, operator_id, priority_date, priority_rank, target_quantity, status, created_by)
                VALUES (?, ?, ?, ?, ?, ?, ?, 1, 10, 'ACTIVE', ?)
                """, entryId, scId, scProductId, stepId, opId, pmUserId, LocalDate.now(), pmUserId);

        return new Harness(jdbc, tx, qcService, exceptionService, sectionId, qcUserId, pmUserId, pmUser2Id,
                scId, scProductId, stepId, paramId, opId, entryId);
    }

    private UUID seedUser(JdbcTemplate jdbc, String prefix, String roleName, UUID sectionId) {
        UUID id = UUID.randomUUID();
        UUID roleId = jdbc.queryForObject("SELECT id FROM roles WHERE name = ?", UUID.class, roleName);
        String login = prefix + "_" + id.toString().substring(0, 6);
        jdbc.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id, active) VALUES (?, ?, ?, 'hash', ?, ?, TRUE)",
                id, login, login, "EMP-" + login, DEPT_ID);
        jdbc.update("INSERT INTO user_roles (id, user_id, role_id) VALUES (?, ?, ?)", UUID.randomUUID(), id, roleId);
        jdbc.update("INSERT INTO user_sections (id, user_id, section_id) VALUES (?, ?, ?)", UUID.randomUUID(), id, sectionId);
        return id;
    }

    @Test
    void failCreatesExceptionAndAttention_passCreatesNone_and_dpEntryStaysActive() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p28_gate", (conn, schema) -> {
            Harness h = createHarness(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            AuthenticatedUser qc = new AuthenticatedUser(h.qcUserId, "qc", List.of("QC"), true);
            AuthenticatedUser pm = new AuthenticatedUser(h.pmUserId, "pm1", List.of("PM"), true);

            UUID pFail = UUID.randomUUID();
            UUID opFail = UUID.randomUUID();
            UUID pPass = UUID.randomUUID();
            UUID opPass = UUID.randomUUID();
            h.jdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status) VALUES (?, ?, ?, 1, 'SN-1', 'IN_PRODUCTION')",
                    pFail, h.scId, h.scProductId);
            h.jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) VALUES (?, ?, ?, ?, 1, 'READY')",
                    opFail, h.scId, pFail, h.stepId);
            h.jdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status) VALUES (?, ?, ?, 2, 'SN-2', 'IN_PRODUCTION')",
                    pPass, h.scId, h.scProductId);
            h.jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) VALUES (?, ?, ?, ?, 1, 'READY')",
                    opPass, h.scId, pPass, h.stepId);

            h.qcService.open(new OpenQcPieceOperationsRequest(h.scProductId, h.stepId, List.of(opFail, opPass)), "p28-open", qc);
            h.qcService.saveGrid(new SaveQcGridRequest(h.scProductId, h.stepId, List.of(
                    new SaveQcGridRequest.RowInput(opFail, 1L, List.of(new SaveQcGridRequest.CellInput(h.paramId, MAPPER.valueToTree(12.0)))),
                    new SaveQcGridRequest.RowInput(opPass, 1L, List.of(new SaveQcGridRequest.CellInput(h.paramId, MAPPER.valueToTree(10.0)))))), qc);

            h.qcService.submit(new SubmitQcPieceOperationsRequest(h.scProductId, h.stepId, List.of(
                    new SubmitQcPieceOperationsRequest.SubmitRowRef(opFail, 2L),
                    new SubmitQcPieceOperationsRequest.SubmitRowRef(opPass, 2L))), "p28-sub", qc);

            assertEquals(1, h.jdbc.queryForObject("SELECT COUNT(*) FROM qc_exceptions WHERE piece_id = ? AND status = 'OPEN' AND attempt_no = 1", Integer.class, pFail));
            assertEquals(0, h.jdbc.queryForObject("SELECT COUNT(*) FROM qc_exceptions WHERE piece_id = ?", Integer.class, pPass));
            assertEquals(1, h.jdbc.queryForObject("SELECT COUNT(*) FROM rm_intake_attention WHERE sc_id = ? AND reason_code = 'QC_FAILED_PENDING_DISPOSITION'", Integer.class, h.scId));
            assertEquals("ACTIVE", h.jdbc.queryForObject("SELECT status FROM daily_priority_entries WHERE id = ?", String.class, h.entryId));

            // Partial unique index blocks second open exception for same piece
            assertThrows(DuplicateKeyException.class, () -> h.jdbc.update(
                    "INSERT INTO qc_exceptions (id, sc_id, piece_id, piece_operation_id, attempt_no, exception_type, reason, status, ecr_status, raised_by) VALUES (?, ?, ?, ?, 2, 'QC_FAIL', 'dup', 'OPEN', 'PENDING', ?)",
                    UUID.randomUUID(), h.scId, pFail, opFail, h.qcUserId));

            // Decide + change before EXECUTED + race
            UUID excId = h.jdbc.queryForObject("SELECT id FROM qc_exceptions WHERE piece_id = ?", UUID.class, pFail);
            SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(pm, null, List.of()));
            try {
                DecideQcExceptionResponse r1 = h.exceptionService.decide(
                        new DecideQcExceptionCommand(excId, PmDispositionType.CONTINUE, "Concession approved by PM", 1L), "d-1", pm);
                assertEquals(QcExceptionStatus.DECIDED, r1.status());
                DecideQcExceptionResponse r2 = h.exceptionService.decide(
                        new DecideQcExceptionCommand(excId, PmDispositionType.EXTRA_PROCESS, "Changed to extra process", 2L), "d-2", pm);
                assertEquals(2, r2.historyCount());

                // Race between two PMs on version 3
                AuthenticatedUser pm2 = new AuthenticatedUser(h.pmUser2Id, "pm2", List.of("PM"), true);
                List<Integer> outcomes = runConcurrent(
                        () -> {
                            SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(pm, null, List.of()));
                            try {
                                return h.tx.execute(s -> {
                                    h.exceptionService.decide(new DecideQcExceptionCommand(excId, PmDispositionType.RETURN, "PM1 decision race", 3L), "race-1", pm);
                                    return 200;
                                });
                            } finally {
                                SecurityContextHolder.clearContext();
                            }
                        },
                        () -> {
                            SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(pm2, null, List.of()));
                            try {
                                return h.tx.execute(s -> {
                                    h.exceptionService.decide(new DecideQcExceptionCommand(excId, PmDispositionType.REJECT_AND_RESTART, "PM2 decision race", 3L), "race-2", pm2);
                                    return 200;
                                });
                            } finally {
                                SecurityContextHolder.clearContext();
                            }
                        });
                assertTrue(outcomes.contains(200) && outcomes.contains(409), "Expected one 200 and one 409: " + outcomes);

                // Once EXECUTED, no further change
                h.jdbc.update("UPDATE qc_exceptions SET status = 'EXECUTED' WHERE id = ?", excId);
                SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(pm, null, List.of()));
                assertThrows(ConflictException.class, () -> h.exceptionService.decide(
                        new DecideQcExceptionCommand(excId, PmDispositionType.CONTINUE, "After executed", null), "d-exec", pm));
            } finally {
                SecurityContextHolder.clearContext();
            }
        });
    }

    private List<Integer> runConcurrent(Callable<Integer> c1, Callable<Integer> c2) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        try {
            Future<Integer> f1 = pool.submit(() -> { ready.countDown(); go.await(); return callOutcome(c1); });
            Future<Integer> f2 = pool.submit(() -> { ready.countDown(); go.await(); return callOutcome(c2); });
            ready.await(5, TimeUnit.SECONDS);
            go.countDown();
            return List.of(f1.get(30, TimeUnit.SECONDS), f2.get(30, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
    }

    private int callOutcome(Callable<Integer> c) {
        try {
            return c.call();
        } catch (ConflictException e) {
            return 409;
        } catch (Exception e) {
            return 500;
        }
    }
}
