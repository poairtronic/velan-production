package com.velan.production.execution;

import com.velan.production.execution.api.AddDailyPriorityRequest;
import com.velan.production.execution.api.CopyDailyPriorityRequest;
import com.velan.production.execution.api.CopyDailyPriorityResponse;
import com.velan.production.execution.api.DailyPriorityAutoClosePort;
import com.velan.production.execution.api.DailyPriorityCandidateResponse;
import com.velan.production.execution.api.DailyPriorityEntryResponse;
import com.velan.production.execution.api.DailyPriorityListResponse;
import com.velan.production.execution.api.ReassignDailyPriorityRequest;
import com.velan.production.execution.api.ReassignFromInactiveRequest;
import com.velan.production.execution.api.RemoveDailyPriorityRequest;
import com.velan.production.execution.api.ReorderDailyPriorityRequest;
import com.velan.production.execution.internal.application.DailyPriorityAutoCloseService;
import com.velan.production.execution.internal.application.DailyPriorityService;
import com.velan.production.execution.internal.infrastructure.JdbcDailyPriorityRepository;
import com.velan.production.integration.api.MaterialIssueGate;
import com.velan.production.order.api.CancelRecordRequest;
import com.velan.production.order.api.MaterialReasonRequest;
import com.velan.production.order.internal.application.MaterialStatusService;
import com.velan.production.order.internal.application.MaterialUnblockService;
import com.velan.production.order.internal.application.OrderProductResolver;
import com.velan.production.order.internal.application.PieceGenerationService;
import com.velan.production.order.internal.application.SetProductSplitter;
import com.velan.production.order.internal.application.SizeCardService;
import com.velan.production.order.internal.infrastructure.JdbcMaterialGateRepository;
import com.velan.production.order.internal.infrastructure.JdbcOrderRepository;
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
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * Phase 23.5 consolidated Neon gate integration tests + 20x30 performance benchmark.
 */
class DailyPriorityIntegrationTests {

    private static final UUID DEPT_ID = UUID.fromString("11111111-1111-4111-8111-111111111001");

    @Test
    void full_phase_23_db_gate_and_rbac_and_purge_sc() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p23_gate", (conn, schema) -> {
            AtomicInteger sqlCount = new AtomicInteger();
            DataSource rawDs = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            DataSource countingDs = wrapCountingDataSource(rawDs, sqlCount);
            JdbcTemplate jdbc = new JdbcTemplate(countingDs);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(countingDs));
            var mapper = JsonMapper.builder().build();
            AuditService auditService = AuditService.forJdbc(jdbc, mapper);
            IdempotencyService idempotency = new IdempotencyService(jdbc, new IdempotencyProperties(Duration.ofHours(24)));

            JdbcDailyPriorityRepository dpRepo = new JdbcDailyPriorityRepository(providerOf(jdbc));
            DailyPriorityService dpService = new DailyPriorityService(
                    dpRepo, idempotency, auditService, mapper, Clock.systemUTC());
            DailyPriorityAutoClosePort autoClosePort = new DailyPriorityAutoCloseService(
                    dpRepo, auditService, Clock.systemUTC());

            JdbcOrderRepository orderRepo = new JdbcOrderRepository(providerOf(jdbc));
            JdbcMaterialGateRepository matRepo = new JdbcMaterialGateRepository(providerOf(jdbc));
            MaterialUnblockService unblockService = new MaterialUnblockService(matRepo, auditService);
            MaterialStatusService matService = new MaterialStatusService(
                    matRepo, unblockService, mock(MaterialIssueGate.class), autoClosePort,
                    idempotency, auditService, mapper, Clock.systemUTC());
            PieceGenerationService pieceGen = new PieceGenerationService(orderRepo, auditService);
            SizeCardService scService = new SizeCardService(
                    orderRepo, new OrderProductResolver(orderRepo, auditService), new SetProductSplitter(),
                    pieceGen, providerOf(unblockService), providerOf(autoClosePort),
                    auditService, mock(ApplicationEventPublisher.class), providerOf(Clock.systemUTC()));

            // Seed users & roles
            UUID pmId = seedUser(jdbc, "PM User", "pm_p23", "PM");
            UUID op1Id = seedUser(jdbc, "Op One", "op1_p23", "OPERATOR");
            UUID op2Id = seedUser(jdbc, "Op Two", "op2_p23", "OPERATOR");
            UUID qcId = seedUser(jdbc, "QC User", "qc_p23", "QC");
            UUID mgmtId = seedUser(jdbc, "Mgmt User", "mgmt_p23", "MANAGEMENT");
            UUID adminId = seedUser(jdbc, "Admin User", "admin_p23", "ADMIN");
            UUID designerId = seedUser(jdbc, "Designer User", "des_p23", "DESIGNER");

            AuthenticatedUser pmActor = new AuthenticatedUser(pmId, "pm_p23", List.of("PM"), false);
            AuthenticatedUser op1Actor = new AuthenticatedUser(op1Id, "op1_p23", List.of("OPERATOR"), false);

            // Seed sections & operations
            UUID sec1Id = UUID.randomUUID();
            UUID sec2Id = UUID.randomUUID();
            jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, 'SEC1', 'Turning')", sec1Id);
            jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, 'SEC2', 'Grinding')", sec2Id);
            jdbc.update("INSERT INTO user_sections (id, user_id, section_id) VALUES (?, ?, ?)",
                    UUID.randomUUID(), op1Id, sec1Id);
            jdbc.update("INSERT INTO user_sections (id, user_id, section_id) VALUES (?, ?, ?)",
                    UUID.randomUUID(), op2Id, sec1Id);

            UUID opInHouseId = UUID.randomUUID();
            UUID opInHouse2Id = UUID.randomUUID();
            UUID opVendorId = UUID.randomUUID();
            UUID opOtherSecId = UUID.randomUUID();
            jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, 'OP-TURN', 'Turning', ?, 'IN_HOUSE')",
                    opInHouseId, sec1Id);
            jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, 'OP-DRILL', 'Drilling', ?, 'IN_HOUSE')",
                    opInHouse2Id, sec1Id);
            jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, 'OP-VEND', 'Plating', ?, 'VENDOR')",
                    opVendorId, sec1Id);
            jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, 'OP-GRIND', 'Grinding', ?, 'IN_HOUSE')",
                    opOtherSecId, sec2Id);

            // Seed 2 ACTIVE Size Cards (SC1 has 2 READY products sharing rm_item_id; SC2 has 1 READY product)
            UUID sc1Id = UUID.randomUUID();
            UUID sc2Id = UUID.randomUUID();
            UUID p1Id = seedProduct(jdbc, "PROD-1");
            UUID p2Id = seedProduct(jdbc, "PROD-2");
            UUID p3Id = seedProduct(jdbc, "PROD-3");
            UUID sc1Prod1 = seedActiveScWithStep(jdbc, pmId, sc1Id, "SC-P23-1", p1Id, 5, opInHouseId, "READY", "IN_PRODUCTION", true, "RM-ITEM-SET", "HM");
            UUID sc1Prod1Step = findStepId(jdbc, sc1Prod1, opInHouseId);
            UUID sc1Prod1VendorStep = addStep(jdbc, sc1Id, sc1Prod1, 3, opVendorId);
            UUID sc1Prod2 = addProductToSc(jdbc, sc1Id, p2Id, 5, opInHouse2Id, "READY", "IN_PRODUCTION", true, "RM-ITEM-SET", "LM");
            UUID sc1Prod2Step = findStepId(jdbc, sc1Prod2, opInHouse2Id);
            UUID p1SoloId = seedProduct(jdbc, "PROD-1-SOLO");
            UUID sc1Prod3 = addProductToSc(jdbc, sc1Id, p1SoloId, 5, opInHouseId, "READY", "IN_PRODUCTION", true, "RM-ITEM-SOLO", null);
            UUID sc1Prod3Step = findStepId(jdbc, sc1Prod3, opInHouseId);

            UUID sc2Prod1 = seedActiveScWithStep(jdbc, pmId, sc2Id, "SC-P23-2", p3Id, 4, opInHouseId, "READY", "IN_PRODUCTION", true, "RM-ITEM-OTHER", null);
            UUID sc2Prod1Step = findStepId(jdbc, sc2Prod1, opInHouseId);

            // Blocked product (AWAITING_MATERIAL / PENDING)
            UUID scBlockedId = UUID.randomUUID();
            UUID pBlockedId = seedProduct(jdbc, "PROD-BLK");
            UUID scBlockedProd = seedActiveScWithStep(jdbc, pmId, scBlockedId, "SC-P23-BLK", pBlockedId, 3, opInHouseId, "PENDING", "AWAITING_MATERIAL", false, "RM-ITEM-BLK", null);
            UUID scBlockedStep = findStepId(jdbc, scBlockedProd, opInHouseId);

            LocalDate day1 = LocalDate.of(2026, 12, 8);
            LocalDate day2 = LocalDate.of(2026, 12, 9);

            // 1. Constraints: rank >= 1 and pm_note <= 200
            assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                    """
                    INSERT INTO daily_priority_entries (
                        id, sc_id, sc_product_id, snapshot_step_id, operation_id, operator_id,
                        priority_date, priority_rank, status, created_by
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, 0, 'ACTIVE', ?)
                    """,
                    UUID.randomUUID(), sc1Id, sc1Prod1, sc1Prod1Step, opInHouseId, op1Id,
                    java.sql.Date.valueOf(day1), pmId));
            assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                    """
                    INSERT INTO daily_priority_entries (
                        id, sc_id, sc_product_id, snapshot_step_id, operation_id, operator_id,
                        priority_date, priority_rank, pm_note, status, created_by
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, 1, ?, 'ACTIVE', ?)
                    """,
                    UUID.randomUUID(), sc1Id, sc1Prod1, sc1Prod1Step, opInHouseId, op1Id,
                    java.sql.Date.valueOf(day1), "x".repeat(201), pmId));

            // 2. Eligibility & Add
            assertThrows(BusinessRuleException.class, () -> tx.execute(s -> dpService.addEntry(
                    new AddDailyPriorityRequest(scBlockedProd, scBlockedStep, op1Id, day1, null, null, null), pmActor)));
            assertThrows(BusinessRuleException.class, () -> tx.execute(s -> dpService.addEntry(
                    new AddDailyPriorityRequest(sc1Prod1, sc1Prod1VendorStep, op1Id, day1, null, null, null), pmActor)));
            assertThrows(BusinessRuleException.class, () -> tx.execute(s -> dpService.addEntry(
                    new AddDailyPriorityRequest(sc1Prod1, sc1Prod1Step, op1Id, day1, null, 99, null), pmActor)));

            DailyPriorityEntryResponse e1 = tx.execute(s -> dpService.addEntry(
                    new AddDailyPriorityRequest(sc1Prod1, sc1Prod1Step, op1Id, day1, null, 3, "First"), pmActor));
            DailyPriorityEntryResponse e2 = tx.execute(s -> dpService.addEntry(
                    new AddDailyPriorityRequest(sc1Prod2, sc1Prod2Step, op1Id, day1, null, null, "Second"), pmActor));
            DailyPriorityEntryResponse e3 = tx.execute(s -> dpService.addEntry(
                    new AddDailyPriorityRequest(sc2Prod1, sc2Prod1Step, op1Id, day1, 1, null, "Inserted at 1"), pmActor));
            DailyPriorityEntryResponse e4 = tx.execute(s -> dpService.addEntry(
                    new AddDailyPriorityRequest(sc1Prod3, sc1Prod3Step, op1Id, day1, null, null, "Solo product on SC1"), pmActor));
            assertNotNull(e1);
            assertNotNull(e2);
            assertNotNull(e4);
            assertEquals(1, e3.priorityRank());

            // Duplicate ACTIVE entry rejected with 409
            assertThrows(ConflictException.class, () -> tx.execute(s -> dpService.addEntry(
                    new AddDailyPriorityRequest(sc1Prod1, sc1Prod1Step, op1Id, day1, null, null, null), pmActor)));

            // 3. Reorder: two-step rank rewrite, exact set, stale version
            DailyPriorityListResponse currentList = dpService.list(day1, op1Id, pmActor, true);
            assertEquals(4, currentList.entries().size());
            DailyPriorityEntryResponse r0 = currentList.entries().get(0);
            DailyPriorityEntryResponse r1 = currentList.entries().get(1);
            DailyPriorityEntryResponse r2 = currentList.entries().get(2);
            DailyPriorityEntryResponse r3 = currentList.entries().get(3);

            assertThrows(ConflictException.class, () -> tx.execute(s -> dpService.reorder(
                    new ReorderDailyPriorityRequest(op1Id, day1, List.of(
                            new ReorderDailyPriorityRequest.ReorderItem(r3.id(), r3.version() + 5),
                            new ReorderDailyPriorityRequest.ReorderItem(r2.id(), r2.version()),
                            new ReorderDailyPriorityRequest.ReorderItem(r1.id(), r1.version()),
                            new ReorderDailyPriorityRequest.ReorderItem(r0.id(), r0.version()))),
                    pmActor)));

            DailyPriorityListResponse reordered = tx.execute(s -> dpService.reorder(
                    new ReorderDailyPriorityRequest(op1Id, day1, List.of(
                            new ReorderDailyPriorityRequest.ReorderItem(r3.id(), r3.version()),
                            new ReorderDailyPriorityRequest.ReorderItem(r2.id(), r2.version()),
                            new ReorderDailyPriorityRequest.ReorderItem(r1.id(), r1.version()),
                            new ReorderDailyPriorityRequest.ReorderItem(r0.id(), r0.version()))),
                    pmActor));
            assertEquals(List.of(r3.id(), r2.id(), r1.id(), r0.id()),
                    reordered.entries().stream().map(DailyPriorityEntryResponse::id).toList());

            // 4. Copy with Idempotency-Key replay & skip list
            CopyDailyPriorityResponse copy1 = tx.execute(s -> dpService.copy(
                    new CopyDailyPriorityRequest(day1, day2, op1Id, null), "gate-copy-1", pmActor));
            CopyDailyPriorityResponse copyReplay = tx.execute(s -> dpService.copy(
                    new CopyDailyPriorityRequest(day1, day2, op1Id, null), "gate-copy-1", pmActor));
            assertEquals(4, copy1.copiedCount());
            assertEquals(copy1.createdEntries().size(), copyReplay.createdEntries().size());
            assertEquals(
                    copy1.createdEntries().stream().map(DailyPriorityEntryResponse::id).toList(),
                    copyReplay.createdEntries().stream().map(DailyPriorityEntryResponse::id).toList());

            // 5. Remove: reason > 10, blocked once operation started
            DailyPriorityEntryResponse d2First = copy1.createdEntries().getFirst();
            assertThrows(ValidationException.class, () -> tx.execute(s -> dpService.remove(
                    d2First.id(), new RemoveDailyPriorityRequest("too short", d2First.version()), pmActor)));

            // Mark one piece_operation OPENED on sc2Prod1Step -> remove must fail 409
            jdbc.update("UPDATE piece_operations SET status = 'OPENED' WHERE snapshot_step_id = ?", sc2Prod1Step);
            DailyPriorityEntryResponse d2ForSc2 = copy1.createdEntries().stream()
                    .filter(x -> x.snapshotStepId().equals(sc2Prod1Step)).findFirst().orElseThrow();
            assertThrows(ConflictException.class, () -> tx.execute(s -> dpService.remove(
                    d2ForSc2.id(), new RemoveDailyPriorityRequest("Valid reason over ten chars", d2ForSc2.version()), pmActor)));
            jdbc.update("UPDATE piece_operations SET status = 'READY' WHERE snapshot_step_id = ?", sc2Prod1Step);

            DailyPriorityEntryResponse removed = tx.execute(s -> dpService.remove(
                    d2ForSc2.id(), new RemoveDailyPriorityRequest("Removed before operation started", d2ForSc2.version()), pmActor));
            assertEquals("REMOVED", removed.status());

            // 6. Rollback atomicity: force failure in port -> cancel rolls back
            DailyPriorityAutoClosePort failingPort = new DailyPriorityAutoClosePort() {
                @Override
                public int closeForSizeCardCancel(UUID scId, UUID actingUserId, String correlationId) {
                    throw new IllegalStateException("Simulated port failure");
                }

                @Override
                public int closeForMaterialRevoke(List<UUID> scProductIds, UUID actingUserId, String correlationId) {
                    throw new IllegalStateException("Simulated port failure");
                }
            };
            SizeCardService failingScService = new SizeCardService(
                    orderRepo, new OrderProductResolver(orderRepo, auditService), new SetProductSplitter(),
                    pieceGen, providerOf(unblockService), providerOf(failingPort),
                    auditService, mock(ApplicationEventPublisher.class), providerOf(Clock.systemUTC()));

            setSecurityContext(pmActor);
            try {
                long sc1Ver = jdbc.queryForObject("SELECT version FROM sc_headers WHERE id = ?", Long.class, sc1Id);
                assertThrows(IllegalStateException.class, () -> tx.execute(s ->
                        failingScService.cancel(sc1Id, new CancelRecordRequest("Valid cancel reason over 10 chars", sc1Ver))));
                assertEquals("ACTIVE", jdbc.queryForObject("SELECT status FROM sc_headers WHERE id = ?", String.class, sc1Id));

                // 7. T03R auto-close on sc1Prod1 & sc1Prod2 (leaves sc1Prod3 & sc2 untouched)
                tx.execute(s -> matService.revokeManualOverride(
                        sc1Id, sc1Prod1, new MaterialReasonRequest("Revoking manual material override"), "gate-t03r-1"));
                Integer autoClosedDay2 = jdbc.queryForObject(
                        "SELECT COUNT(*) FROM daily_priority_entries WHERE priority_date = ? AND status = 'AUTO_CLOSED' AND closed_reason = 'MATERIAL_REVOKED'",
                        Integer.class, java.sql.Date.valueOf(day2));
                assertEquals(2, autoClosedDay2);

                // 8. SC cancel auto-close on sc1 (closes remaining sc1Prod3 on day1 & day2; sc2 entry keeps rank gap; next reorder compacts to 1..N)
                long sc1VerNow = jdbc.queryForObject("SELECT version FROM sc_headers WHERE id = ?", Long.class, sc1Id);
                tx.execute(s -> scService.cancel(sc1Id, new CancelRecordRequest("Customer cancelled order SC1", sc1VerNow)));
                Integer scCancelledCount = jdbc.queryForObject(
                        "SELECT COUNT(*) FROM daily_priority_entries WHERE sc_id = ? AND status = 'AUTO_CLOSED' AND closed_reason = 'SC_CANCELLED'",
                        Integer.class, sc1Id);
                assertEquals(2, scCancelledCount);

                // Remaining ACTIVE entry on day1 (sc2) keeps its rank gap until reorder
                List<DailyPriorityEntryResponse> activeDay1 = dpService.list(day1, op1Id, pmActor, true).entries()
                        .stream().filter(x -> "ACTIVE".equals(x.status())).toList();
                assertEquals(1, activeDay1.size());
                assertTrue(activeDay1.getFirst().priorityRank() >= 1);
                DailyPriorityListResponse compacted = tx.execute(s -> dpService.reorder(
                        new ReorderDailyPriorityRequest(op1Id, day1,
                                List.of(new ReorderDailyPriorityRequest.ReorderItem(activeDay1.getFirst().id(), activeDay1.getFirst().version()))),
                        pmActor));
                assertEquals(1, compacted.entries().getFirst().priorityRank());

                // 9. RBAC checks against seeded V014 role_permissions
                PermissionService perms = new PermissionService(new PermissionRepository() {
                    @Override public boolean isUserActive(UUID userId) { return true; }
                    @Override public java.util.Set<String> findRolePermissions(UUID userId) {
                        return new java.util.HashSet<>(jdbc.queryForList(
                                """
                                SELECT rp.permission
                                  FROM user_roles ur
                                  JOIN role_permissions rp ON rp.role_id = ur.role_id
                                 WHERE ur.user_id = ?
                                """, String.class, userId));
                    }
                    @Override public java.util.Map<String, String> findUserOverrides(UUID userId) {
                        java.util.Map<String, String> map = new java.util.HashMap<>();
                        jdbc.query("SELECT permission, effect FROM user_permission_overrides WHERE user_id = ?",
                                rs -> { map.put(rs.getString(1), rs.getString(2)); }, userId);
                        return map;
                    }
                    @Override public java.util.Set<UUID> findUserSections(UUID userId) {
                        return new java.util.HashSet<>(jdbc.queryForList(
                                "SELECT section_id FROM user_sections WHERE user_id = ?", UUID.class, userId));
                    }
                });
                assertTrue(perms.hasPermission(pmId, "PLANNING_MANAGE"));
                assertTrue(perms.hasPermission(op1Id, "PLANNING_VIEW"));
                assertFalse(perms.hasPermission(op1Id, "PLANNING_MANAGE"));
                assertTrue(perms.hasPermission(qcId, "PLANNING_VIEW"));
                assertFalse(perms.hasPermission(qcId, "PLANNING_MANAGE"));
                assertTrue(perms.hasPermission(mgmtId, "PLANNING_VIEW"));
                assertFalse(perms.hasPermission(mgmtId, "PLANNING_MANAGE"));
                assertFalse(perms.hasPermission(adminId, "PLANNING_MANAGE"));
                assertFalse(perms.hasPermission(adminId, "PLANNING_VIEW"));
                assertFalse(perms.hasPermission(designerId, "PLANNING_MANAGE"));
                assertFalse(perms.hasPermission(designerId, "PLANNING_VIEW"));
                assertThrows(AccessDeniedException.class, () -> dpService.list(day1, op2Id, op1Actor, false));
                assertEquals(op1Id, dpService.list(day1, null, op1Actor, false).operatorId());

                // 10. purge_sc deletes daily_priority_entries cleanly
                jdbc.update("UPDATE sc_headers SET status = 'ARCHIVED' WHERE id = ?", sc1Id);
                UUID archExcelId = UUID.randomUUID();
                UUID archPdfId = UUID.randomUUID();
                jdbc.update(
                        "INSERT INTO files (id, sc_id, storage_key, file_name, content_type, size_bytes, checksum_sha256, uploaded_by) VALUES (?, NULL, ?, 'sc1.xlsx', 'application/vnd.ms-excel', 100, ?, ?)",
                        archExcelId, "arch/" + sc1Id + ".xlsx", "a".repeat(64), adminId);
                jdbc.update(
                        "INSERT INTO files (id, sc_id, storage_key, file_name, content_type, size_bytes, checksum_sha256, uploaded_by) VALUES (?, NULL, ?, 'sc1.pdf', 'application/pdf', 200, ?, ?)",
                        archPdfId, "arch/" + sc1Id + ".pdf", "b".repeat(64), adminId);
                jdbc.update(
                        """
                        INSERT INTO sc_archive_summary (id, sc_id, sc_number, status, excel_file_id, pdf_file_id, piece_count, operation_count, value_count, approved_by, approved_at)
                        VALUES (?, ?, 'SC-P23-1', 'PURGE_APPROVED', ?, ?, 15, 15, 0, ?, NOW())
                        """,
                        UUID.randomUUID(), sc1Id, archExcelId, archPdfId, adminId);
                List<String> purgedTables = jdbc.query(
                        "SELECT table_name FROM purge_sc(?)",
                        (rs, rn) -> rs.getString(1),
                        sc1Id);
                assertTrue(purgedTables.contains("daily_priority_entries"));
                Integer remainingSc1 = jdbc.queryForObject(
                        "SELECT COUNT(*) FROM daily_priority_entries WHERE sc_id = ?", Integer.class, sc1Id);
                assertEquals(0, remainingSc1);
            } finally {
                SecurityContextHolder.clearContext();
            }
        });
    }

    @Test
    void phase_24_2_reassign_inactive_exception_bulk_and_concurrent_deadlock_free() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p24_2_gate", (conn, schema) -> {
            DataSource rawDs = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(rawDs);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(rawDs));
            var mapper = JsonMapper.builder().build();
            AuditService auditService = AuditService.forJdbc(jdbc, mapper);
            IdempotencyService idempotency = new IdempotencyService(jdbc, new IdempotencyProperties(Duration.ofHours(24)));
            JdbcDailyPriorityRepository dpRepo = new JdbcDailyPriorityRepository(providerOf(jdbc));
            DailyPriorityService dpService = new DailyPriorityService(
                    dpRepo, idempotency, auditService, mapper, Clock.systemUTC());

            UUID pmId = seedUser(jdbc, "PM 24", "pm_24", "PM");
            UUID op1Id = seedUser(jdbc, "Op1 24", "op1_24", "OPERATOR");
            UUID op2Id = seedUser(jdbc, "Op2 24", "op2_24", "OPERATOR");
            UUID op3Id = seedUser(jdbc, "Op3 24", "op3_24", "OPERATOR");
            UUID adminId = seedUser(jdbc, "Admin 24", "admin_24", "ADMIN");
            AuthenticatedUser pmActor = new AuthenticatedUser(pmId, "pm_24", List.of("PM"), false);

            UUID sec1Id = UUID.randomUUID();
            UUID sec2Id = UUID.randomUUID();
            jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, 'SEC24-1', 'Turning 24')", sec1Id);
            jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, 'SEC24-2', 'Grinding 24')", sec2Id);
            jdbc.update("INSERT INTO user_sections (id, user_id, section_id) VALUES (?, ?, ?)", UUID.randomUUID(), op1Id, sec1Id);
            jdbc.update("INSERT INTO user_sections (id, user_id, section_id) VALUES (?, ?, ?)", UUID.randomUUID(), op2Id, sec1Id);
            // op3 has sec1Id + sec2Id? No, op3 has ONLY sec1Id initially so sec2Id fails eligibility in bulk test
            jdbc.update("INSERT INTO user_sections (id, user_id, section_id) VALUES (?, ?, ?)", UUID.randomUUID(), op3Id, sec1Id);

            UUID opTurnId = UUID.randomUUID();
            UUID opDrillId = UUID.randomUUID();
            UUID opGrindId = UUID.randomUUID();
            jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, 'OP24-T', 'Turn', ?, 'IN_HOUSE')", opTurnId, sec1Id);
            jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, 'OP24-D', 'Drill', ?, 'IN_HOUSE')", opDrillId, sec1Id);
            jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, 'OP24-G', 'Grind', ?, 'IN_HOUSE')", opGrindId, sec2Id);

            UUID scId = UUID.randomUUID();
            UUID p1 = seedProduct(jdbc, "P24-1");
            UUID p2 = seedProduct(jdbc, "P24-2");
            UUID p3 = seedProduct(jdbc, "P24-3");
            UUID scp1 = seedActiveScWithStep(jdbc, pmId, scId, "SC-24-1", p1, 3, opTurnId, "READY", "IN_PRODUCTION", true, "RM24-1", null);
            UUID step1 = findStepId(jdbc, scp1, opTurnId);
            UUID scp2 = addProductToSc(jdbc, scId, p2, 3, opDrillId, "READY", "IN_PRODUCTION", true, "RM24-2", null);
            UUID step2 = findStepId(jdbc, scp2, opDrillId);
            UUID scp3 = addProductToSc(jdbc, scId, p3, 3, opGrindId, "READY", "IN_PRODUCTION", true, "RM24-3", null);
            UUID step3 = findStepId(jdbc, scp3, opGrindId);

            LocalDate day1 = LocalDate.of(2026, 12, 8);
            LocalDate day2 = LocalDate.of(2026, 12, 9);

            var e1 = tx.execute(s -> dpService.addEntry(new AddDailyPriorityRequest(scp1, step1, op1Id, day1, null, null, null), pmActor));
            var e2 = tx.execute(s -> dpService.addEntry(new AddDailyPriorityRequest(scp2, step2, op2Id, day1, null, null, null), pmActor));

            // Q24-5: one operator per product-line operation
            assertThrows(ConflictException.class, () -> tx.execute(s ->
                    dpService.addEntry(new AddDailyPriorityRequest(scp1, step1, op2Id, day1, null, null, null), pmActor)));

            // Reassign eligibility: non-OPERATOR, inactive target, missing section -> 422
            UUID nonOpId = seedUser(jdbc, "QC NonOp", "qc_nonop_24", "QC");
            UUID noSecOpId = seedUser(jdbc, "Op NoSec", "op_nosec_24", "OPERATOR");
            assertThrows(BusinessRuleException.class, () -> tx.execute(s ->
                    dpService.reassign(e1.id(), new ReassignDailyPriorityRequest(nonOpId, "Valid reason > 10 chars", e1.version()), pmActor)));
            assertThrows(BusinessRuleException.class, () -> tx.execute(s ->
                    dpService.reassign(e1.id(), new ReassignDailyPriorityRequest(noSecOpId, "Valid reason > 10 chars", e1.version()), pmActor)));

            // Version conflict on reassign
            assertThrows(ConflictException.class, () -> tx.execute(s ->
                    dpService.reassign(e1.id(), new ReassignDailyPriorityRequest(op2Id, "Valid reason > 10 chars", e1.version() + 9), pmActor)));

            // Started block when active
            jdbc.update("UPDATE piece_operations SET status = 'OPENED' WHERE snapshot_step_id = ?", step1);
            assertThrows(ConflictException.class, () -> tx.execute(s ->
                    dpService.reassign(e1.id(), new ReassignDailyPriorityRequest(op2Id, "Valid reason > 10 chars", e1.version()), pmActor)));
            assertThrows(ConflictException.class, () -> tx.execute(s ->
                    dpService.remove(e1.id(), new RemoveDailyPriorityRequest("Valid reason > 10 chars", e1.version()), pmActor)));

            // Deactivate op1 -> assigneeInactive=true and reassign succeeds despite OPENED
            jdbc.update("UPDATE users SET active = FALSE WHERE id = ?", op1Id);
            var listOp1 = dpService.list(day1, op1Id, pmActor, true);
            assertTrue(listOp1.entries().getFirst().assigneeInactive());

            var reassigned = tx.execute(s -> dpService.reassign(
                    e1.id(), new ReassignDailyPriorityRequest(op2Id, "Op1 deactivated by Admin", e1.version()), pmActor));
            assertEquals(op2Id, reassigned.operatorId());
            assertEquals(2, reassigned.priorityRank());
            assertFalse(reassigned.assigneeInactive());

            // Old operator keeps rank gap
            assertEquals(0, dpRepo.findActiveByDate(day1, op1Id).size());

            // Concurrent Op2 <-> Op3 reassigns without deadlock
            jdbc.update("UPDATE piece_operations SET status = 'READY' WHERE snapshot_step_id = ?", step1);

            // Rollback atomicity: failing auditService rolls back reassign
            AuditService failingAudit = new AuditService(null, null, null, providerOf(Clock.systemUTC())) {
                @Override public void record(com.velan.production.shared.audit.AuditEvent event, UUID actorId, String actorRole) {
                    throw new IllegalStateException("Simulated audit failure");
                }
            };
            DailyPriorityService failingDpService = new DailyPriorityService(dpRepo, idempotency, failingAudit, mapper, Clock.systemUTC());
            assertThrows(IllegalStateException.class, () -> tx.execute(s ->
                    failingDpService.reassign(reassigned.id(), new ReassignDailyPriorityRequest(op3Id, "Rollback test reason", reassigned.version()), pmActor)));
            assertEquals(op2Id, dpRepo.findById(reassigned.id()).orElseThrow().operatorId());
            var e3 = tx.execute(s -> dpService.addEntry(new AddDailyPriorityRequest(scp1, step1, op3Id, day2, null, null, null), pmActor));
            var e4 = tx.execute(s -> dpService.addEntry(new AddDailyPriorityRequest(scp2, step2, op2Id, day2, null, null, null), pmActor));

            var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
            var ready = new java.util.concurrent.CountDownLatch(2);
            var go = new java.util.concurrent.CountDownLatch(1);
            var fA = pool.submit(() -> {
                ready.countDown();
                go.await(5, java.util.concurrent.TimeUnit.SECONDS);
                return tx.execute(s -> dpService.reassign(e3.id(), new ReassignDailyPriorityRequest(op2Id, "Concurrent move A", e3.version()), pmActor));
            });
            var fB = pool.submit(() -> {
                ready.countDown();
                go.await(5, java.util.concurrent.TimeUnit.SECONDS);
                return tx.execute(s -> dpService.reassign(e4.id(), new ReassignDailyPriorityRequest(op3Id, "Concurrent move B", e4.version()), pmActor));
            });
            assertTrue(ready.await(5, java.util.concurrent.TimeUnit.SECONDS));
            go.countDown();
            assertEquals(op2Id, fA.get(15, java.util.concurrent.TimeUnit.SECONDS).operatorId());
            assertEquals(op3Id, fB.get(15, java.util.concurrent.TimeUnit.SECONDS).operatorId());
            pool.shutdownNow();

            // Bulk reassign-from-inactive: all-or-nothing (op1 has entries on day3 in sec1 & sec2; op3 lacks sec2 -> 422, nothing moved)
            LocalDate day3 = LocalDate.of(2026, 12, 10);
            jdbc.update("UPDATE users SET active = TRUE WHERE id = ?", op1Id);
            jdbc.update("INSERT INTO user_sections (id, user_id, section_id) VALUES (?, ?, ?)", UUID.randomUUID(), op1Id, sec2Id);
            tx.execute(s -> dpService.addEntry(new AddDailyPriorityRequest(scp1, step1, op1Id, day3, null, null, null), pmActor));
            tx.execute(s -> dpService.addEntry(new AddDailyPriorityRequest(scp3, step3, op1Id, day3, null, null, null), pmActor));
            jdbc.update("UPDATE users SET active = FALSE WHERE id = ?", op1Id);

            assertThrows(BusinessRuleException.class, () -> tx.execute(s -> dpService.reassignFromInactive(
                    new ReassignFromInactiveRequest(op1Id, op3Id, day3, day3, "Bulk move to op3"), pmActor)));
            assertEquals(2, dpRepo.findActiveByDate(day3, op1Id).size());

            // Grant op3 sec2Id -> bulk reassign succeeds with 2 per-entry + 1 summary audit rows
            jdbc.update("INSERT INTO user_sections (id, user_id, section_id) VALUES (?, ?, ?)", UUID.randomUUID(), op3Id, sec2Id);
            Integer auditsBefore = jdbc.queryForObject("SELECT COUNT(*) FROM audit_logs WHERE action = 'REASSIGNMENT'", Integer.class);
            var bulkRes = tx.execute(s -> dpService.reassignFromInactive(
                    new ReassignFromInactiveRequest(op1Id, op3Id, day3, day3, "Operator deactivated bulk move"), pmActor));
            assertEquals(2, bulkRes.movedCount());
            Integer auditsAfter = jdbc.queryForObject("SELECT COUNT(*) FROM audit_logs WHERE action = 'REASSIGNMENT'", Integer.class);
            assertEquals(auditsBefore + 3, auditsAfter);

            // RBAC for WORK_ASSIGN: PM allowed, Admin 403 without override and allowed with override, OPERATOR 403
            PermissionService perms = new PermissionService(new PermissionRepository() {
                @Override public boolean isUserActive(UUID userId) { return true; }
                @Override public java.util.Set<String> findRolePermissions(UUID userId) {
                    return new java.util.HashSet<>(jdbc.queryForList(
                            "SELECT rp.permission FROM user_roles ur JOIN role_permissions rp ON rp.role_id = ur.role_id WHERE ur.user_id = ?",
                            String.class, userId));
                }
                @Override public java.util.Map<String, String> findUserOverrides(UUID userId) {
                    java.util.Map<String, String> map = new java.util.HashMap<>();
                    jdbc.query("SELECT permission, effect FROM user_permission_overrides WHERE user_id = ?",
                            rs -> { map.put(rs.getString(1), rs.getString(2)); }, userId);
                    return map;
                }
                @Override public java.util.Set<UUID> findUserSections(UUID userId) { return java.util.Set.of(); }
            });
            assertTrue(perms.hasPermission(pmId, "WORK_ASSIGN"));
            assertFalse(perms.hasPermission(op2Id, "WORK_ASSIGN"));
            assertFalse(perms.hasPermission(adminId, "WORK_ASSIGN"));
            jdbc.update("INSERT INTO user_permission_overrides (id, user_id, permission, effect, granted_by) VALUES (?, ?, 'WORK_ASSIGN', 'ALLOW', ?)",
                    UUID.randomUUID(), adminId, adminId);
            assertTrue(perms.hasPermission(adminId, "WORK_ASSIGN"));
        });
    }

    @Test
    void benchmark_20_operators_x_30_entries_latencies_and_sql_counts() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p23_perf", (conn, schema) -> {
            AtomicInteger sqlCount = new AtomicInteger();
            DataSource rawDs = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            DataSource countingDs = wrapCountingDataSource(rawDs, sqlCount);
            JdbcTemplate jdbc = new JdbcTemplate(countingDs);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(countingDs));
            var mapper = JsonMapper.builder().build();
            AuditService auditService = AuditService.forJdbc(jdbc, mapper);
            IdempotencyService idempotency = new IdempotencyService(jdbc, new IdempotencyProperties(Duration.ofHours(24)));
            JdbcDailyPriorityRepository dpRepo = new JdbcDailyPriorityRepository(providerOf(jdbc));
            DailyPriorityService dpService = new DailyPriorityService(
                    dpRepo, idempotency, auditService, mapper, Clock.systemUTC());

            UUID pmId = seedUser(jdbc, "PM Perf", "pm_perf", "PM");
            AuthenticatedUser pmActor = new AuthenticatedUser(pmId, "pm_perf", List.of("PM"), false);
            UUID secId = UUID.randomUUID();
            jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, 'SEC-PERF', 'Perf Section')", secId);

            List<UUID> operators = new ArrayList<>(20);
            for (int i = 0; i < 20; i++) {
                UUID opUser = seedUser(jdbc, "Op " + i, "op_perf_" + i, "OPERATOR");
                jdbc.update("INSERT INTO user_sections (id, user_id, section_id) VALUES (?, ?, ?)",
                        UUID.randomUUID(), opUser, secId);
                operators.add(opUser);
            }

            UUID opId = UUID.randomUUID();
            jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, 'OP-PERF', 'Perf Op', ?, 'IN_HOUSE')",
                    opId, secId);

            UUID scId = UUID.randomUUID();
            UUID poId = UUID.randomUUID();
            jdbc.update("INSERT INTO purchase_orders (id, po_number, source, created_by) VALUES (?, 'PO-PERF', 'MANUAL', ?)",
                    poId, pmId);
            jdbc.update("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) VALUES (?, 'SC-PERF', ?, 'MANUAL', 'ACTIVE', ?)",
                    scId, poId, pmId);

            List<UUID> scProds = new ArrayList<>(30);
            List<UUID> stepIds = new ArrayList<>(30);
            for (int j = 0; j < 30; j++) {
                UUID prodId = seedProduct(jdbc, "PERF-PROD-" + j);
                UUID scProdId = addProductToSc(jdbc, scId, prodId, 5, opId, "READY", "IN_PRODUCTION", true, "RM-PERF-" + j, null);
                scProds.add(scProdId);
                stepIds.add(findStepId(jdbc, scProdId, opId));
            }

            LocalDate day1 = LocalDate.of(2026, 12, 8);
            LocalDate day2 = LocalDate.of(2026, 12, 9);

            // Seed 20 operators x 30 entries = 600 entries
            for (UUID operator : operators) {
                for (int j = 0; j < 30; j++) {
                    jdbc.update(
                            """
                            INSERT INTO daily_priority_entries (
                                id, sc_id, sc_product_id, snapshot_step_id, operation_id, operator_id,
                                priority_date, priority_rank, status, created_by
                            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'ACTIVE', ?)
                            """,
                            UUID.randomUUID(), scId, scProds.get(j), stepIds.get(j), opId, operator,
                            java.sql.Date.valueOf(day1), j + 1, pmId);
                }
            }

            // Measure list by date (600 rows)
            List<Long> listDateMs = new ArrayList<>();
            int listDateSql = 0;
            for (int i = 0; i < 5; i++) {
                sqlCount.set(0);
                long t0 = System.nanoTime();
                DailyPriorityListResponse res = dpService.list(day1, null, pmActor, true);
                listDateMs.add((System.nanoTime() - t0) / 1_000_000L);
                listDateSql = sqlCount.get();
                assertEquals(600, res.entries().size());
            }
            assertTrue(listDateSql <= 3, "list by date SQL count must be <= 3, got " + listDateSql);

            // Measure list by operator (30 rows)
            List<Long> listOpMs = new ArrayList<>();
            int listOpSql = 0;
            for (int i = 0; i < 5; i++) {
                sqlCount.set(0);
                long t0 = System.nanoTime();
                DailyPriorityListResponse res = dpService.list(day1, operators.getFirst(), pmActor, true);
                listOpMs.add((System.nanoTime() - t0) / 1_000_000L);
                listOpSql = sqlCount.get();
                assertEquals(30, res.entries().size());
            }
            assertTrue(listOpSql <= 3, "list by operator SQL count must be <= 3, got " + listOpSql);

            // Measure candidates
            List<Long> candMs = new ArrayList<>();
            int candSql = 0;
            for (int i = 0; i < 5; i++) {
                sqlCount.set(0);
                long t0 = System.nanoTime();
                List<DailyPriorityCandidateResponse> cands = dpService.candidates(day1, operators.getFirst());
                candMs.add((System.nanoTime() - t0) / 1_000_000L);
                candSql = sqlCount.get();
                assertEquals(30, cands.size());
            }
            assertTrue(candSql <= 4, "candidates SQL count must be <= 4, got " + candSql);

            // Measure reorder of 30 entries
            List<Long> reorderMs = new ArrayList<>();
            int reorderSql = 0;
            for (int i = 0; i < 3; i++) {
                DailyPriorityListResponse cur = dpService.list(day1, operators.getFirst(), pmActor, true);
                List<ReorderDailyPriorityRequest.ReorderItem> reversed = new ArrayList<>(30);
                for (int k = cur.entries().size() - 1; k >= 0; k--) {
                    var e = cur.entries().get(k);
                    reversed.add(new ReorderDailyPriorityRequest.ReorderItem(e.id(), e.version()));
                }
                sqlCount.set(0);
                long t0 = System.nanoTime();
                tx.execute(s -> dpService.reorder(new ReorderDailyPriorityRequest(operators.getFirst(), day1, reversed), pmActor));
                reorderMs.add((System.nanoTime() - t0) / 1_000_000L);
                reorderSql = sqlCount.get();
            }

            // Measure copy of 600 entries
            sqlCount.set(0);
            long copyStart = System.nanoTime();
            CopyDailyPriorityResponse copied = tx.execute(s -> dpService.copy(
                    new CopyDailyPriorityRequest(day1, day2, null, null), "perf-copy-600", pmActor));
            long copyElapsedMs = (System.nanoTime() - copyStart) / 1_000_000L;
            int copySql = sqlCount.get();
            assertEquals(600, copied.copiedCount());

            System.out.printf(
                    "PERF_P23 listDate[p50=%dms p95=%dms sql=%d] listOp[p50=%dms p95=%dms sql=%d] "
                            + "candidates[p50=%dms p95=%dms sql=%d] reorder30[p50=%dms p95=%dms sql=%d] "
                            + "copy600[ms=%dms sql=%d]%n",
                    percentile(listDateMs, 50), percentile(listDateMs, 95), listDateSql,
                    percentile(listOpMs, 50), percentile(listOpMs, 95), listOpSql,
                    percentile(candMs, 50), percentile(candMs, 95), candSql,
                    percentile(reorderMs, 50), percentile(reorderMs, 95), reorderSql,
                    copyElapsedMs, copySql);
        });
    }

    private static long percentile(List<Long> values, int p) {
        long[] sorted = values.stream().mapToLong(Long::longValue).sorted().toArray();
        int idx = Math.min(sorted.length - 1, Math.max(0, (int) Math.ceil((p / 100.0) * sorted.length) - 1));
        return sorted[idx];
    }

    private static UUID seedUser(JdbcTemplate jdbc, String name, String login, String roleName) {
        UUID userId = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO users (id, name, login, password_hash, employee_id, department_id, active)
                VALUES (?, ?, ?, 'hash', ?, ?, TRUE)
                """,
                userId, name, login, "EMP-" + login, DEPT_ID);
        UUID roleId = jdbc.queryForObject("SELECT id FROM roles WHERE name = ?", UUID.class, roleName);
        jdbc.update("INSERT INTO user_roles (id, user_id, role_id) VALUES (?, ?, ?)",
                UUID.randomUUID(), userId, roleId);
        return userId;
    }

    private static UUID seedProduct(JdbcTemplate jdbc, String name) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO products (id, name, active) VALUES (?, ?, TRUE)", id, name);
        return id;
    }

    private static UUID seedActiveScWithStep(
            JdbcTemplate jdbc, UUID pmId, UUID scId, String scNumber, UUID prodId, int qty,
            UUID opId, String opStatus, String pieceStatus, boolean materialIssued, String rmItemId, String setHalf) {
        UUID poId = UUID.randomUUID();
        jdbc.update("INSERT INTO purchase_orders (id, po_number, source, created_by) VALUES (?, ?, 'MANUAL', ?)",
                poId, "PO-" + scNumber, pmId);
        jdbc.update("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) VALUES (?, ?, ?, 'MANUAL', 'ACTIVE', ?)",
                scId, scNumber, poId, pmId);
        return addProductToSc(jdbc, scId, prodId, qty, opId, opStatus, pieceStatus, materialIssued, rmItemId, setHalf);
    }

    private static UUID addProductToSc(
            JdbcTemplate jdbc, UUID scId, UUID prodId, int qty,
            UUID opId, String opStatus, String pieceStatus, boolean materialIssued, String rmItemId, String setHalf) {
        UUID scProdId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO sc_products (id, sc_id, product_id, quantity, rm_item_id, set_half) VALUES (?, ?, ?, ?, ?, ?)",
                scProdId, scId, prodId, qty, rmItemId, setHalf);
        UUID stepId = addStep(jdbc, scId, scProdId, 2, opId);
        UUID rmNodeId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type) VALUES (?, ?, ?, 1, 'RM')",
                rmNodeId, scId, scProdId);
        jdbc.update(
                "INSERT INTO sc_product_node_statuses (id, sc_id, sc_product_id, snapshot_step_id, node_status, updated_by) VALUES (?, ?, ?, ?, ?, ?)",
                UUID.randomUUID(), scId, scProdId, rmNodeId, materialIssued ? "DONE" : "PENDING",
                UUID.fromString("00000000-0000-0000-0000-000000000000"));
        if (materialIssued) {
            jdbc.update(
                    """
                    INSERT INTO sc_product_material (id, sc_product_id, sc_id, status, source, issued_at, override_by, override_reason)
                    VALUES (?, ?, ?, 'ISSUED', 'MANUAL', NOW(), ?, 'Seeded material issued override')
                    """,
                    UUID.randomUUID(), scProdId, scId,
                    UUID.fromString("00000000-0000-0000-0000-000000000000"));
        }
        for (int i = 1; i <= qty; i++) {
            UUID pieceId = UUID.randomUUID();
            jdbc.update(
                    "INSERT INTO pieces (id, sc_id, sc_product_id, serial_number, serial_no, status) VALUES (?, ?, ?, ?, ?, ?)",
                    pieceId, scId, scProdId, scProdId + "-" + i, i, pieceStatus);
            jdbc.update(
                    "INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) VALUES (?, ?, ?, ?, 1, ?)",
                    UUID.randomUUID(), scId, pieceId, stepId, opStatus);
        }
        return scProdId;
    }

    private static UUID addStep(JdbcTemplate jdbc, UUID scId, UUID scProdId, int order, UUID opId) {
        UUID stepId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id) VALUES (?, ?, ?, ?, 'OPERATION', ?)",
                stepId, scId, scProdId, order, opId);
        return stepId;
    }

    private static UUID findStepId(JdbcTemplate jdbc, UUID scProdId, UUID opId) {
        return jdbc.queryForObject(
                "SELECT id FROM sc_product_template_steps WHERE sc_product_id = ? AND operation_id = ?",
                UUID.class, scProdId, opId);
    }

    private static void setSecurityContext(AuthenticatedUser user) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, List.of()));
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
