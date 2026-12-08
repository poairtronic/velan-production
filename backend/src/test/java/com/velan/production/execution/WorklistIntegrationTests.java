package com.velan.production.execution;

import com.velan.production.execution.api.AddDailyPriorityRequest;
import com.velan.production.execution.api.OperatorWorklistResponse;
import com.velan.production.execution.api.PmBoardPiecesResponse;
import com.velan.production.execution.api.PmSectionBoardResponse;
import com.velan.production.execution.api.QcWorklistResponse;
import com.velan.production.execution.api.ReassignDailyPriorityRequest;
import com.velan.production.execution.api.ReassignFromInactiveRequest;
import com.velan.production.execution.internal.application.DailyPriorityService;
import com.velan.production.execution.internal.application.WorklistService;
import com.velan.production.execution.internal.infrastructure.JdbcDailyPriorityRepository;
import com.velan.production.execution.internal.infrastructure.JdbcWorklistRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.idempotency.IdempotencyProperties;
import com.velan.production.shared.idempotency.IdempotencyService;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionRepository;
import com.velan.production.shared.security.PermissionService;
import com.velan.production.shared.security.SectionScopeResolver;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Phase 24.4 Neon gate integration tests for Worklists, PM Board, RBAC, and 20x30 performance.
 */
class WorklistIntegrationTests {

    private static final UUID DEPT_ID = UUID.fromString("11111111-1111-4111-8111-111111111001");

    @Test
    void worklist_functional_and_rbac_scenarios() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p24_wl_gate", (conn, schema) -> {
            AtomicInteger sqlCount = new AtomicInteger();
            DataSource rawDs = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            DataSource countingDs = wrapCountingDataSource(rawDs, sqlCount);
            JdbcTemplate jdbc = new JdbcTemplate(countingDs);

            PermissionRepository permRepo = new PermissionRepository() {
                @Override public boolean isUserActive(UUID userId) { return true; }
                @Override public Set<String> findRolePermissions(UUID userId) {
                    return new HashSet<>(jdbc.queryForList(
                            "SELECT rp.permission FROM user_roles ur JOIN role_permissions rp ON rp.role_id = ur.role_id WHERE ur.user_id = ?",
                            String.class, userId));
                }
                @Override public Map<String, String> findUserOverrides(UUID userId) {
                    Map<String, String> map = new HashMap<>();
                    jdbc.query("SELECT permission, effect FROM user_permission_overrides WHERE user_id = ?",
                            rs -> { map.put(rs.getString(1), rs.getString(2)); }, userId);
                    return map;
                }
                @Override public Set<UUID> findUserSections(UUID userId) {
                    return new HashSet<>(jdbc.queryForList(
                            "SELECT section_id FROM user_sections WHERE user_id = ?", UUID.class, userId));
                }
            };
            SectionScopeResolver scopeResolver = new SectionScopeResolver(permRepo);
            WorklistService worklistService = new WorklistService(
                    new JdbcWorklistRepository(providerOf(jdbc)), scopeResolver);

            UUID pmId = seedUser(jdbc, "PM WL", "pm_wl", "PM");
            UUID op1Id = seedUser(jdbc, "Op1 WL", "op1_wl", "OPERATOR");
            UUID op2Id = seedUser(jdbc, "Op2 WL", "op2_wl", "OPERATOR");
            UUID opInactiveId = seedUser(jdbc, "OpInact WL", "op_inact_wl", "OPERATOR");
            jdbc.update("UPDATE users SET active = FALSE WHERE id = ?", opInactiveId);
            UUID qcSec1Id = seedUser(jdbc, "QC1 WL", "qc1_wl", "QC");
            UUID qcNoSecId = seedUser(jdbc, "QC0 WL", "qc0_wl", "QC");
            UUID mgmtId = seedUser(jdbc, "Mgmt WL", "mgmt_wl", "MANAGEMENT");
            UUID designerId = seedUser(jdbc, "Des WL", "des_wl", "DESIGNER");

            AuthenticatedUser pmActor = new AuthenticatedUser(pmId, "pm_wl", List.of("PM"), false);
            AuthenticatedUser op1Actor = new AuthenticatedUser(op1Id, "op1_wl", List.of("OPERATOR"), false);
            AuthenticatedUser qc1Actor = new AuthenticatedUser(qcSec1Id, "qc1_wl", List.of("QC"), false);
            AuthenticatedUser qc0Actor = new AuthenticatedUser(qcNoSecId, "qc0_wl", List.of("QC"), false);
            AuthenticatedUser mgmtActor = new AuthenticatedUser(mgmtId, "mgmt_wl", List.of("MANAGEMENT"), false);

            UUID sec1Id = UUID.randomUUID();
            UUID sec2Id = UUID.randomUUID();
            jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, 'WL-S1', 'Section 1')", sec1Id);
            jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, 'WL-S2', 'Section 2')", sec2Id);
            jdbc.update("INSERT INTO user_sections (id, user_id, section_id) VALUES (?, ?, ?)", UUID.randomUUID(), op1Id, sec1Id);
            jdbc.update("INSERT INTO user_sections (id, user_id, section_id) VALUES (?, ?, ?)", UUID.randomUUID(), op2Id, sec1Id);
            jdbc.update("INSERT INTO user_sections (id, user_id, section_id) VALUES (?, ?, ?)", UUID.randomUUID(), opInactiveId, sec1Id);
            jdbc.update("INSERT INTO user_sections (id, user_id, section_id) VALUES (?, ?, ?)", UUID.randomUUID(), qcSec1Id, sec1Id);

            UUID opTurnId = UUID.randomUUID();
            UUID opGrindId = UUID.randomUUID();
            UUID opVendorId = UUID.randomUUID();
            jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, 'WL-TURN', 'Turn', ?, 'IN_HOUSE')", opTurnId, sec1Id);
            jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, 'WL-GRIND', 'Grind', ?, 'IN_HOUSE')", opGrindId, sec2Id);
            jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, 'WL-VEND', 'Plate', ?, 'VENDOR')", opVendorId, sec1Id);

            UUID sc1Id = UUID.randomUUID();
            UUID sc2Id = UUID.randomUUID();
            UUID p1 = seedProduct(jdbc, "WL-P1");
            UUID p2 = seedProduct(jdbc, "WL-P2");
            UUID p3 = seedProduct(jdbc, "WL-P3");
            UUID p4 = seedProduct(jdbc, "WL-P4");

            // SC1 older: step1 (READY, OPENED, QC_PENDING, PASSED), step2 (QC_IN_PROGRESS in sec2), step3 (VENDOR QC_PENDING excluded)
            seedActiveSc(jdbc, pmId, sc1Id, "SC-WL-1");
            UUID scp1 = addScProduct(jdbc, sc1Id, p1, 4);
            UUID step1 = addStep(jdbc, sc1Id, scp1, 1, opTurnId);
            insertPieceAndOp(jdbc, sc1Id, scp1, "SC-WL-1/P1/1", 1, "IN_PRODUCTION", step1, "READY");
            insertPieceAndOp(jdbc, sc1Id, scp1, "SC-WL-1/P1/2", 2, "IN_PRODUCTION", step1, "OPENED");
            insertPieceAndOp(jdbc, sc1Id, scp1, "SC-WL-1/P1/3", 3, "IN_PRODUCTION", step1, "QC_PENDING");
            insertPieceAndOp(jdbc, sc1Id, scp1, "SC-WL-1/P1/4", 4, "IN_PRODUCTION", step1, "PASSED");

            UUID scp2 = addScProduct(jdbc, sc1Id, p2, 2);
            UUID step2 = addStep(jdbc, sc1Id, scp2, 1, opGrindId);
            insertPieceAndOp(jdbc, sc1Id, scp2, "SC-WL-1/P2/1", 1, "IN_PRODUCTION", step2, "QC_IN_PROGRESS");

            UUID scp3 = addScProduct(jdbc, sc1Id, p3, 1);
            UUID stepVendor = addStep(jdbc, sc1Id, scp3, 1, opVendorId);
            insertPieceAndOp(jdbc, sc1Id, scp3, "SC-WL-1/P3/1", 1, "IN_PRODUCTION", stepVendor, "QC_PENDING");

            // SC2 newer: unassigned READY piece + inactive-assignee entry
            seedActiveSc(jdbc, pmId, sc2Id, "SC-WL-2");
            UUID scp4 = addScProduct(jdbc, sc2Id, p4, 2);
            UUID step4 = addStep(jdbc, sc2Id, scp4, 1, opTurnId);
            insertPieceAndOp(jdbc, sc2Id, scp4, "SC-WL-2/P4/1", 1, "IN_PRODUCTION", step4, "READY");
            insertPieceAndOp(jdbc, sc2Id, scp4, "SC-WL-2/P4/2", 2, "IN_PRODUCTION", step4, "QC_IN_PROGRESS");

            LocalDate today = LocalDate.of(2026, 12, 8);
            // Active entry for op1 on step1, plus REMOVED/DONE/AUTO_CLOSED entries that must be excluded
            insertEntry(jdbc, sc1Id, scp1, step1, opTurnId, op1Id, today, 1, "ACTIVE", pmId);
            insertEntry(jdbc, sc2Id, scp4, step4, opTurnId, opInactiveId, today, 1, "ACTIVE", pmId);
            insertRemovedEntry(jdbc, sc2Id, scp4, step4, opTurnId, op1Id, today, 2, pmId);
            insertEntry(jdbc, sc2Id, scp4, step4, opTurnId, op1Id, today, 3, "DONE", pmId);
            jdbc.update(
                    "INSERT INTO daily_priority_entries (id, sc_id, sc_product_id, snapshot_step_id, operation_id, operator_id, priority_date, priority_rank, status, closed_reason, closed_at, created_by) VALUES (?, ?, ?, ?, ?, ?, ?, 4, 'AUTO_CLOSED', 'SC_CANCELLED', NOW(), ?)",
                    UUID.randomUUID(), sc2Id, scp4, step4, opTurnId, op1Id, java.sql.Date.valueOf(today), pmId);

            // 1. Operator worklist: only READY and OPENED of own ACTIVE entries; paging & 403 on other operatorId
            sqlCount.set(0);
            OperatorWorklistResponse opRes = worklistService.operatorWorklist(today, null, null, null, op1Actor, false);
            assertTrue(sqlCount.get() <= 3);
            assertEquals(1, opRes.entries().size());
            assertEquals(2L, opRes.totalElements());
            assertEquals(100, opRes.size());
            assertEquals(List.of("READY", "OPENED"),
                    opRes.items().stream().map(OperatorWorklistResponse.PieceOperationItem::operationStatus).toList());
            assertThrows(AccessDeniedException.class, () ->
                    worklistService.operatorWorklist(today, op2Id, null, null, op1Actor, false));
            assertThrows(ValidationException.class, () ->
                    worklistService.operatorWorklist(today, op1Id, 0, 301, pmActor, true));
            // PM and MANAGEMENT may pass operatorId
            assertEquals(2L, worklistService.operatorWorklist(today, op1Id, 0, 100, pmActor, true).totalElements());
            assertEquals(2L, worklistService.operatorWorklist(today, op1Id, 0, 100, mgmtActor, false).totalElements());

            // 2. QC worklist: only QC_PENDING/QC_IN_PROGRESS in user_sections; VENDOR excluded; 0-section QC gets empty
            sqlCount.set(0);
            QcWorklistResponse qcRes = worklistService.qcWorklist(null, null, null, qc1Actor);
            assertTrue(sqlCount.get() <= 3);
            assertEquals(2L, qcRes.totalElements());
            assertEquals("SC-WL-1", qcRes.items().get(0).scNumber());
            assertEquals("SC-WL-2", qcRes.items().get(1).scNumber());
            assertEquals(0L, worklistService.qcWorklist(null, null, null, qc0Actor).totalElements());

            // 3. PM section board & board/pieces
            sqlCount.set(0);
            PmSectionBoardResponse board = worklistService.sectionBoard(today, sec1Id, pmActor, true);
            assertEquals(1, sqlCount.get());
            assertEquals(2, board.items().size());
            long totalInactiveOnBoard = board.items().stream().mapToLong(PmSectionBoardResponse.BoardStepSummary::assigneeInactiveCount).sum();
            assertEquals(1L, totalInactiveOnBoard);

            sqlCount.set(0);
            PmBoardPiecesResponse boardPieces = worklistService.boardPieces(today, sec1Id, null, "READY", 0, 100, mgmtActor, false);
            assertTrue(sqlCount.get() <= 3);
            assertEquals(2L, boardPieces.totalElements());

            // 4. RBAC matrix checks
            PermissionService perms = new PermissionService(permRepo);
            assertThrows(AccessDeniedException.class, () -> worklistService.sectionBoard(today, null, op1Actor, false));
            assertThrows(AccessDeniedException.class, () -> worklistService.boardPieces(today, null, null, null, null, null, op1Actor, false));
            assertTrue(perms.hasPermission(qcSec1Id, "QC_MEASUREMENTS_WRITE"));
            assertFalse(perms.hasPermission(op1Id, "QC_MEASUREMENTS_WRITE"));
            assertFalse(perms.hasPermission(designerId, "PLANNING_VIEW"));
            assertFalse(perms.hasPermission(designerId, "PLANNING_MANAGE"));
            assertFalse(perms.hasPermission(designerId, "QC_MEASUREMENTS_WRITE"));
        });
    }

    @Test
    void benchmark_20_operators_x_30_entries_worklists_board_and_reassign() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p24_wl_perf", (conn, schema) -> {
            AtomicInteger sqlCount = new AtomicInteger();
            DataSource rawDs = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            DataSource countingDs = wrapCountingDataSource(rawDs, sqlCount);
            JdbcTemplate jdbc = new JdbcTemplate(countingDs);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(countingDs));
            var mapper = JsonMapper.builder().build();
            AuditService auditService = AuditService.forJdbc(jdbc, mapper);
            IdempotencyService idempotency = new IdempotencyService(jdbc, new IdempotencyProperties(Duration.ofHours(24)));

            PermissionRepository permRepo = new PermissionRepository() {
                @Override public boolean isUserActive(UUID userId) { return true; }
                @Override public Set<String> findRolePermissions(UUID userId) { return Set.of("PLANNING_MANAGE", "WORK_ASSIGN"); }
                @Override public Map<String, String> findUserOverrides(UUID userId) { return Map.of(); }
                @Override public Set<UUID> findUserSections(UUID userId) { return Set.of(); }
            };
            WorklistService worklistService = new WorklistService(
                    new JdbcWorklistRepository(providerOf(jdbc)), new SectionScopeResolver(permRepo));
            DailyPriorityService dpService = new DailyPriorityService(
                    new JdbcDailyPriorityRepository(providerOf(jdbc)), idempotency, auditService, mapper, Clock.systemUTC());

            UUID pmId = seedUser(jdbc, "PM Perf24", "pm_perf24", "PM");
            AuthenticatedUser pmActor = new AuthenticatedUser(pmId, "pm_perf24", List.of("PM"), false);
            UUID secId = UUID.randomUUID();
            jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, 'SEC-P24', 'Perf Sec 24')", secId);

            List<UUID> operators = new ArrayList<>(20);
            for (int i = 0; i < 20; i++) {
                UUID u = seedUser(jdbc, "Op24 " + i, "op24_" + i, "OPERATOR");
                jdbc.update("INSERT INTO user_sections (id, user_id, section_id) VALUES (?, ?, ?)", UUID.randomUUID(), u, secId);
                operators.add(u);
            }
            UUID inactiveOp = seedUser(jdbc, "Inact24", "inact24", "OPERATOR");
            jdbc.update("UPDATE users SET active = FALSE WHERE id = ?", inactiveOp);
            jdbc.update("INSERT INTO user_sections (id, user_id, section_id) VALUES (?, ?, ?)", UUID.randomUUID(), inactiveOp, secId);

            UUID opId = UUID.randomUUID();
            jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, 'OP-P24', 'Perf Op 24', ?, 'IN_HOUSE')", opId, secId);

            UUID scId = UUID.randomUUID();
            seedActiveSc(jdbc, pmId, scId, "SC-P24");

            // 30 product-line steps, first step has 150 pieces, remaining 29 have 20 pieces each; plus 30 extra steps for inactiveOp
            List<UUID> scProds = new ArrayList<>(30);
            List<UUID> stepIds = new ArrayList<>(30);
            for (int j = 0; j < 30; j++) {
                UUID prodId = seedProduct(jdbc, "P24-PERF-" + j);
                int qty = (j == 0) ? 150 : 20;
                UUID scProdId = addScProduct(jdbc, scId, prodId, qty);
                UUID stepId = addStep(jdbc, scId, scProdId, 1, opId);
                scProds.add(scProdId);
                stepIds.add(stepId);
                for (int k = 1; k <= qty; k++) {
                    String st = (k % 5 == 0) ? "QC_PENDING" : (k % 7 == 0 ? "OPENED" : "READY");
                    insertPieceAndOp(jdbc, scId, scProdId, "SC-P24/" + j + "/" + k, k, "IN_PRODUCTION", stepId, st);
                }
            }

            LocalDate day1 = LocalDate.of(2026, 12, 8);
            LocalDate day2 = LocalDate.of(2026, 12, 9);
            LocalDate day3 = LocalDate.of(2026, 12, 10);
            // Seed 20 operators x 30 entries = 600 entries on day1
            for (UUID operator : operators) {
                for (int j = 0; j < 30; j++) {
                    insertEntry(jdbc, scId, scProds.get(j), stepIds.get(j), opId, operator, day1, j + 1, "ACTIVE", pmId);
                }
            }
            // Seed 30 READY-only steps for single reassign (day2) and bulk30 (day3)
            List<UUID> readyProds = new ArrayList<>(30);
            List<UUID> readySteps = new ArrayList<>(30);
            for (int j = 0; j < 30; j++) {
                UUID prodId = seedProduct(jdbc, "P24-RDY-" + j);
                UUID scProdId = addScProduct(jdbc, scId, prodId, 1);
                UUID stepId = addStep(jdbc, scId, scProdId, 1, opId);
                insertPieceAndOp(jdbc, scId, scProdId, "SC-P24-R/" + j + "/1", 1, "IN_PRODUCTION", stepId, "READY");
                readyProds.add(scProdId);
                readySteps.add(stepId);
            }
            for (int i = 0; i < 3; i++) {
                insertEntry(jdbc, scId, readyProds.get(i), readySteps.get(i), opId, operators.get(i + 1), day2, 1, "ACTIVE", pmId);
            }
            // Seed 30 entries for inactiveOp on day3 for bulk reassign benchmark
            for (int j = 0; j < 30; j++) {
                insertEntry(jdbc, scId, readyProds.get(j), readySteps.get(j), opId, inactiveOp, day3, j + 1, "ACTIVE", pmId);
            }

            List<Long> opWlMs = new ArrayList<>(), qcWlMs = new ArrayList<>(), boardMs = new ArrayList<>(), boardPiecesMs = new ArrayList<>(), reassignMs = new ArrayList<>();
            int opWlSql = 0, qcWlSql = 0, boardSql = 0, boardPiecesSql = 0;

            for (int i = 0; i < 5; i++) {
                sqlCount.set(0);
                long t0 = System.nanoTime();
                worklistService.operatorWorklist(day1, operators.getFirst(), 0, 100, pmActor, true);
                opWlMs.add((System.nanoTime() - t0) / 1_000_000L);
                opWlSql = sqlCount.get();
                assertTrue(opWlSql <= 3);

                sqlCount.set(0);
                t0 = System.nanoTime();
                worklistService.qcWorklist(null, 0, 100, pmActor);
                qcWlMs.add((System.nanoTime() - t0) / 1_000_000L);
                qcWlSql = sqlCount.get();
                assertTrue(qcWlSql <= 3);

                sqlCount.set(0);
                t0 = System.nanoTime();
                worklistService.sectionBoard(day1, secId, pmActor, true);
                boardMs.add((System.nanoTime() - t0) / 1_000_000L);
                boardSql = sqlCount.get();
                assertEquals(1, boardSql);

                sqlCount.set(0);
                t0 = System.nanoTime();
                worklistService.boardPieces(day1, secId, null, "READY", 0, 100, pmActor, true);
                boardPiecesMs.add((System.nanoTime() - t0) / 1_000_000L);
                boardPiecesSql = sqlCount.get();
                assertTrue(boardPiecesSql <= 3);
            }

            // Single reassign benchmark (3 runs)
            UUID targetExtraOp = seedUser(jdbc, "Op24 Extra", "op24_extra", "OPERATOR");
            jdbc.update("INSERT INTO user_sections (id, user_id, section_id) VALUES (?, ?, ?)", UUID.randomUUID(), targetExtraOp, secId);
            int reassignSql = 0;
            for (int i = 0; i < 3; i++) {
                var list = dpService.list(day2, operators.get(i + 1), pmActor, true);
                var target = list.entries().getLast();
                sqlCount.set(0);
                long t0 = System.nanoTime();
                tx.execute(s -> dpService.reassign(
                        target.id(), new ReassignDailyPriorityRequest(targetExtraOp, "Perf reassign test", target.version()), pmActor));
                reassignMs.add((System.nanoTime() - t0) / 1_000_000L);
                reassignSql = sqlCount.get();
            }

            // Bulk reassign 30 entries from inactiveOp
            sqlCount.set(0);
            long t0 = System.nanoTime();
            var bulkRes = tx.execute(s -> dpService.reassignFromInactive(
                    new ReassignFromInactiveRequest(inactiveOp, targetExtraOp, day3, day3, "Perf bulk reassign 30"), pmActor));
            long bulkMs = (System.nanoTime() - t0) / 1_000_000L;
            int bulkSql = sqlCount.get();
            assertEquals(30, bulkRes.movedCount());

            System.out.printf(
                    "PERF_P24 operatorWl[p50=%dms p95=%dms sql=%d] qcWl[p50=%dms p95=%dms sql=%d] "
                            + "board[p50=%dms p95=%dms sql=%d] boardPieces[p50=%dms p95=%dms sql=%d] "
                            + "reassign[p50=%dms p95=%dms sql=%d] bulk30[ms=%dms sql=%d]%n",
                    percentile(opWlMs, 50), percentile(opWlMs, 95), opWlSql,
                    percentile(qcWlMs, 50), percentile(qcWlMs, 95), qcWlSql,
                    percentile(boardMs, 50), percentile(boardMs, 95), boardSql,
                    percentile(boardPiecesMs, 50), percentile(boardPiecesMs, 95), boardPiecesSql,
                    percentile(reassignMs, 50), percentile(reassignMs, 95), reassignSql,
                    bulkMs, bulkSql);
        });
    }

    private static long percentile(List<Long> values, int p) {
        long[] sorted = values.stream().mapToLong(Long::longValue).sorted().toArray();
        int idx = Math.min(sorted.length - 1, Math.max(0, (int) Math.ceil((p / 100.0) * sorted.length) - 1));
        return sorted[idx];
    }

    private static UUID seedUser(JdbcTemplate jdbc, String name, String login, String roleName) {
        UUID userId = UUID.randomUUID();
        jdbc.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id, active) VALUES (?, ?, ?, 'hash', ?, ?, TRUE)",
                userId, name, login, "EMP-" + login, DEPT_ID);
        UUID roleId = jdbc.queryForObject("SELECT id FROM roles WHERE name = ?", UUID.class, roleName);
        jdbc.update("INSERT INTO user_roles (id, user_id, role_id) VALUES (?, ?, ?)", UUID.randomUUID(), userId, roleId);
        return userId;
    }

    private static UUID seedProduct(JdbcTemplate jdbc, String name) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO products (id, name, active) VALUES (?, ?, TRUE)", id, name);
        return id;
    }

    private static UUID seedActiveSc(JdbcTemplate jdbc, UUID pmId, UUID scId, String scNumber) {
        UUID poId = UUID.randomUUID();
        jdbc.update("INSERT INTO purchase_orders (id, po_number, source, created_by) VALUES (?, ?, 'MANUAL', ?)",
                poId, "PO-" + scNumber, pmId);
        jdbc.update("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) VALUES (?, ?, ?, 'MANUAL', 'ACTIVE', ?)",
                scId, scNumber, poId, pmId);
        return scId;
    }

    private static UUID addScProduct(JdbcTemplate jdbc, UUID scId, UUID prodId, int qty) {
        UUID scProdId = UUID.randomUUID();
        jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, ?)",
                scProdId, scId, prodId, qty);
        return scProdId;
    }

    private static UUID addStep(JdbcTemplate jdbc, UUID scId, UUID scProdId, int order, UUID opId) {
        UUID stepId = UUID.randomUUID();
        jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id) VALUES (?, ?, ?, ?, 'OPERATION', ?)",
                stepId, scId, scProdId, order, opId);
        return stepId;
    }

    private static void insertPieceAndOp(
            JdbcTemplate jdbc, UUID scId, UUID scProdId, String serial, int serialNo,
            String pieceStatus, UUID stepId, String opStatus) {
        UUID pieceId = UUID.randomUUID();
        jdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_number, serial_no, status) VALUES (?, ?, ?, ?, ?, ?)",
                pieceId, scId, scProdId, serial, serialNo, pieceStatus);
        jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) VALUES (?, ?, ?, ?, 1, ?)",
                UUID.randomUUID(), scId, pieceId, stepId, opStatus);
    }

    private static void insertEntry(
            JdbcTemplate jdbc, UUID scId, UUID scProdId, UUID stepId, UUID opId, UUID operatorId,
            LocalDate date, int rank, String status, UUID createdBy) {
        jdbc.update(
                "INSERT INTO daily_priority_entries (id, sc_id, sc_product_id, snapshot_step_id, operation_id, operator_id, priority_date, priority_rank, status, created_by) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                UUID.randomUUID(), scId, scProdId, stepId, opId, operatorId, java.sql.Date.valueOf(date), rank, status, createdBy);
    }

    private static void insertRemovedEntry(
            JdbcTemplate jdbc, UUID scId, UUID scProdId, UUID stepId, UUID opId, UUID operatorId,
            LocalDate date, int rank, UUID actorId) {
        jdbc.update(
                "INSERT INTO daily_priority_entries (id, sc_id, sc_product_id, snapshot_step_id, operation_id, operator_id, priority_date, priority_rank, status, removal_reason, removed_by, removed_at, created_by) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'REMOVED', 'Removed for test exclusion', ?, NOW(), ?)",
                UUID.randomUUID(), scId, scProdId, stepId, opId, operatorId, java.sql.Date.valueOf(date), rank, actorId, actorId);
    }

    private static DataSource wrapCountingDataSource(DataSource delegate, AtomicInteger counter) {
        return (DataSource) Proxy.newProxyInstance(
                DataSource.class.getClassLoader(),
                new Class<?>[]{DataSource.class},
                (proxy, method, args) -> {
                    Object result = method.invoke(delegate, args);
                    if ("getConnection".equals(method.getName()) && result instanceof Connection conn) {
                        return wrapCountingConnection(conn, counter);
                    }
                    return result;
                });
    }

    private static Connection wrapCountingConnection(Connection delegate, AtomicInteger counter) {
        return (Connection) Proxy.newProxyInstance(
                Connection.class.getClassLoader(),
                new Class<?>[]{Connection.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("prepareStatement".equals(name) || "createStatement".equals(name)) {
                        counter.incrementAndGet();
                    }
                    return method.invoke(delegate, args);
                });
    }

    private static <T> ObjectProvider<T> providerOf(T instance) {
        return new ObjectProvider<>() {
            @Override public T getObject() { return instance; }
            @Override public T getIfAvailable() { return instance; }
            @Override public T getIfUnique() { return instance; }
        };
    }
}
