package com.velan.production.quality;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.velan.production.execution.internal.application.DailyPriorityEntryCompletionService;
import com.velan.production.execution.internal.infrastructure.JdbcOperatorExecutionRepository;
import com.velan.production.integration.api.EcrOutboxEnqueuePort;
import com.velan.production.integration.internal.application.EcrExceptionPayloadBuilder;
import com.velan.production.integration.internal.infrastructure.EcrExceptionEnqueueSweepJob;
import com.velan.production.integration.internal.infrastructure.IntegrationProperties;
import com.velan.production.integration.internal.infrastructure.IntegrationProperties.EcrProperties;
import com.velan.production.integration.internal.infrastructure.IntegrationProperties.RmProperties;
import com.velan.production.integration.internal.infrastructure.JdbcEcrAttentionQueryRepository;
import com.velan.production.integration.internal.infrastructure.JdbcEcrExceptionPayloadQuery;
import com.velan.production.integration.internal.infrastructure.JdbcEcrOutboxEnqueueRepository;
import com.velan.production.quality.api.ExceptionExecutionCommand;
import com.velan.production.quality.api.ExceptionExecutionResult;
import com.velan.production.quality.api.domain.ExecutionType;
import com.velan.production.quality.api.domain.QcExceptionStatus;
import com.velan.production.quality.internal.application.ContinueExecutionService;
import com.velan.production.quality.internal.infrastructure.JdbcContinueExecutionRepository;
import com.velan.production.quality.internal.infrastructure.JdbcQcExecutionRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class ContinueExecutionDbTests {

    private static final UUID DEPT_ID = UUID.fromString("11111111-1111-4111-8111-111111111001");

    private static <T> ObjectProvider<T> providerOf(T instance) {
        return new ObjectProvider<>() {
            @Override public T getObject() { return instance; }
            @Override public T getObject(Object... args) { return instance; }
            @Override public T getIfAvailable() { return instance; }
            @Override public T getIfUnique() { return instance; }
        };
    }

    private record SeedCtx(
            UUID userId, UUID sectionId, UUID op1Id, UUID op2Id, UUID vendorOpId, UUID productId) {}

    private static SeedCtx seedBase(JdbcTemplate jdbc, String tag) {
        UUID sectionId = UUID.randomUUID();
        jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, ?, ?)", sectionId, "S-" + tag, "Sec " + tag);
        UUID userId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO users (id, name, login, password_hash, employee_id, department_id) VALUES (?, ?, ?, 'h', ?, ?)",
                userId, "PM " + tag, "pm." + tag, "E-" + tag, DEPT_ID);
        UUID op1Id = UUID.randomUUID();
        jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, ?, ?, ?, 'IN_HOUSE')",
                op1Id, "OP1-" + tag, "Op1 " + tag, sectionId);
        UUID op2Id = UUID.randomUUID();
        jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, ?, ?, ?, 'IN_HOUSE')",
                op2Id, "OP2-" + tag, "Op2 " + tag, sectionId);
        UUID vendorOpId = UUID.randomUUID();
        jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, ?, ?, ?, 'VENDOR')",
                vendorOpId, "OPV-" + tag, "VendorOp " + tag, sectionId);
        UUID productId = UUID.randomUUID();
        jdbc.update("INSERT INTO products (id, name) VALUES (?, ?)", productId, "Prod " + tag);
        return new SeedCtx(userId, sectionId, op1Id, op2Id, vendorOpId, productId);
    }

    private static UUID insertSc(JdbcTemplate jdbc, UUID userId, String scNum, String status) {
        UUID poId = UUID.randomUUID();
        jdbc.update("INSERT INTO purchase_orders (id, po_number, source, created_by) VALUES (?, ?, 'MANUAL', ?)",
                poId, "PO-" + scNum, userId);
        UUID scId = UUID.randomUUID();
        if ("CANCELLED".equals(status)) {
            jdbc.update("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by, cancelled_at, cancelled_by, cancel_reason) VALUES (?, ?, ?, 'MANUAL', ?, ?, NOW(), ?, 'test cancel')",
                    scId, scNum, poId, status, userId, userId);
        } else {
            jdbc.update("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) VALUES (?, ?, ?, 'MANUAL', ?, ?)",
                    scId, scNum, poId, status, userId);
        }
        return scId;
    }

    private static UUID insertScProduct(JdbcTemplate jdbc, UUID scId, UUID productId) {
        UUID scProdId = UUID.randomUUID();
        jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 10)", scProdId, scId, productId);
        return scProdId;
    }

    private static UUID insertStep(JdbcTemplate jdbc, UUID scId, UUID scProdId, int order, UUID opId) {
        UUID stepId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id) VALUES (?, ?, ?, ?, 'OPERATION', ?)",
                stepId, scId, scProdId, order, opId);
        return stepId;
    }

    private static UUID insertExceptionWithDisp(
            JdbcTemplate jdbc, UUID scId, UUID scProdId, UUID step1, String excStatus, String disp, String reason) {
        UUID pieceId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status, is_replacement) VALUES (?, ?, ?, 1, ?, 'ON_HOLD_QC_FAILED', FALSE)",
                pieceId, scId, scProdId, "SN-" + pieceId.toString().substring(0, 6));
        UUID poId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status, version) VALUES (?, ?, ?, ?, 1, 'FAILED', 0)",
                poId, scId, pieceId, step1);
        UUID userId = jdbc.queryForObject("SELECT created_by FROM sc_headers WHERE id = ?", UUID.class, scId);
        UUID excId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO qc_exceptions (id, sc_id, piece_id, piece_operation_id, attempt_no, exception_type, reason, status, raised_by, version) VALUES (?, ?, ?, ?, 1, 'QC_FAIL', ?, ?, ?, 1)",
                excId, scId, pieceId, poId, reason != null ? reason : "fail", excStatus, userId);
        if (disp != null) {
            jdbc.update(
                    "INSERT INTO pm_dispositions (id, sc_id, qc_exception_id, piece_id, piece_operation_id, disposition, reason, decided_by, decided_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, NOW())",
                    UUID.randomUUID(), scId, excId, pieceId, poId, disp, reason, userId);
        }
        return excId;
    }

    private static JdbcContinueExecutionRepository repo(JdbcTemplate jdbc) {
        return new JdbcContinueExecutionRepository(providerOf(jdbc), new JdbcQcExecutionRepository(providerOf(jdbc)));
    }

    @Test
    void continueSingleMarksOpConcessionAcceptedNextOpReadyPieceInProductionAndExceptionResolved() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "p32_c1", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            SeedCtx ctx = seedBase(jdbc, "c1");
            UUID scId = insertSc(jdbc, ctx.userId(), "SC-C1", "ACTIVE");
            UUID sp = insertScProduct(jdbc, scId, ctx.productId());
            UUID s1 = insertStep(jdbc, scId, sp, 1, ctx.op1Id());
            UUID s2 = insertStep(jdbc, scId, sp, 2, ctx.op2Id());
            UUID excId = insertExceptionWithDisp(jdbc, scId, sp, s1, "DECIDED", "CONTINUE", "Minor cosmetic scratch accepted");
            UUID pieceId = jdbc.queryForObject("SELECT piece_id FROM qc_exceptions WHERE id = ?", UUID.class, excId);
            UUID po1 = jdbc.queryForObject("SELECT piece_operation_id FROM qc_exceptions WHERE id = ?", UUID.class, excId);
            UUID po2 = UUID.randomUUID();
            jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status, version) VALUES (?, ?, ?, ?, 1, 'PENDING', 0)",
                    po2, scId, pieceId, s2);

            List<ExceptionExecutionResult> res = repo(jdbc).executeContinueBulk(
                    List.of(new ExceptionExecutionCommand(excId, ExecutionType.CONTINUE, null, null, null, 1L)),
                    ctx.userId(), Instant.now());

            assertEquals(QcExceptionStatus.RESOLVED, res.get(0).status());
            assertEquals("CONCESSION_ACCEPTED", jdbc.queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, po1));
            assertEquals("READY", jdbc.queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, po2));
            assertEquals("IN_PRODUCTION", jdbc.queryForObject("SELECT status FROM pieces WHERE id = ?", String.class, pieceId));
            assertEquals("RESOLVED", jdbc.queryForObject("SELECT status FROM qc_exceptions WHERE id = ?", String.class, excId));
        });
    }

    @Test
    void continueOnLastStepCompletesPieceAndWritesCompletedEvent() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "p32_clast", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            SeedCtx ctx = seedBase(jdbc, "clast");
            UUID scId = insertSc(jdbc, ctx.userId(), "SC-CL", "ACTIVE");
            UUID sp = insertScProduct(jdbc, scId, ctx.productId());
            UUID s1 = insertStep(jdbc, scId, sp, 1, ctx.op1Id());
            UUID excId = insertExceptionWithDisp(jdbc, scId, sp, s1, "DECIDED", "CONTINUE", "Last step concession accepted");
            UUID pieceId = jdbc.queryForObject("SELECT piece_id FROM qc_exceptions WHERE id = ?", UUID.class, excId);

            ContinueExecutionService svc = new ContinueExecutionService(
                    repo(jdbc), null, null, AuditService.forJdbc(jdbc, JsonMapper.builder().build()),
                    null, JsonMapper.builder().build(), Clock.systemUTC());
            org.springframework.test.util.ReflectionTestUtils.setField(
                    svc,
                    "completionRecalculationPort",
                    new com.velan.production.execution.api.CompletionRecalculationPort() {
                        @Override
                        public void recalculateForPieces(java.util.Collection<UUID> pieceIds, UUID actorId) {
                            for (UUID pid : pieceIds) {
                                jdbc.update("UPDATE pieces SET status = 'COMPLETED' WHERE id = ?", pid);
                                jdbc.update("INSERT INTO piece_events (id, sc_id, piece_id, event_type, actor_id) VALUES (?, ?, ?, 'PIECE_COMPLETED', ?)",
                                        UUID.randomUUID(), scId, pid, actorId);
                            }
                        }

                        @Override
                        public void recalculateForSizeCards(java.util.Collection<UUID> scIds, UUID actorId) {
                        }
                    });
            svc.execute(new ExceptionExecutionCommand(excId, ExecutionType.CONTINUE, null, null, null, 1L),
                    "k-clast-1", new com.velan.production.shared.security.AuthenticatedUser(ctx.userId(), "pm", List.of("PM"), false));

            assertEquals("COMPLETED", jdbc.queryForObject("SELECT status FROM pieces WHERE id = ?", String.class, pieceId));
            Integer completedEvts = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM piece_events WHERE piece_id = ? AND event_type = 'PIECE_COMPLETED'",
                    Integer.class, pieceId);
            assertEquals(1, completedEvts);
        });
    }

    @Test
    void continueWithVendorNextStepLeavesVendorOpPending() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "p32_cvend", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            SeedCtx ctx = seedBase(jdbc, "cvend");
            UUID scId = insertSc(jdbc, ctx.userId(), "SC-CV", "ACTIVE");
            UUID sp = insertScProduct(jdbc, scId, ctx.productId());
            UUID s1 = insertStep(jdbc, scId, sp, 1, ctx.op1Id());
            UUID sVend = insertStep(jdbc, scId, sp, 2, ctx.vendorOpId());
            UUID excId = insertExceptionWithDisp(jdbc, scId, sp, s1, "DECIDED", "CONTINUE", "Accepted before vendor step");
            UUID pieceId = jdbc.queryForObject("SELECT piece_id FROM qc_exceptions WHERE id = ?", UUID.class, excId);
            UUID poVend = UUID.randomUUID();
            jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status, version) VALUES (?, ?, ?, ?, 1, 'PENDING', 0)",
                    poVend, scId, pieceId, sVend);

            ContinueExecutionService svc = new ContinueExecutionService(
                    repo(jdbc), null, null, AuditService.forJdbc(jdbc, JsonMapper.builder().build()),
                    null, JsonMapper.builder().build(), Clock.systemUTC());
            org.springframework.test.util.ReflectionTestUtils.setField(
                    svc,
                    "completionRecalculationPort",
                    new com.velan.production.execution.api.CompletionRecalculationPort() {
                        @Override
                        public void recalculateForPieces(java.util.Collection<UUID> pieceIds, UUID actorId) {
                            // Next vendor step is still PENDING, so piece remains IN_PRODUCTION
                        }

                        @Override
                        public void recalculateForSizeCards(java.util.Collection<UUID> scIds, UUID actorId) {
                        }
                    });
            svc.execute(new ExceptionExecutionCommand(excId, ExecutionType.CONTINUE, null, null, null, 1L),
                    "k-clast-1", new com.velan.production.shared.security.AuthenticatedUser(ctx.userId(), "pm", List.of("PM"), false));

            assertEquals("PENDING", jdbc.queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, poVend));
            assertEquals("IN_PRODUCTION", jdbc.queryForObject("SELECT status FROM pieces WHERE id = ?", String.class, pieceId));
        });
    }

    @Test
    void wrongDispositionThrows422() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "p32_cwdisp", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            SeedCtx ctx = seedBase(jdbc, "cwdisp");
            UUID scId = insertSc(jdbc, ctx.userId(), "SC-WD", "ACTIVE");
            UUID sp = insertScProduct(jdbc, scId, ctx.productId());
            UUID s1 = insertStep(jdbc, scId, sp, 1, ctx.op1Id());
            UUID excId = insertExceptionWithDisp(jdbc, scId, sp, s1, "DECIDED", "RETURN_TO_EARLIER_OPERATION", "Return to earlier op");

            assertThrows(BusinessRuleException.class, () -> repo(jdbc).executeContinueBulk(
                    List.of(new ExceptionExecutionCommand(excId, ExecutionType.CONTINUE, null, null, null, 1L)),
                    ctx.userId(), Instant.now()));
        });
    }

    @Test
    void notDecidedThrows409() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "p32_cnd", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            SeedCtx ctx = seedBase(jdbc, "cnd");
            UUID scId = insertSc(jdbc, ctx.userId(), "SC-ND", "ACTIVE");
            UUID sp = insertScProduct(jdbc, scId, ctx.productId());
            UUID s1 = insertStep(jdbc, scId, sp, 1, ctx.op1Id());
            UUID excId = insertExceptionWithDisp(jdbc, scId, sp, s1, "OPEN", "CONTINUE", "Valid reason > 10 chars");

            assertThrows(ConflictException.class, () -> repo(jdbc).executeContinueBulk(
                    List.of(new ExceptionExecutionCommand(excId, ExecutionType.CONTINUE, null, null, null, 1L)),
                    ctx.userId(), Instant.now()));
        });
    }

    @Test
    void scNotActiveThrows422() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "p32_cscna", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            SeedCtx ctx = seedBase(jdbc, "cscna");
            UUID scId = insertSc(jdbc, ctx.userId(), "SC-CNA", "CANCELLED");
            UUID sp = insertScProduct(jdbc, scId, ctx.productId());
            UUID s1 = insertStep(jdbc, scId, sp, 1, ctx.op1Id());
            UUID excId = insertExceptionWithDisp(jdbc, scId, sp, s1, "DECIDED", "CONTINUE", "Valid reason > 10 chars");

            assertThrows(BusinessRuleException.class, () -> repo(jdbc).executeContinueBulk(
                    List.of(new ExceptionExecutionCommand(excId, ExecutionType.CONTINUE, null, null, null, 1L)),
                    ctx.userId(), Instant.now()));
        });
    }

    @Test
    void markDoneIfCompletedMarksDailyPriorityEntryDone() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "p32_cdp", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            SeedCtx ctx = seedBase(jdbc, "cdp");
            UUID scId = insertSc(jdbc, ctx.userId(), "SC-CDP", "ACTIVE");
            UUID sp = insertScProduct(jdbc, scId, ctx.productId());
            UUID s1 = insertStep(jdbc, scId, sp, 1, ctx.op1Id());
            UUID excId = insertExceptionWithDisp(jdbc, scId, sp, s1, "DECIDED", "CONTINUE", "Concession marks DP done");

            UUID dpId = UUID.randomUUID();
            jdbc.update(
                    "INSERT INTO daily_priority_entries (id, priority_date, operator_id, sc_id, sc_product_id, snapshot_step_id, operation_id, priority_rank, status, created_by) VALUES (?, ?, ?, ?, ?, ?, ?, 1, 'ACTIVE', ?)",
                    dpId, java.sql.Date.valueOf(LocalDate.now()), ctx.userId(), scId, sp, s1, ctx.op1Id(), ctx.userId());

            DailyPriorityEntryCompletionService dpCompletion =
                    new DailyPriorityEntryCompletionService(new JdbcOperatorExecutionRepository(providerOf(jdbc)));
            ContinueExecutionService svc = new ContinueExecutionService(
                    repo(jdbc), null, null, AuditService.forJdbc(jdbc, JsonMapper.builder().build()),
                    dpCompletion, JsonMapper.builder().build(), Clock.systemUTC());

            svc.execute(new ExceptionExecutionCommand(excId, ExecutionType.CONTINUE, null, null, null, 1L),
                    "k-cdp-1", new com.velan.production.shared.security.AuthenticatedUser(ctx.userId(), "pm", List.of("PM"), false));

            assertEquals("DONE", jdbc.queryForObject("SELECT status FROM daily_priority_entries WHERE id = ?", String.class, dpId));
        });
    }

    @Test
    void continueNotEnqueuedInOutbox() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "p32_coutbox", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            SeedCtx ctx = seedBase(jdbc, "cout");
            UUID scId = insertSc(jdbc, ctx.userId(), "SC-COUT", "ACTIVE");
            UUID sp = insertScProduct(jdbc, scId, ctx.productId());
            UUID s1 = insertStep(jdbc, scId, sp, 1, ctx.op1Id());
            UUID excId = insertExceptionWithDisp(jdbc, scId, sp, s1, "DECIDED", "CONTINUE", "Concession never sent to ECR");

            ContinueExecutionService svc = new ContinueExecutionService(
                    repo(jdbc), null, null, AuditService.forJdbc(jdbc, JsonMapper.builder().build()),
                    null, JsonMapper.builder().build(), Clock.systemUTC());
            org.springframework.test.util.ReflectionTestUtils.setField(
                    svc,
                    "completionRecalculationPort",
                    new com.velan.production.execution.api.CompletionRecalculationPort() {
                        @Override
                        public void recalculateForPieces(java.util.Collection<UUID> pieceIds, UUID actorId) {
                            for (UUID pid : pieceIds) {
                                jdbc.update("UPDATE pieces SET status = 'COMPLETED' WHERE id = ?", pid);
                            }
                        }

                        @Override
                        public void recalculateForSizeCards(java.util.Collection<UUID> scIds, UUID actorId) {
                        }
                    });
            svc.execute(new ExceptionExecutionCommand(excId, ExecutionType.CONTINUE, null, null, null, 1L),
                    "k-clast-1", new com.velan.production.shared.security.AuthenticatedUser(ctx.userId(), "pm", List.of("PM"), false));

            JdbcEcrOutboxEnqueueRepository enqueueRepo = new JdbcEcrOutboxEnqueueRepository(
                    providerOf(jdbc), new JdbcEcrExceptionPayloadQuery(providerOf(jdbc)),
                    new EcrExceptionPayloadBuilder(), JsonMapper.builder().build(), providerOf(Clock.systemUTC()));
            EcrOutboxEnqueuePort.EnqueueResult enqRes = enqueueRepo.enqueue(List.of(excId));

            assertEquals(0, enqRes.enqueued());
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM outbox_events WHERE aggregate_id = ?", Integer.class, excId.toString()));
            assertNull(jdbc.queryForObject("SELECT ecr_status FROM qc_exceptions WHERE id = ?", String.class, excId));
        });
    }

    @Test
    void continueAbsentFromEcrAttention() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "p32_catt", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            SeedCtx ctx = seedBase(jdbc, "catt");
            UUID scId = UUID.randomUUID();
            jdbc.update("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) VALUES (?, 'SC-CATT', NULL, 'MANUAL', 'ACTIVE', ?)",
                    scId, ctx.userId());
            UUID sp = insertScProduct(jdbc, scId, ctx.productId());
            UUID s1 = insertStep(jdbc, scId, sp, 1, ctx.op1Id());
            UUID excId = insertExceptionWithDisp(jdbc, scId, sp, s1, "DECIDED", "CONTINUE", "Missing PO but CONTINUE");

            ContinueExecutionService svc = new ContinueExecutionService(
                    repo(jdbc), null, null, AuditService.forJdbc(jdbc, JsonMapper.builder().build()),
                    null, JsonMapper.builder().build(), Clock.systemUTC());
            org.springframework.test.util.ReflectionTestUtils.setField(
                    svc,
                    "completionRecalculationPort",
                    new com.velan.production.execution.api.CompletionRecalculationPort() {
                        @Override
                        public void recalculateForPieces(java.util.Collection<UUID> pieceIds, UUID actorId) {
                            for (UUID pid : pieceIds) {
                                jdbc.update("UPDATE pieces SET status = 'COMPLETED' WHERE id = ?", pid);
                            }
                        }

                        @Override
                        public void recalculateForSizeCards(java.util.Collection<UUID> scIds, UUID actorId) {
                        }
                    });
            svc.execute(new ExceptionExecutionCommand(excId, ExecutionType.CONTINUE, null, null, null, 1L),
                    "k-clast-1", new com.velan.production.shared.security.AuthenticatedUser(ctx.userId(), "pm", List.of("PM"), false));

            JdbcEcrAttentionQueryRepository attRepo = new JdbcEcrAttentionQueryRepository(providerOf(jdbc));
            assertTrue(attRepo.findAttentionItems(0, 50).items().isEmpty());
        });
    }

    @Test
    void continueSkippedByEcrSweep() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "p32_csweep", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            SeedCtx ctx = seedBase(jdbc, "csweep");
            UUID scId = insertSc(jdbc, ctx.userId(), "SC-CSW", "ACTIVE");
            UUID sp = insertScProduct(jdbc, scId, ctx.productId());
            UUID s1 = insertStep(jdbc, scId, sp, 1, ctx.op1Id());
            UUID excId = insertExceptionWithDisp(jdbc, scId, sp, s1, "DECIDED", "CONTINUE", "Sweep must skip CONTINUE");

            ContinueExecutionService svc = new ContinueExecutionService(
                    repo(jdbc), null, null, AuditService.forJdbc(jdbc, JsonMapper.builder().build()),
                    null, JsonMapper.builder().build(), Clock.systemUTC());
            org.springframework.test.util.ReflectionTestUtils.setField(
                    svc,
                    "completionRecalculationPort",
                    new com.velan.production.execution.api.CompletionRecalculationPort() {
                        @Override
                        public void recalculateForPieces(java.util.Collection<UUID> pieceIds, UUID actorId) {
                            for (UUID pid : pieceIds) {
                                jdbc.update("UPDATE pieces SET status = 'COMPLETED' WHERE id = ?", pid);
                            }
                        }

                        @Override
                        public void recalculateForSizeCards(java.util.Collection<UUID> scIds, UUID actorId) {
                        }
                    });
            svc.execute(new ExceptionExecutionCommand(excId, ExecutionType.CONTINUE, null, null, null, 1L),
                    "k-clast-1", new com.velan.production.shared.security.AuthenticatedUser(ctx.userId(), "pm", List.of("PM"), false));

            JdbcEcrOutboxEnqueueRepository enqueueRepo = new JdbcEcrOutboxEnqueueRepository(
                    providerOf(jdbc), new JdbcEcrExceptionPayloadQuery(providerOf(jdbc)),
                    new EcrExceptionPayloadBuilder(), JsonMapper.builder().build(), providerOf(Clock.systemUTC()));
            EcrExceptionEnqueueSweepJob sweep = new EcrExceptionEnqueueSweepJob(
                    providerOf(jdbc), enqueueRepo,
                    new IntegrationProperties(RmProperties.disabledDefaults(), EcrProperties.disabledDefaults()));
            sweep.runOnce();

            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM outbox_events WHERE aggregate_id = ?", Integer.class, excId.toString()));
        });
    }
}
