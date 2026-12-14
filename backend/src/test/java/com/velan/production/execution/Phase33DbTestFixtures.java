package com.velan.production.execution;

import com.velan.production.execution.internal.application.DailyPriorityEntryCompletionService;
import com.velan.production.execution.internal.application.OperationAddService;
import com.velan.production.execution.internal.application.OperationBypassService;
import com.velan.production.execution.internal.application.OperationReopenService;
import com.velan.production.execution.internal.application.OperationResequenceService;
import com.velan.production.execution.internal.infrastructure.JdbcOperationControlRepository;
import com.velan.production.execution.internal.infrastructure.JdbcOperatorExecutionRepository;
import com.velan.production.quality.internal.infrastructure.JdbcQcExecutionRepository;
import com.velan.production.quality.internal.infrastructure.QcPieceOperationProgressionAdapter;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.idempotency.IdempotencyProperties;
import com.velan.production.shared.idempotency.IdempotencyService;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionRepository;
import com.velan.production.shared.security.PermissionService;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

final class Phase33DbTestFixtures {

    static final UUID DEPT_ID = UUID.fromString("11111111-1111-4111-8111-111111111001");
    static final Instant NOW = Instant.parse("2026-12-11T12:00:00Z");
    static final Clock FIXED_CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private Phase33DbTestFixtures() {
    }

    static <T> ObjectProvider<T> providerOf(T instance) {
        return new ObjectProvider<>() {
            @Override public T getObject() { return instance; }
            @Override public T getObject(Object... args) { return instance; }
            @Override public T getIfAvailable() { return instance; }
            @Override public T getIfUnique() { return instance; }
        };
    }

    static PlatformTransactionManager txManager(DataSource ds) {
        return new DataSourceTransactionManager(ds);
    }

    static AuditService auditService(JdbcTemplate jdbc) {
        return AuditService.forJdbc(jdbc, JsonMapper.builder().build());
    }

    static IdempotencyService idempotencyService(JdbcTemplate jdbc, PlatformTransactionManager txManager) {
        return new IdempotencyService(jdbc, new IdempotencyProperties(Duration.ofHours(24)));
    }

    static PermissionService allowAllPmPermissions() {
        return new PermissionService(new PermissionRepository() {
            @Override public Map<String, String> findUserOverrides(UUID userId) { return Map.of(); }
            @Override public Set<String> findRolePermissions(UUID userId) { return Set.of("OPERATION_CONTROL"); }
            @Override public Set<String> findAllCandidatePermissionCodes() { return Set.of("OPERATION_CONTROL"); }
            @Override public Set<UUID> findUserSections(UUID userId) { return Set.of(); }
            @Override public boolean isUserActive(UUID userId) { return true; }
        }) {
            @Override public boolean has(String permissionCode) { return true; }
        };
    }

    static JdbcOperationControlRepository opControlRepo(DataSource ds, JdbcTemplate jdbc) {
        ObjectMapper mapper = JsonMapper.builder().build();
        JdbcQcExecutionRepository qcRepo = new JdbcQcExecutionRepository(providerOf(jdbc));
        return new JdbcOperationControlRepository(
                jdbc, new QcPieceOperationProgressionAdapter(qcRepo), mapper);
    }

    static OperationBypassService bypassService(DataSource ds, JdbcTemplate jdbc, PlatformTransactionManager tx) {
        JdbcOperatorExecutionRepository opExecRepo = new JdbcOperatorExecutionRepository(providerOf(jdbc));
        OperationBypassService svc = new OperationBypassService(
                opControlRepo(ds, jdbc),
                auditService(jdbc),
                new DailyPriorityEntryCompletionService(opExecRepo),
                allowAllPmPermissions(),
                idempotencyService(jdbc, tx),
                JsonMapper.builder().build(),
                FIXED_CLOCK);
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
        return svc;
    }

    static OperationReopenService reopenService(DataSource ds, JdbcTemplate jdbc, PlatformTransactionManager tx) {
        return new OperationReopenService(
                opControlRepo(ds, jdbc),
                auditService(jdbc),
                allowAllPmPermissions(),
                idempotencyService(jdbc, tx),
                JsonMapper.builder().build(),
                FIXED_CLOCK);
    }

    static OperationAddService addService(DataSource ds, JdbcTemplate jdbc, PlatformTransactionManager tx) {
        return new OperationAddService(
                opControlRepo(ds, jdbc),
                auditService(jdbc),
                allowAllPmPermissions(),
                idempotencyService(jdbc, tx),
                JsonMapper.builder().build(),
                FIXED_CLOCK);
    }

    static OperationResequenceService resequenceService(DataSource ds, JdbcTemplate jdbc, PlatformTransactionManager tx) {
        return new OperationResequenceService(
                opControlRepo(ds, jdbc),
                auditService(jdbc),
                allowAllPmPermissions(),
                idempotencyService(jdbc, tx),
                JsonMapper.builder().build(),
                FIXED_CLOCK);
    }

    static AuthenticatedUser pmActor(UUID userId) {
        return new AuthenticatedUser(userId, "pm@velan.test", List.of("PM"), false);
    }

    static UUID seedUser(JdbcTemplate jdbc, UUID sectionId, String tag) {
        UUID userId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO users (id, name, login, password_hash, employee_id, department_id) VALUES (?, ?, ?, 'h', ?, ?)",
                userId, "User " + tag, "u." + tag, "E-" + tag, DEPT_ID);
        if (sectionId != null) {
            jdbc.update("INSERT INTO user_sections (id, user_id, section_id) VALUES (?, ?, ?)",
                    UUID.randomUUID(), userId, sectionId);
        }
        return userId;
    }

    static UUID seedSection(JdbcTemplate jdbc, String tag) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, ?, ?)", id, "S-" + tag, "Sec " + tag);
        return id;
    }

    static UUID seedOperation(JdbcTemplate jdbc, UUID sectionId, String code, String kind) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO operations (id, code, name, section_id, kind, active) VALUES (?, ?, ?, ?, ?, TRUE)",
                id, code, code, sectionId, kind);
        return id;
    }

    static UUID seedStaticParamForOp(JdbcTemplate jdbc, UUID opId, String code) {
        UUID paramId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO parameters (id, code, name, kind, data_type, is_optional) VALUES (?, ?, ?, 'STATIC', 'YES_NO', FALSE)",
                paramId, code, code);
        jdbc.update(
                "INSERT INTO operation_parameters (id, operation_id, parameter_id, position) VALUES (?, ?, ?, 1)",
                UUID.randomUUID(), opId, paramId);
        return paramId;
    }

    static UUID seedDynamicParamForOp(JdbcTemplate jdbc, UUID opId, String code) {
        UUID paramId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO parameters (id, code, name, kind, data_type, is_optional) VALUES (?, ?, ?, 'DYNAMIC', 'NUMERIC', FALSE)",
                paramId, code, code);
        jdbc.update(
                "INSERT INTO operation_parameters (id, operation_id, parameter_id, position) VALUES (?, ?, ?, 1)",
                UUID.randomUUID(), opId, paramId);
        return paramId;
    }

    static UUID seedSc(JdbcTemplate jdbc, UUID userId, String scNum, String status) {
        UUID scId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO sc_headers (id, sc_number, source, status, created_by) VALUES (?, ?, 'MANUAL', ?, ?)",
                scId, scNum, status, userId);
        return scId;
    }

    static UUID seedScProduct(JdbcTemplate jdbc, UUID scId, String name, int qty) {
        UUID prodId = UUID.randomUUID();
        jdbc.update("INSERT INTO products (id, name) VALUES (?, ?)", prodId, name);
        UUID scProdId = UUID.randomUUID();
        jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, ?)",
                scProdId, scId, prodId, qty);
        return scProdId;
    }

    static UUID seedStep(JdbcTemplate jdbc, UUID scId, UUID scProdId, int order, UUID opId, boolean extra, UUID scopedPieceId) {
        UUID stepId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id, is_extra_process, scoped_piece_id) VALUES (?, ?, ?, ?, 'OPERATION', ?, ?, ?)",
                stepId, scId, scProdId, order, opId, extra, scopedPieceId);
        return stepId;
    }

    static UUID seedPiece(JdbcTemplate jdbc, UUID scId, UUID scProdId, int serialNo, String status) {
        UUID pieceId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status) VALUES (?, ?, ?, ?, ?, ?)",
                pieceId, scId, scProdId, serialNo, "SC/" + serialNo + "/" + pieceId.toString().substring(0, 6), status);
        return pieceId;
    }

    static UUID seedPieceOp(JdbcTemplate jdbc, UUID scId, UUID pieceId, UUID stepId, int attemptNo, String status) {
        UUID opId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) VALUES (?, ?, ?, ?, ?, ?)",
                opId, scId, pieceId, stepId, attemptNo, status);
        return opId;
    }
}
