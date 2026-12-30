package com.velan.production.vendor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.velan.production.execution.api.DailyPriorityEntryCompletionPort;
import com.velan.production.integration.api.RmVendorRequestDtos.RemoteCallResult;
import com.velan.production.integration.api.RmVendorRequestDtos.VendorDcRequestRemoteResponse;
import com.velan.production.integration.api.RmVendorRequestPort;
import com.velan.production.order.api.StepTolerancesReadPort;
import com.velan.production.quality.api.OpenQcPieceOperationsRequest;
import com.velan.production.quality.api.ReleaseQcPieceOperationsRequest;
import com.velan.production.quality.internal.application.QcClaimReleaseService;
import com.velan.production.quality.internal.application.QcExecutionService;
import com.velan.production.quality.internal.infrastructure.JdbcQcExecutionRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionRepository;
import com.velan.production.shared.security.SectionScopeResolver;
import com.velan.production.vendor.internal.application.VendorRequestService;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class VendorBug01And02LocalDbTests {

    private static DatabaseTestSupport.DbConfig requireLocalPgConfig() {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        String lower = cfg.jdbcUrl().toLowerCase();
        if (lower.contains("neon.tech") || (!lower.contains("localhost") && !lower.contains("127.0.0.1"))) {
            throw new IllegalStateException("SAFETY ABORT: DB test must run on local Postgres only, got: " + cfg.jdbcUrl());
        }
        return cfg;
    }

    @Test
    void bug01_pollStatusOnce_pollsMarksWithNullClosedAndNullVerdictStatus_andSkipsClosedMarks() throws Exception {
        var cfg = requireLocalPgConfig();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_bug01_poll", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);

            UUID reqRmNull = seedMark(jdbc, "RM", "WAITING_FOR_DC", null, null, 0, 2, 0, 0);
            UUID reqSingleNull = seedMark(jdbc, "SINGLE", "WAITING_FOR_DC", null, null, 0, 2, 0, 0);
            UUID reqProdNull = seedMark(jdbc, "PRODUCTION", "WAITING_FOR_DC", null, null, 0, 2, 0, 0);
            UUID reqRmClosed = seedMark(jdbc, "RM", "RETURNED", true, null, 0, 2, 2, 0);
            UUID reqProdClosed = seedMark(jdbc, "PRODUCTION", "RETURNED", true, "SENT", 0, 2, 2, 0);

            RmVendorRequestPort rmPort = mock(RmVendorRequestPort.class);
            when(rmPort.isEnabled()).thenReturn(true);
            when(rmPort.isV2Enabled()).thenReturn(true);
            when(rmPort.isReturnQcEnabled()).thenReturn(true);
            when(rmPort.getRequest(any())).thenAnswer(inv -> {
                UUID rid = inv.getArgument(0);
                return RemoteCallResult.ok(new VendorDcRequestRemoteResponse(
                        rid, "PENDING", null, null, null, null, "SC", null, "P", "OP",
                        BigDecimal.valueOf(2), null, null, null, null, null, null, null, null,
                        BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                        "RM", false, null, List.of(), BigDecimal.valueOf(2), List.of()), 200);
            });

            PlatformTransactionManager tm = Phase34DbTestFixtures.txManager(ds);
            VendorRequestService svc = new VendorRequestService(
                    new NamedParameterJdbcTemplate(ds),
                    Phase34DbTestFixtures.providerOf(rmPort),
                    Phase34DbTestFixtures.providerOf(null),
                    JsonMapper.builder().build(),
                    Phase34DbTestFixtures.providerOf(tm),
                    Phase34DbTestFixtures.providerOf(null));

            svc.pollStatusOnce();

            verify(rmPort).getRequest(reqRmNull);
            verify(rmPort).getRequest(reqSingleNull);
            verify(rmPort).getRequest(reqProdNull);
            verify(rmPort, never()).getRequest(reqRmClosed);
            verify(rmPort, never()).getRequest(reqProdClosed);
        });
    }

    @Test
    void bug02_qcOpenAndRelease_supportsVendorMarkIdWithoutTracker_andBlocksUntrackedOrPending() throws Exception {
        var cfg = requireLocalPgConfig();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_bug02_qcopen", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);

            String suf = UUID.randomUUID().toString().substring(0, 6);
            UUID secId = Phase34DbTestFixtures.seedSection(jdbc, suf);
            UUID qcUserId = Phase34DbTestFixtures.seedUser(jdbc, secId, suf);
            UUID vendorId = Phase34DbTestFixtures.seedVendor(jdbc, "V-" + suf, "Vendor " + suf, true);
            UUID opId = Phase34DbTestFixtures.seedOperation(jdbc, secId, "OP-" + suf, "VENDOR");
            String scNo = "SC-" + suf;
            UUID scId = Phase34DbTestFixtures.seedSc(jdbc, qcUserId, scNo, "ACTIVE");
            UUID scProdId = Phase34DbTestFixtures.seedScProduct(jdbc, scId, "Prod " + suf, 3);
            UUID stepId = Phase34DbTestFixtures.seedStep(jdbc, scId, scProdId, 1, opId, null);

            UUID markId = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO vendor_marks (
                        id, sc_id, sc_product_id, snapshot_step_id, operation_id, vendor_id,
                        quantity, dc_linked_quantity, returned_quantity, cancelled_quantity,
                        status, created_by, request_id, verification_mode, pending_qty, send_status
                    ) VALUES (?, ?, ?, ?, ?, ?, 2, 2, 1, 0, 'PARTIALLY_RETURNED', ?, ?, 'PRODUCTION', 0, 'SENT')
                    """, markId, scId, scProdId, stepId, opId, vendorId, qcUserId, UUID.randomUUID());

            UUID p1 = UUID.randomUUID();
            jdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status) VALUES (?, ?, ?, 1, ?, 'IN_PRODUCTION')",
                    p1, scId, scProdId, scNo + "/1");
            UUID po1 = Phase34DbTestFixtures.seedPieceOp(jdbc, scId, p1, stepId, 1, "QC_PENDING");
            jdbc.update("UPDATE piece_operations SET vendor_mark_id = ? WHERE id = ?", markId, po1);

            UUID p2 = UUID.randomUUID();
            jdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status) VALUES (?, ?, ?, 2, ?, 'IN_PRODUCTION')",
                    p2, scId, scProdId, scNo + "/2");
            UUID po2 = Phase34DbTestFixtures.seedPieceOp(jdbc, scId, p2, stepId, 1, "QC_PENDING");

            UUID p3 = UUID.randomUUID();
            jdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status) VALUES (?, ?, ?, 3, ?, 'IN_PRODUCTION')",
                    p3, scId, scProdId, scNo + "/3");
            UUID po3 = Phase34DbTestFixtures.seedPieceOp(jdbc, scId, p3, stepId, 1, "PENDING");
            jdbc.update("UPDATE piece_operations SET vendor_mark_id = ? WHERE id = ?", markId, po3);

            PermissionRepository permRepo = mock(PermissionRepository.class);
            when(permRepo.isUserActive(qcUserId)).thenReturn(true);
            when(permRepo.findRolePermissions(qcUserId)).thenReturn(Set.of("QC_MEASUREMENTS_WRITE"));
            when(permRepo.findUserSections(qcUserId)).thenReturn(Set.of(secId));
            SectionScopeResolver scopeResolver = new SectionScopeResolver(permRepo);

            JdbcQcExecutionRepository repo = new JdbcQcExecutionRepository(Phase34DbTestFixtures.providerOf(jdbc));
            PlatformTransactionManager tm = Phase34DbTestFixtures.txManager(ds);
            StepTolerancesReadPort tolPort = s -> List.of();
            AuditService audit = mock(AuditService.class);
            DailyPriorityEntryCompletionPort compPort = mock(DailyPriorityEntryCompletionPort.class);
            Clock clock = Clock.fixed(Instant.parse("2026-12-30T11:00:00Z"), ZoneOffset.UTC);

            QcExecutionService qcSvc = new QcExecutionService(
                    repo, scopeResolver, null, audit, JsonMapper.builder().build(), clock,
                    tolPort, null, null, null, new TransactionTemplate(tm), compPort, null, null);
            QcClaimReleaseService relSvc = new QcClaimReleaseService(
                    repo, scopeResolver, null, null, audit, JsonMapper.builder().build(), clock);

            AuthenticatedUser actor = new AuthenticatedUser(qcUserId, "qc-" + suf, List.of("QC"), false);

            var opened = qcSvc.open(new OpenQcPieceOperationsRequest(scProdId, stepId, List.of(po1)), "open-po1", actor);
            assertEquals(1, opened.openedCount());
            assertEquals("QC_IN_PROGRESS", jdbc.queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, po1));

            relSvc.release(new ReleaseQcPieceOperationsRequest(scProdId, stepId, List.of(po1), "Releasing vendor mark QC claim for test"), "rel-po1", actor);
            assertEquals("QC_PENDING", jdbc.queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, po1));

            var reopened = qcSvc.open(new OpenQcPieceOperationsRequest(scProdId, stepId, List.of(po1)), "reopen-po1", actor);
            assertEquals(1, reopened.openedCount());

            BusinessRuleException exUntracked = assertThrows(BusinessRuleException.class,
                    () -> qcSvc.open(new OpenQcPieceOperationsRequest(scProdId, stepId, List.of(po2)), "open-po2", actor));
            assertTrue(exUntracked.getMessage().contains("vendor_dc_tracker_id"));

            BusinessRuleException exPending = assertThrows(BusinessRuleException.class,
                    () -> qcSvc.open(new OpenQcPieceOperationsRequest(scProdId, stepId, List.of(po3)), "open-po3", actor));
            assertTrue(exPending.getMessage().contains("vendor mark"));
        });
    }

    private static UUID seedMark(
            JdbcTemplate jdbc, String mode, String status, Boolean closed,
            String verdictStatus, Integer rmQcPend, int qty, int passed, int rejected) {
        String suf = UUID.randomUUID().toString().substring(0, 6);
        UUID secId = Phase34DbTestFixtures.seedSection(jdbc, suf);
        UUID userId = Phase34DbTestFixtures.seedUser(jdbc, secId, suf);
        UUID vendorId = Phase34DbTestFixtures.seedVendor(jdbc, "V-" + suf, "Vendor " + suf, true);
        UUID opId = Phase34DbTestFixtures.seedOperation(jdbc, secId, "OP-" + suf, "VENDOR");
        UUID scId = Phase34DbTestFixtures.seedSc(jdbc, userId, "SC-" + suf, "ACTIVE");
        UUID scProdId = Phase34DbTestFixtures.seedScProduct(jdbc, scId, "Prod " + suf, qty);
        UUID stepId = Phase34DbTestFixtures.seedStep(jdbc, scId, scProdId, 1, opId, null);
        UUID markId = UUID.randomUUID();
        UUID reqId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO vendor_marks (
                    id, sc_id, sc_product_id, snapshot_step_id, operation_id, vendor_id,
                    quantity, dc_linked_quantity, returned_quantity, cancelled_quantity,
                    status, created_by, request_id, verification_mode, pending_qty, send_status,
                    rm_dc_line_closed, verdict_send_status, rm_qc_pending_qty,
                    settled_rm_passed_qty, settled_rm_rejected_qty,
                    settled_prod_passed_qty, settled_prod_rejected_qty
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 0, ?, ?, ?, ?, 0, 'SENT', ?, ?, ?, ?, ?, ?, ?)
                """,
                markId, scId, scProdId, stepId, opId, vendorId,
                qty, qty, "RETURNED".equals(status) ? qty : 0, status, userId, reqId, mode,
                closed, verdictStatus, rmQcPend,
                "PRODUCTION".equals(mode) ? 0 : passed, "PRODUCTION".equals(mode) ? 0 : rejected,
                "PRODUCTION".equals(mode) ? passed : 0, "PRODUCTION".equals(mode) ? rejected : 0);
        return reqId;
    }
}
