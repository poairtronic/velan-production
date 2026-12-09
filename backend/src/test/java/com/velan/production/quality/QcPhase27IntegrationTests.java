package com.velan.production.quality;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.velan.production.execution.api.DailyPriorityEntryCompletionPort;
import com.velan.production.execution.api.QcWorklistResponse;
import com.velan.production.execution.api.QcWorklistSummaryResponse;
import com.velan.production.execution.internal.application.DailyPriorityEntryCompletionService;
import com.velan.production.execution.internal.application.WorklistService;
import com.velan.production.execution.internal.infrastructure.JdbcOperatorExecutionRepository;
import com.velan.production.execution.internal.infrastructure.JdbcWorklistRepository;
import com.velan.production.order.api.StepTolerancesReadPort;
import com.velan.production.order.api.ToleranceParameterResponse;
import com.velan.production.quality.api.OpenQcPieceOperationsRequest;
import com.velan.production.quality.api.OpenQcPieceOperationsResponse;
import com.velan.production.quality.api.ReleaseQcPieceOperationsRequest;
import com.velan.production.quality.api.ReleaseQcPieceOperationsResponse;
import com.velan.production.quality.api.SaveQcGridRequest;
import com.velan.production.quality.api.SubmitQcPieceOperationsRequest;
import com.velan.production.quality.api.SubmitQcPieceOperationsResponse;
import com.velan.production.quality.internal.application.QcClaimReleaseService;
import com.velan.production.quality.internal.application.QcExecutionService;
import com.velan.production.quality.internal.application.VendorReturnQcService;
import com.velan.production.quality.internal.infrastructure.JdbcQcExecutionRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ValidationException;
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
import java.time.Instant;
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
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class QcPhase27IntegrationTests {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private record Harness(
            JdbcTemplate jdbc,
            TransactionTemplate tx,
            QcExecutionService qcService,
            QcClaimReleaseService releaseService,
            VendorReturnQcService vendorReturnService,
            WorklistService worklistService,
            UUID sectionId,
            UUID otherSectionId,
            UUID qcUserId,
            UUID qcUser2Id,
            UUID supervisorId,
            UUID operatorId,
            UUID inactiveQcId,
            UUID unitId,
            UUID productId,
            UUID templateId,
            UUID opInHouseId,
            UUID opVendorId,
            UUID opQcKindId,
            UUID vendorId,
            AtomicReference<Map<UUID, List<ToleranceParameterResponse>>> tolerancesRef) {
    }

    private static <T> ObjectProvider<T> providerOf(T instance) {
        return new ObjectProvider<>() {
            @Override public T getObject() { return instance; }
            @Override public T getObject(Object... args) { return instance; }
            @Override public T getIfAvailable() { return instance; }
            @Override public T getIfUnique() { return instance; }
        };
    }

    private Harness createHarness(DataSource ds) {
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));

        PermissionRepository permRepo = new PermissionRepository() {
            @Override public boolean isUserActive(UUID userId) {
                Boolean active = jdbc.queryForObject("SELECT active FROM users WHERE id = ?", Boolean.class, userId);
                return Boolean.TRUE.equals(active);
            }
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

        AtomicReference<Map<UUID, List<ToleranceParameterResponse>>> tolerancesRef = new AtomicReference<>(Map.of());
        StepTolerancesReadPort tolerancesPort = (scProductId) -> List.of();

        JdbcQcExecutionRepository qcRepo = new JdbcQcExecutionRepository(providerOf(jdbc));
        QcExecutionService qcService = new QcExecutionService(
                qcRepo, scopeResolver, idempotencyService, auditService, MAPPER, Clock.systemUTC(),
                tolerancesPort, mem, fileService, props, tx, dpPort);
        QcClaimReleaseService releaseService = new QcClaimReleaseService(
                qcRepo, scopeResolver, permService, idempotencyService, auditService, MAPPER, Clock.systemUTC());
        VendorReturnQcService vendorReturnService = new VendorReturnQcService(qcRepo, auditService);
        WorklistService worklistService = new WorklistService(new JdbcWorklistRepository(providerOf(jdbc)), scopeResolver);

        UUID deptId = UUID.randomUUID();
        UUID sectionId = UUID.randomUUID();
        UUID otherSectionId = UUID.randomUUID();
        jdbc.update("INSERT INTO departments (id, code, name, active) VALUES (?, ?, ?, TRUE)",
                deptId, "D-" + deptId.toString().substring(0, 6), "Dept");
        jdbc.update("INSERT INTO sections (id, code, name, active) VALUES (?, ?, ?, TRUE)",
                sectionId, "SEC-" + sectionId.toString().substring(0, 6), "Section A");
        jdbc.update("INSERT INTO sections (id, code, name, active) VALUES (?, ?, ?, TRUE)",
                otherSectionId, "SEC-" + otherSectionId.toString().substring(0, 6), "Section B");

        UUID qcUserId = createUser(jdbc, "qc1", "QC Inspector 1", "QC", true, List.of(sectionId));
        UUID qcUser2Id = createUser(jdbc, "qc2", "QC Inspector 2", "QC", true, List.of(sectionId));
        UUID supervisorId = createUser(jdbc, "sup1", "Supervisor 1", "PM", true, List.of(sectionId));
        UUID operatorId = createUser(jdbc, "op1", "Operator 1", "OPERATOR", true, List.of(sectionId));
        UUID inactiveQcId = createUser(jdbc, "qc_old", "Inactive QC", "QC", false, List.of(sectionId));

        UUID unitId = UUID.randomUUID();
        jdbc.update("INSERT INTO units (id, code, name, active) VALUES (?, ?, ?, TRUE)",
                unitId, "MM-" + unitId.toString().substring(0, 4), "Millimeter");

        UUID productId = UUID.randomUUID();
        jdbc.update("INSERT INTO products (id, name, active) VALUES (?, ?, TRUE)",
                productId, "Valve Body-" + productId.toString().substring(0, 6));

        UUID templateId = UUID.randomUUID();

        UUID opInHouseId = UUID.randomUUID();
        UUID opVendorId = UUID.randomUUID();
        UUID opQcKindId = UUID.randomUUID();
        jdbc.update("INSERT INTO operations (id, code, name, kind, section_id, active) VALUES (?, ?, ?, 'IN_HOUSE', ?, TRUE)",
                opInHouseId, "OP10-" + opInHouseId.toString().substring(0, 4), "Machining", sectionId);
        jdbc.update("INSERT INTO operations (id, code, name, kind, section_id, active) VALUES (?, ?, ?, 'VENDOR', ?, TRUE)",
                opVendorId, "OP20-" + opVendorId.toString().substring(0, 4), "Plating", sectionId);
        jdbc.update("INSERT INTO operations (id, code, name, kind, section_id, active) VALUES (?, ?, ?, 'QC', ?, TRUE)",
                opQcKindId, "OP30-" + opQcKindId.toString().substring(0, 4), "Final QC", sectionId);

        UUID vendorId = UUID.randomUUID();
        jdbc.update("INSERT INTO vendors (id, code, name, active) VALUES (?, ?, ?, TRUE)",
                vendorId, "VND-" + vendorId.toString().substring(0, 5), "Acme Plating");

        return new Harness(jdbc, tx, qcService, releaseService, vendorReturnService, worklistService,
                sectionId, otherSectionId, qcUserId, qcUser2Id, supervisorId, operatorId, inactiveQcId,
                unitId, productId, templateId, opInHouseId, opVendorId, opQcKindId, vendorId, tolerancesRef);
    }

    private UUID createUser(JdbcTemplate jdbc, String prefix, String name, String roleName, boolean active, List<UUID> sectionIds) {
        UUID userId = UUID.randomUUID();
        UUID roleId = jdbc.queryForObject("SELECT id FROM roles WHERE name = ?", UUID.class, roleName);
        String uname = prefix + "_" + userId.toString().substring(0, 6);
        UUID deptId = UUID.fromString("11111111-1111-4111-8111-111111111001");
        jdbc.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id, active) VALUES (?, ?, ?, 'hash', ?, ?, ?)",
                userId, name, uname, "EMP-" + uname, deptId, active);
        jdbc.update("INSERT INTO user_roles (id, user_id, role_id) VALUES (?, ?, ?)", UUID.randomUUID(), userId, roleId);
        for (UUID secId : sectionIds) {
            jdbc.update("INSERT INTO user_sections (id, user_id, section_id) VALUES (?, ?, ?)", UUID.randomUUID(), userId, secId);
        }
        return userId;
    }

    private record ScFixture(UUID scId, UUID scProductId, UUID step1Id, UUID step2Id, UUID step3Id, UUID paramId, UUID entryId) {
    }

    private ScFixture createSc(Harness h, String scStatus, boolean includeStep3) {
        UUID scId = UUID.randomUUID();
        UUID scProductId = UUID.randomUUID();
        UUID step1Id = UUID.randomUUID();
        UUID step2Id = UUID.randomUUID();
        UUID step3Id = includeStep3 ? UUID.randomUUID() : null;
        UUID paramId = UUID.randomUUID();
        UUID entryId = UUID.randomUUID();

        h.jdbc.update("INSERT INTO sc_headers (id, sc_number, source, status, created_by) VALUES (?, ?, 'MANUAL', ?, ?)",
                scId, "SC-" + scId.toString().substring(0, 8), scStatus, h.supervisorId);
        h.jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 10)",
                scProductId, scId, h.productId);

        h.jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id) VALUES (?, ?, ?, 1, 'OPERATION', ?)",
                step1Id, scId, scProductId, h.opInHouseId);
        h.jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id) VALUES (?, ?, ?, 2, 'OPERATION', ?)",
                step2Id, scId, scProductId, h.opVendorId);
        if (includeStep3) {
            h.jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id) VALUES (?, ?, ?, 3, 'OPERATION', ?)",
                    step3Id, scId, scProductId, h.opInHouseId);
        }

        h.jdbc.update("""
                INSERT INTO sc_product_step_parameters
                  (id, sc_id, sc_product_id, snapshot_step_id, code, name, kind, data_type, param_order, is_optional)
                VALUES (?, ?, ?, ?, 'DIA', 'Diameter', 'DYNAMIC', 'NUMERIC', 1, FALSE)
                """, paramId, scId, scProductId, step2Id);

        h.jdbc.update("""
                INSERT INTO sc_product_dynamic_values
                  (id, sc_id, sc_product_id, snapshot_step_id, step_parameter_id, min_value, max_value, target_value, updated_by)
                VALUES (?, ?, ?, ?, ?, 9.5, 10.5, 10.0, ?)
                """, UUID.randomUUID(), scId, scProductId, step2Id, paramId, h.supervisorId);

        h.tolerancesRef.set(Map.of());

        int nextRank = h.jdbc.queryForObject(
                "SELECT COALESCE(MAX(priority_rank), 0) + 1 FROM daily_priority_entries WHERE priority_date = ? AND operator_id = ?",
                Integer.class, LocalDate.now(), h.operatorId);
        h.jdbc.update("""
                INSERT INTO daily_priority_entries
                  (id, sc_id, sc_product_id, snapshot_step_id, operation_id, operator_id, priority_date, priority_rank, target_quantity, status, created_by)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, 10, 'ACTIVE', ?)
                """, entryId, scId, scProductId, step1Id, h.opInHouseId, h.operatorId, LocalDate.now(), nextRank, h.supervisorId);

        return new ScFixture(scId, scProductId, step1Id, step2Id, step3Id, paramId, entryId);
    }

    private UUID createPieceWithOps(Harness h, ScFixture sc, String pieceStatus, String op1Status, String op2Status, String op3Status) {
        UUID pieceId = UUID.randomUUID();
        int serialNo = Math.abs(pieceId.hashCode() % 100000) + 1;
        h.jdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status) VALUES (?, ?, ?, ?, ?, ?)",
                pieceId, sc.scId, sc.scProductId, serialNo, "SN-" + serialNo, pieceStatus);
        if (op1Status != null) {
            h.jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) VALUES (?, ?, ?, ?, 1, ?)",
                    UUID.randomUUID(), sc.scId, pieceId, sc.step1Id, op1Status);
        }
        if (op2Status != null) {
            h.jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) VALUES (?, ?, ?, ?, 1, ?)",
                    UUID.randomUUID(), sc.scId, pieceId, sc.step2Id, op2Status);
        }
        if (op3Status != null && sc.step3Id != null) {
            h.jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) VALUES (?, ?, ?, ?, 1, ?)",
                    UUID.randomUUID(), sc.scId, pieceId, sc.step3Id, op3Status);
        }
        return pieceId;
    }

    private UUID findOpId(Harness h, UUID pieceId, UUID stepId) {
        return h.jdbc.queryForObject(
                "SELECT id FROM piece_operations WHERE piece_id = ? AND snapshot_step_id = ?",
                UUID.class, pieceId, stepId);
    }

    private UUID createTracker(Harness h, UUID scId, String status, String dcNumber) {
        UUID trackerId = UUID.randomUUID();
        h.jdbc.update("""
                INSERT INTO vendor_dc_trackers (id, sc_id, vendor_id, dc_number, quantity_sent, status)
                VALUES (?, ?, ?, ?, 10, ?)
                """, trackerId, scId, h.vendorId, dcNumber, status);
        return trackerId;
    }

    private AuthenticatedUser qcActor(UUID id) {
        return new AuthenticatedUser(id, "qc", List.of("QC"), true);
    }

    private AuthenticatedUser supActor(UUID id) {
        return new AuthenticatedUser(id, "sup", List.of("PM"), true);
    }

    @Test
    void part1_1_markReturned_validAndRejectedCases() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p27_gate", (conn, schema) -> {
            Harness h = createHarness(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            ScFixture sc = createSc(h, "ACTIVE", false);
            UUID p1 = createPieceWithOps(h, sc, "IN_PRODUCTION", "PASSED", "PENDING", null);
            UUID p2 = createPieceWithOps(h, sc, "IN_PRODUCTION", "PASSED", "PENDING", null);
            UUID op1 = findOpId(h, p1, sc.step1Id);
            UUID op2 = findOpId(h, p1, sc.step2Id);
            UUID op2b = findOpId(h, p2, sc.step2Id);

            UUID receivedTracker = createTracker(h, sc.scId, "RECEIVED", "DC-REC-1");
            UUID partialTracker = createTracker(h, sc.scId, "PARTIAL", "DC-PAR-1");
            UUID notReceivedTracker = createTracker(h, sc.scId, "NOT_RECEIVED", "DC-NR-1");

            assertThrows(BusinessRuleException.class, () -> h.vendorReturnService.markReturned(List.of(op2), "RM", h.supervisorId, Instant.now()));
            assertEquals("PENDING", h.jdbc.queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, op2));

            h.jdbc.update("UPDATE piece_operations SET vendor_dc_tracker_id = ? WHERE id = ?", notReceivedTracker, op2);
            assertThrows(BusinessRuleException.class, () -> h.vendorReturnService.markReturned(List.of(op2), "RM", h.supervisorId, Instant.now()));
            assertEquals("PENDING", h.jdbc.queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, op2));

            h.jdbc.update("UPDATE piece_operations SET vendor_dc_tracker_id = ? WHERE id = ?", receivedTracker, op1);
            assertThrows(BusinessRuleException.class, () -> h.vendorReturnService.markReturned(List.of(op1), "RM", h.supervisorId, Instant.now()));

            Instant t1 = Instant.parse("2026-12-09T03:00:00Z");
            h.jdbc.update("UPDATE piece_operations SET vendor_dc_tracker_id = ? WHERE id = ?", receivedTracker, op2);
            h.jdbc.update("UPDATE piece_operations SET vendor_dc_tracker_id = ? WHERE id = ?", partialTracker, op2b);

            h.vendorReturnService.markReturned(List.of(op2, op2b), "RM_GRN", h.supervisorId, t1);

            assertEquals("QC_PENDING", h.jdbc.queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, op2));
            assertEquals("QC_PENDING", h.jdbc.queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, op2b));
            assertEquals(t1, h.jdbc.queryForObject("SELECT submitted_at FROM piece_operations WHERE id = ?", Instant.class, op2));
            Integer events = h.jdbc.queryForObject("SELECT COUNT(*) FROM piece_events WHERE piece_id = ? AND event_type = 'VENDOR_RETURNED_FOR_QC'", Integer.class, p1);
            assertEquals(1, events);

            assertThrows(BusinessRuleException.class, () -> h.vendorReturnService.markReturned(List.of(op2), "RM_GRN", h.supervisorId, t1));
        });
    }

    @Test
    void part1_2_manualRoutePreconditions() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p27_gate", (conn, schema) -> {
            Harness h = createHarness(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            AuthenticatedUser qc = qcActor(h.qcUserId);
            ScFixture sc = createSc(h, "ACTIVE", false);

            UUID pPassed = createPieceWithOps(h, sc, "IN_PRODUCTION", "PASSED", "PENDING", null);
            UUID pReadyPrev = createPieceWithOps(h, sc, "IN_PRODUCTION", "READY", "PENDING", null);
            UUID pAwaitMat = createPieceWithOps(h, sc, "AWAITING_MATERIAL", "PASSED", "PENDING", null);
            UUID pOnHold = createPieceWithOps(h, sc, "ON_HOLD_QC_FAILED", "PASSED", "PENDING", null);

            UUID opPassed = findOpId(h, pPassed, sc.step2Id);
            UUID opReadyPrev = findOpId(h, pReadyPrev, sc.step2Id);
            UUID opAwaitMat = findOpId(h, pAwaitMat, sc.step2Id);
            UUID opOnHold = findOpId(h, pOnHold, sc.step2Id);

            assertThrows(BusinessRuleException.class, () -> h.qcService.open(
                    new OpenQcPieceOperationsRequest(sc.scProductId, sc.step2Id, List.of(opReadyPrev)), "m-1", qc));
            assertThrows(BusinessRuleException.class, () -> h.qcService.open(
                    new OpenQcPieceOperationsRequest(sc.scProductId, sc.step2Id, List.of(opAwaitMat)), "m-2", qc));
            assertThrows(BusinessRuleException.class, () -> h.qcService.open(
                    new OpenQcPieceOperationsRequest(sc.scProductId, sc.step2Id, List.of(opOnHold)), "m-3", qc));

            OpenQcPieceOperationsResponse resp = h.qcService.open(
                    new OpenQcPieceOperationsRequest(sc.scProductId, sc.step2Id, List.of(opPassed)), "m-ok", qc);
            assertEquals(1, resp.openedCount());
            assertEquals("QC_IN_PROGRESS", h.jdbc.queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, opPassed));

            ScFixture draftSc = createSc(h, "DRAFT_INTAKE", false);
            UUID pDraft = createPieceWithOps(h, draftSc, "IN_PRODUCTION", "PASSED", "PENDING", null);
            UUID opDraft = findOpId(h, pDraft, draftSc.step2Id);
            assertThrows(BusinessRuleException.class, () -> h.qcService.open(
                    new OpenQcPieceOperationsRequest(draftSc.scProductId, draftSc.step2Id, List.of(opDraft)), "m-draft", qc));
        });
    }

    @Test
    void part1_3_fullVendorFlowBothRoutesPassAndFail() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p27_gate", (conn, schema) -> {
            Harness h = createHarness(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            AuthenticatedUser qc = qcActor(h.qcUserId);
            ScFixture sc = createSc(h, "ACTIVE", true);

            UUID pRm = createPieceWithOps(h, sc, "IN_PRODUCTION", "PASSED", "PENDING", "PENDING");
            UUID opRm = findOpId(h, pRm, sc.step2Id);
            UUID tracker = createTracker(h, sc.scId, "RECEIVED", "DC-FLOW-1");
            h.jdbc.update("UPDATE piece_operations SET vendor_dc_tracker_id = ? WHERE id = ?", tracker, opRm);
            Instant rmReturnTime = Instant.parse("2026-12-09T02:00:00Z");
            h.vendorReturnService.markReturned(List.of(opRm), "RM", h.supervisorId, rmReturnTime);

            UUID pMan = createPieceWithOps(h, sc, "IN_PRODUCTION", "PASSED", "PENDING", "PASSED");
            UUID opMan = findOpId(h, pMan, sc.step2Id);

            UUID pFail = createPieceWithOps(h, sc, "IN_PRODUCTION", "PASSED", "PENDING", "PENDING");
            UUID opFail = findOpId(h, pFail, sc.step2Id);

            h.qcService.open(new OpenQcPieceOperationsRequest(sc.scProductId, sc.step2Id, List.of(opRm, opMan, opFail)), "flow-open", qc);

            h.qcService.saveGrid(new SaveQcGridRequest(
                    sc.scProductId, sc.step2Id, List.of(
                            new SaveQcGridRequest.RowInput(opRm, 2L, List.of(new SaveQcGridRequest.CellInput(sc.paramId, MAPPER.valueToTree(10.0)))),
                            new SaveQcGridRequest.RowInput(opMan, 1L, List.of(new SaveQcGridRequest.CellInput(sc.paramId, MAPPER.valueToTree(10.0)))),
                            new SaveQcGridRequest.RowInput(opFail, 1L, List.of(new SaveQcGridRequest.CellInput(sc.paramId, MAPPER.valueToTree(12.0))))
                    )), qc);

            SubmitQcPieceOperationsResponse passResp = h.qcService.submit(new SubmitQcPieceOperationsRequest(
                    sc.scProductId, sc.step2Id, List.of(
                            new SubmitQcPieceOperationsRequest.SubmitRowRef(opRm, 3L),
                            new SubmitQcPieceOperationsRequest.SubmitRowRef(opMan, 2L))), "flow-sub-pass", qc);
            assertEquals(2, passResp.submittedCount());

            assertEquals("READY", h.jdbc.queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, findOpId(h, pRm, sc.step3Id)));
            assertEquals(rmReturnTime, h.jdbc.queryForObject("SELECT submitted_at FROM piece_operations WHERE id = ?", Instant.class, opRm));

            assertEquals("COMPLETED", h.jdbc.queryForObject("SELECT status FROM pieces WHERE id = ?", String.class, pMan));
            assertNotNull(h.jdbc.queryForObject("SELECT submitted_at FROM piece_operations WHERE id = ?", Instant.class, opMan));

            h.qcService.submit(new SubmitQcPieceOperationsRequest(
                    sc.scProductId, sc.step2Id, List.of(new SubmitQcPieceOperationsRequest.SubmitRowRef(opFail, 2L))), "flow-sub-fail", qc);
            assertEquals("FAILED", h.jdbc.queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, opFail));
            assertEquals("ON_HOLD_QC_FAILED", h.jdbc.queryForObject("SELECT status FROM pieces WHERE id = ?", String.class, pFail));
            assertEquals("ACTIVE", h.jdbc.queryForObject("SELECT status FROM daily_priority_entries WHERE id = ?", String.class, sc.entryId));
        });
    }

    @Test
    void part1_4_claimReleaseAllKindsValidationAuthAndIdempotency() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p27_gate", (conn, schema) -> {
            Harness h = createHarness(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            AuthenticatedUser qc1 = qcActor(h.qcUserId);
            AuthenticatedUser qc2 = qcActor(h.qcUser2Id);
            AuthenticatedUser sup = supActor(h.supervisorId);

            ScFixture sc = createSc(h, "ACTIVE", false);
            UUID pMan = createPieceWithOps(h, sc, "IN_PRODUCTION", "PASSED", "PENDING", null);
            UUID opMan = findOpId(h, pMan, sc.step2Id);

            h.qcService.open(new OpenQcPieceOperationsRequest(sc.scProductId, sc.step2Id, List.of(opMan)), "rel-open", qc1);
            h.qcService.saveGrid(new SaveQcGridRequest(sc.scProductId, sc.step2Id,
                    List.of(new SaveQcGridRequest.RowInput(opMan, 1L,
                            List.of(new SaveQcGridRequest.CellInput(sc.paramId, MAPPER.valueToTree(10.0)))))), qc1);

            assertThrows(ValidationException.class, () -> h.releaseService.release(
                    new ReleaseQcPieceOperationsRequest(sc.scProductId, sc.step2Id, List.of(opMan), "short"), "rel-1", qc1));

            assertThrows(AccessDeniedException.class, () -> h.releaseService.release(
                    new ReleaseQcPieceOperationsRequest(sc.scProductId, sc.step2Id, List.of(opMan), "Valid reason > 10 chars"), "rel-2", qc2));

            ReleaseQcPieceOperationsResponse relResp = h.releaseService.release(
                    new ReleaseQcPieceOperationsRequest(sc.scProductId, sc.step2Id, List.of(opMan), "Shift handover release"), "rel-ok", qc1);
            assertEquals(1, relResp.releasedCount());
            assertEquals("PENDING", h.jdbc.queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, opMan));
            assertNull(h.jdbc.queryForObject("SELECT qc_started_by FROM piece_operations WHERE id = ?", UUID.class, opMan));
            assertEquals(0, h.jdbc.queryForObject("SELECT COUNT(*) FROM measurement_values WHERE piece_operation_id = ?", Integer.class, opMan));
            assertEquals("SCHEDULED", h.jdbc.queryForObject("SELECT decision FROM qc_inspections WHERE piece_operation_id = ?", String.class, opMan));
            assertTrue(h.jdbc.queryForObject("SELECT COUNT(*) FROM audit_logs WHERE action = 'STATUS_CHANGE'", Integer.class) >= 1);

            ReleaseQcPieceOperationsResponse replay = h.releaseService.release(
                    new ReleaseQcPieceOperationsRequest(sc.scProductId, sc.step2Id, List.of(opMan), "Shift handover release"), "rel-ok", qc1);
            assertEquals(relResp, replay);

            UUID pIn = createPieceWithOps(h, sc, "IN_PRODUCTION", "QC_PENDING", null, null);
            UUID opIn = findOpId(h, pIn, sc.step1Id);
            h.qcService.open(new OpenQcPieceOperationsRequest(sc.scProductId, sc.step1Id, List.of(opIn)), "rel-in-open", qc1);
            ReleaseQcPieceOperationsResponse supResp = h.releaseService.release(
                    new ReleaseQcPieceOperationsRequest(sc.scProductId, sc.step1Id, List.of(opIn), "Supervisor release"), "rel-sup", sup);
            assertEquals("QC_PENDING", supResp.items().get(0).status());
        });
    }

    @Test
    void part1_5_independenceInHouseBlockedVendorAndQcAllowed() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p27_gate", (conn, schema) -> {
            Harness h = createHarness(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            AuthenticatedUser opUser = qcActor(h.operatorId);
            UUID qcRoleId = h.jdbc.queryForObject("SELECT id FROM roles WHERE name = 'QC'", UUID.class);
            h.jdbc.update("UPDATE user_roles SET role_id = ? WHERE user_id = ?", qcRoleId, h.operatorId);

            ScFixture sc = createSc(h, "ACTIVE", false);
            UUID p1 = createPieceWithOps(h, sc, "IN_PRODUCTION", "QC_PENDING", "PENDING", null);
            UUID opIn = findOpId(h, p1, sc.step1Id);
            h.jdbc.update("""
                    INSERT INTO operator_values
                      (id, sc_id, piece_id, piece_operation_id, snapshot_step_id, step_parameter_id, status, val_numeric, judged_target, result, submitted_by, submitted_at)
                    VALUES (?, ?, ?, ?, ?, ?, 'SUBMITTED', 10.0, 10.0, 'PASS', ?, now())
                    """, UUID.randomUUID(), sc.scId, p1, opIn, sc.step1Id, sc.paramId, h.operatorId);

            assertThrows(BusinessRuleException.class, () -> h.qcService.open(
                    new OpenQcPieceOperationsRequest(sc.scProductId, sc.step1Id, List.of(opIn)), "ind-1", opUser));

            h.jdbc.update("UPDATE piece_operations SET status = 'PASSED' WHERE id = ?", opIn);
            UUID opVnd = findOpId(h, p1, sc.step2Id);
            OpenQcPieceOperationsResponse vndResp = h.qcService.open(
                    new OpenQcPieceOperationsRequest(sc.scProductId, sc.step2Id, List.of(opVnd)), "ind-2", opUser);
            assertEquals(1, vndResp.openedCount());
        });
    }

    @Test
    void part1_6_worklistAndSummaryEnrichmentAndSectionScope() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p27_gate", (conn, schema) -> {
            Harness h = createHarness(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            AuthenticatedUser qc = qcActor(h.qcUserId);
            AuthenticatedUser otherSecQc = qcActor(
                    createUser(h.jdbc, "qc_other", "Other QC", "QC", true, List.of(h.otherSectionId)));

            ScFixture sc = createSc(h, "ACTIVE", false);
            createPieceWithOps(h, sc, "IN_PRODUCTION", "PASSED", "PENDING", null);
            createPieceWithOps(h, sc, "IN_PRODUCTION", "READY", "PENDING", null);
            UUID pClaimed = createPieceWithOps(h, sc, "IN_PRODUCTION", "PASSED", "QC_IN_PROGRESS", null);
            h.jdbc.update("UPDATE piece_operations SET qc_started_by = ?, qc_started_at = now() WHERE id = ?",
                    h.inactiveQcId, findOpId(h, pClaimed, sc.step2Id));

            QcWorklistResponse wl = h.worklistService.qcWorklist(null, sc.scId, null, null, null, 0, 50, qc);
            assertEquals(2, wl.items().size());
            assertTrue(wl.items().stream().anyMatch(i -> "MANUAL".equals(i.qcRoute()) && "VENDOR".equals(i.operationKind())));
            assertTrue(wl.items().stream().anyMatch(i -> i.qcStartedByInactive() && "Inactive QC".equals(i.qcStartedByName())));

            QcWorklistSummaryResponse sum = h.worklistService.qcSummary(null, qc);
            assertTrue(sum.items().stream().anyMatch(s -> s.inactiveClaimCount() >= 1));

            QcWorklistResponse otherWl = h.worklistService.qcWorklist(null, sc.scId, null, null, null, 0, 50, otherSecQc);
            assertEquals(0, otherWl.items().size());
        });
    }

    @Test
    void part1_7_raceTests() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p27_gate", (conn, schema) -> {
            Harness h = createHarness(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            AuthenticatedUser qc1 = qcActor(h.qcUserId);
            AuthenticatedUser qc2 = qcActor(h.qcUser2Id);
            ScFixture sc = createSc(h, "ACTIVE", false);

            UUID p1 = createPieceWithOps(h, sc, "IN_PRODUCTION", "PASSED", "PENDING", null);
            UUID op1 = findOpId(h, p1, sc.step2Id);
            List<Integer> outcomes1 = runConcurrent(
                    () -> { h.qcService.open(new OpenQcPieceOperationsRequest(sc.scProductId, sc.step2Id, List.of(op1)), "r1-a", qc1); return 200; },
                    () -> { h.qcService.open(new OpenQcPieceOperationsRequest(sc.scProductId, sc.step2Id, List.of(op1)), "r1-b", qc2); return 200; });
            assertTrue(outcomes1.contains(200) && outcomes1.contains(409), "Expected one 200 and one 409: " + outcomes1);

            UUID p2 = createPieceWithOps(h, sc, "IN_PRODUCTION", "PASSED", "PENDING", null);
            UUID op2 = findOpId(h, p2, sc.step2Id);
            h.qcService.open(new OpenQcPieceOperationsRequest(sc.scProductId, sc.step2Id, List.of(op2)), "r2-open", qc1);
            h.qcService.saveGrid(new SaveQcGridRequest(sc.scProductId, sc.step2Id,
                    List.of(new SaveQcGridRequest.RowInput(op2, 1L,
                            List.of(new SaveQcGridRequest.CellInput(sc.paramId, MAPPER.valueToTree(10.0)))))), qc1);
            List<Integer> outcomes2 = runConcurrent(
                    () -> h.tx.execute(s -> { h.releaseService.release(new ReleaseQcPieceOperationsRequest(sc.scProductId, sc.step2Id, List.of(op2), "Concurrent release"), "r2-rel", qc1); return 200; }),
                    () -> { h.qcService.submit(new SubmitQcPieceOperationsRequest(sc.scProductId, sc.step2Id, List.of(new SubmitQcPieceOperationsRequest.SubmitRowRef(op2, 2L))), "r2-sub", qc1); return 200; });
            assertEquals(1, outcomes2.stream().filter(c -> c == 200).count(), "Exactly one of release/submit must succeed: " + outcomes2);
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
        } catch (BusinessRuleException e) {
            return 422;
        } catch (Exception e) {
            return 500;
        }
    }

}
