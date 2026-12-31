package com.velan.production.vendor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.velan.production.integration.api.RmVendorRequestDtos.RemoteCallResult;
import com.velan.production.integration.api.RmVendorRequestDtos.RemoteDcLine;
import com.velan.production.integration.api.RmVendorRequestDtos.RmReworkCycleRemote;
import com.velan.production.integration.api.RmVendorRequestDtos.VendorDcRequestRemoteResponse;
import com.velan.production.integration.api.RmVendorRequestDtos.VendorQcVerdictPayload;
import com.velan.production.integration.api.RmVendorRequestDtos.VendorQcVerdictRemoteResponse;
import com.velan.production.integration.api.RmVendorRequestPort;
import com.velan.production.quality.api.VendorQcFinalizerPort;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.vendor.api.VendorReturnQcBridgePort.V2PieceVerdictSubmission;
import com.velan.production.vendor.internal.application.VendorReportService;
import com.velan.production.vendor.internal.application.VendorRequestService;
import com.velan.production.vendor.internal.application.VendorReturnQcService;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class VendorFlowS1S5LocalDbTests {

    private static DatabaseTestSupport.DbConfig requireLocalPgConfig() {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        String lower = cfg.jdbcUrl().toLowerCase();
        if (lower.contains("neon.tech") || (!lower.contains("localhost") && !lower.contains("127.0.0.1"))) {
            throw new IllegalStateException("SAFETY ABORT: DB test must run on local Postgres only, got: " + cfg.jdbcUrl());
        }
        return cfg;
    }

    @Test
    void v097AndV098_allowAllEightReworkStatuses_andDefaultAdminClosureSafe() throws Exception {
        var cfg = requireLocalPgConfig();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_s15_mig", (conn, schema) -> {
            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            Seed s = seedBase(jdbc, "PRODUCTION", 2);
            List<String> statuses = List.of(
                    "PENDING_ACK", "MARKED_OKAY", "RE_DISPATCHED", "CLOSED_NO_REWORK",
                    "QC_PENDING", "PASSED", "FAILED_REWORK", "PARTIALLY_RETURNED");
            int cycleNo = 1;
            for (String st : statuses) {
                jdbc.update("""
                        INSERT INTO vendor_rework_cycles (
                            id, vendor_mark_id, request_id, cycle_no, rework_ref,
                            origin, qc_mode, quantity, status
                        ) VALUES (?, ?, ?, ?, ?, 'RM', 'PRODUCTION', 1, ?)
                        """, UUID.randomUUID(), s.markId, s.requestId, cycleNo++, UUID.randomUUID(), st);
            }
            jdbc.update("""
                    INSERT INTO vendor_request_dc_lines (
                        id, vendor_mark_id, request_id, dc_id, dc_number, dc_item_id, quantity
                    ) VALUES (?, ?, ?, 'dc-1', 'SDC/1', 'item-1', 2)
                    """, UUID.randomUUID(), s.markId, s.requestId);
            var row = jdbc.queryForMap(
                    "SELECT rm_dc_line_closed, admin_closed, admin_closed_applied_qty FROM vendor_request_dc_lines WHERE vendor_mark_id = ?",
                    s.markId);
            assertNull(row.get("rm_dc_line_closed"));
            assertEquals(Boolean.FALSE, row.get("admin_closed"));
            assertEquals(0, ((Number) row.get("admin_closed_applied_qty")).intValue());
        });
    }

    @Test
    void s1_s3_verdictOutbox_missingDcItemId_sentWithWarning_deadLetterNotHidden_v2Disabled() throws Exception {
        var cfg = requireLocalPgConfig();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_s15_outbox", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            Seed s = seedBase(jdbc, "PRODUCTION", 2);
            seedDcLine(jdbc, s, "dc-1", "SDC/1", "item-1", 2, 2, 2, 0, 0, false);

            RmVendorRequestPort rmPort = mock(RmVendorRequestPort.class);
            when(rmPort.isEnabled()).thenReturn(true);
            when(rmPort.isV2Enabled()).thenReturn(true);
            when(rmPort.isReturnQcEnabled()).thenReturn(true);
            ObjectMapper mapper = JsonMapper.builder().build();
            VendorReturnQcService svc = newReturnQcService(ds, rmPort, mock(VendorQcFinalizerPort.class), mapper);

            // BOTH mode rejected on new submission
            assertThrows(ValidationException.class, () -> svc.recordV2BatchSubmissions(
                    s.markId, s.requestId, s.scId, "BOTH",
                    List.of(new V2PieceVerdictSubmission(s.poIds.get(0), s.pieceIds.get(0), "PASS", null)),
                    s.userId, Instant.now()));

            // S1: missing dcItemId on multi-line mark (ambiguous, no single-line fallback) -> dead-letters without calling RM
            seedDcLine(jdbc, s, "dc-2", "SDC/2", "item-2", 2, 0, 0, 0, 0, false);
            UUID badOutboxId = UUID.randomUUID();
            insertOutbox(jdbc, badOutboxId, s.markId, """
                    {"verdictId":"%s","requestId":"%s","passedQty":1,"rejectedQty":0,"qcMode":"PRODUCTION","action":"PASS","quantity":1}
                    """.formatted(UUID.randomUUID(), s.requestId), "PENDING");
            assertEquals(1, svc.dispatchVerdictOutboxBatch());
            verify(rmPort, never()).sendQcVerdict(any());
            assertEquals("DEAD_LETTER", jdbc.queryForObject(
                    "SELECT status FROM outbox_events WHERE id = ?", String.class, badOutboxId));
            assertEquals("FAILED", jdbc.queryForObject(
                    "SELECT verdict_send_status FROM vendor_marks WHERE id = ?", String.class, s.markId));
            jdbc.update("DELETE FROM vendor_request_dc_lines WHERE vendor_mark_id = ? AND dc_item_id = 'item-2'", s.markId);

            // S3 H3 + S1.2: pending valid row succeeds (SENT warning because pending stayed 2),
            // BUT must NOT overwrite vendor_marks.verdict_send_status from FAILED (badOutboxId is DEAD_LETTER).
            UUID goodOutboxId = UUID.randomUUID();
            UUID goodVerdictId = UUID.randomUUID();
            insertOutbox(jdbc, goodOutboxId, s.markId, """
                    {"verdictId":"%s","requestId":"%s","dcItemId":"item-1","passedQty":1,"rejectedQty":0,"qcMode":"PRODUCTION","action":"PASS","quantity":1}
                    """.formatted(goodVerdictId, s.requestId), "PENDING");
            when(rmPort.sendQcVerdict(any())).thenReturn(RemoteCallResult.ok(
                    new VendorQcVerdictRemoteResponse(goodVerdictId, s.requestId,
                            BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.valueOf(2), "OPEN"), 200));
            assertEquals(1, svc.dispatchVerdictOutboxBatch());
            assertEquals("PUBLISHED", jdbc.queryForObject(
                    "SELECT status FROM outbox_events WHERE id = ?", String.class, goodOutboxId));
            assertTrue(String.valueOf(jdbc.queryForObject(
                    "SELECT last_error FROM outbox_events WHERE id = ?", String.class, goodOutboxId))
                    .contains("delivered; RM pending count not confirmed"));
            assertEquals("FAILED", jdbc.queryForObject(
                    "SELECT verdict_send_status FROM vendor_marks WHERE id = ?", String.class, s.markId));

            // Now clear bad row to PUBLISHED and confirm normal drop sets SENT with NULL warning
            jdbc.update("UPDATE outbox_events SET status = 'PUBLISHED' WHERE id = ?", badOutboxId);
            jdbc.update("UPDATE vendor_request_dc_lines SET rm_qc_pending_qty = 1 WHERE vendor_mark_id = ?", s.markId);
            UUID dropOutboxId = UUID.randomUUID();
            UUID dropVerdictId = UUID.randomUUID();
            insertOutbox(jdbc, dropOutboxId, s.markId, """
                    {"verdictId":"%s","requestId":"%s","dcItemId":"item-1","passedQty":1,"rejectedQty":0,"qcMode":"PRODUCTION","action":"PASS","quantity":1}
                    """.formatted(dropVerdictId, s.requestId), "PENDING");
            when(rmPort.sendQcVerdict(any())).thenReturn(RemoteCallResult.ok(
                    new VendorQcVerdictRemoteResponse(dropVerdictId, s.requestId,
                            BigDecimal.valueOf(2), BigDecimal.ZERO, BigDecimal.ZERO, "CLOSED"), 200));
            assertEquals(1, svc.dispatchVerdictOutboxBatch());
            var vm = jdbc.queryForMap("SELECT verdict_send_status, verdict_send_error, rm_dc_line_closed FROM vendor_marks WHERE id = ?", s.markId);
            assertEquals("SENT", vm.get("verdict_send_status"));
            assertNull(vm.get("verdict_send_error"));
            // S3: dcStatus='CLOSED' alone never sets rm_dc_line_closed!
            assertNull(vm.get("rm_dc_line_closed"));

            // S1.3: VENDOR_DC_V2_ENABLED=false flags pending verdicts visibly
            UUID offOutboxId = UUID.randomUUID();
            insertOutbox(jdbc, offOutboxId, s.markId, """
                    {"verdictId":"%s","requestId":"%s","dcItemId":"item-1","passedQty":1,"rejectedQty":0,"qcMode":"PRODUCTION","action":"PASS","quantity":1}
                    """.formatted(UUID.randomUUID(), s.requestId), "PENDING");
            when(rmPort.isV2Enabled()).thenReturn(false);
            assertEquals(0, svc.dispatchVerdictOutboxBatch());
            assertEquals("FAILED", jdbc.queryForObject(
                    "SELECT verdict_send_status FROM vendor_marks WHERE id = ?", String.class, s.markId));
            assertTrue(String.valueOf(jdbc.queryForObject(
                    "SELECT verdict_send_error FROM vendor_marks WHERE id = ?", String.class, s.markId))
                    .contains("VENDOR_DC_V2_ENABLED"));
        });
    }

    @Test
    void s2_cancelBeforeDc_and_overLinkedMultiLineAnomaly() throws Exception {
        var cfg = requireLocalPgConfig();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_s15_s2", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            Seed s = seedBase(jdbc, "PRODUCTION", 3);
            jdbc.update("UPDATE vendor_marks SET request_id = NULL, dc_linked_quantity = 0, pending_qty = 3, status = 'WAITING_FOR_DC' WHERE id = ?", s.markId);
            jdbc.update("UPDATE piece_operations SET status = 'PENDING' WHERE id = ?", s.poIds.get(0));
            jdbc.update("UPDATE piece_operations SET status = 'READY' WHERE id = ?", s.poIds.get(1));
            jdbc.update("UPDATE piece_operations SET status = 'WAITING' WHERE id = ?", s.poIds.get(2));

            RmVendorRequestPort rmPort = mock(RmVendorRequestPort.class);
            when(rmPort.isEnabled()).thenReturn(true);
            when(rmPort.isV2Enabled()).thenReturn(true);
            VendorRequestService reqSvc = newRequestService(ds, rmPort, null);

            var cancelRes = reqSvc.cancelMarkWithRm(s.markId, s.userId);
            assertEquals(3, cancelRes.get("cancelledQuantity"));
            assertEquals(0, jdbc.queryForObject("SELECT pending_qty FROM vendor_marks WHERE id = ?", Integer.class, s.markId));
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM piece_operations WHERE vendor_mark_id = ?", Integer.class, s.markId));

            // Over-linked multi-line anomaly
            Seed s2 = seedBase(jdbc, "PRODUCTION", 4);
            VendorDcRequestRemoteResponse overRemote = new VendorDcRequestRemoteResponse(
                    s2.requestId, "DC_RAISED", "DUAL", "v-1", "Vendor A", null, s2.scNumber, "PO-1",
                    "Prod", "Op", BigDecimal.valueOf(4), null, "dc-1", "SDC/10", "item-10", "OPEN",
                    null, null, null, null, null, null, null, null,
                    "PRODUCTION", false, null, null, BigDecimal.ZERO,
                    List.of(
                            new RemoteDcLine("dc-1", "SDC/10", "item-10", "v-1", "Vendor A", BigDecimal.valueOf(3),
                                    "OPEN", BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, "HM", false),
                            new RemoteDcLine("dc-2", "SDC/11", "item-11", "v-1", "Vendor A", BigDecimal.valueOf(3),
                                    "OPEN", BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, "HM", false)));
            when(rmPort.getRequest(s2.requestId)).thenReturn(RemoteCallResult.ok(overRemote, 200));
            reqSvc.pollStatusOnce();
            var m = jdbc.queryForMap("SELECT dc_linked_quantity, return_anomaly FROM vendor_marks WHERE id = ?", s2.markId);
            assertEquals(4, ((Number) m.get("dc_linked_quantity")).intValue());
            assertTrue(String.valueOf(m.get("return_anomaly")).contains("Over-linked"));
        });
    }

    @Test
    void s3_rmMode_c3PerLineMixedBatch_c4ClosedNoReworkAndReadOnlyView_c5CycleScopedPass() throws Exception {
        var cfg = requireLocalPgConfig();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_s15_s3rm", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            Seed s = seedBase(jdbc, "RM", 4);
            seedDcLine(jdbc, s, "dc-A", "SDC/A", "line-A", 2, 2, 0, 1, 1, false);
            seedDcLine(jdbc, s, "dc-B", "SDC/B", "line-B", 2, 2, 0, 1, 1, false);
            seedTrip(jdbc, s, "line-A", 1, List.of(0, 1));
            seedTrip(jdbc, s, "line-B", 2, List.of(2, 3));

            RmVendorRequestPort rmPort = mock(RmVendorRequestPort.class);
            when(rmPort.isEnabled()).thenReturn(true);
            when(rmPort.isV2Enabled()).thenReturn(true);
            when(rmPort.isReturnQcEnabled()).thenReturn(true);
            VendorQcFinalizerPort finalizer = mock(VendorQcFinalizerPort.class);
            VendorReturnQcService svc = newReturnQcService(ds, rmPort, finalizer, JsonMapper.builder().build());

            // C3: Both lines listed separately with dcItemId
            var batches = svc.listSingleMixedBatches();
            assertEquals(2, batches.size());
            assertEquals(List.of("line-A", "line-B"), batches.stream().map(b -> b.dcItemId()).sorted().toList());

            // Resolve only line-A; mark sum reflects line-A (1+1) while line-B remains unsettled
            var resolved = svc.resolveSingleMixedBatch(s.markId, "line-A", List.of(s.poIds.get(1)), "bad", s.userId);
            assertEquals(1, resolved.passedApplied());
            assertEquals(1, resolved.rejectedApplied());
            var markSum = jdbc.queryForMap("SELECT settled_rm_passed_qty, settled_rm_rejected_qty FROM vendor_marks WHERE id = ?", s.markId);
            assertEquals(1, ((Number) markSum.get("settled_rm_passed_qty")).intValue());
            assertEquals(1, ((Number) markSum.get("settled_rm_rejected_qty")).intValue());
            assertEquals(1, svc.listSingleMixedBatches().size());
            assertEquals("line-B", svc.listSingleMixedBatches().getFirst().dcItemId());

            // C4 & C5: Two rework cycles on failed pieces (index 1 & index 3)
            jdbc.update("UPDATE piece_operations SET status = 'FAILED' WHERE id IN (?, ?)", s.poIds.get(1), s.poIds.get(3));
            jdbc.update("UPDATE pieces SET status = 'ON_HOLD_QC_FAILED' WHERE id IN (?, ?)", s.pieceIds.get(1), s.pieceIds.get(3));
            UUID c1Id = UUID.randomUUID(), c1Ref = UUID.randomUUID();
            UUID c2Id = UUID.randomUUID(), c2Ref = UUID.randomUUID();
            jdbc.update("INSERT INTO vendor_rework_cycles (id, vendor_mark_id, request_id, cycle_no, rework_ref, origin, qc_mode, quantity, status) VALUES (?, ?, ?, 1, ?, 'RM', 'RM', 1, 'PENDING_ACK')",
                    c1Id, s.markId, s.requestId, c1Ref);
            jdbc.update("INSERT INTO vendor_rework_cycles (id, vendor_mark_id, request_id, cycle_no, rework_ref, origin, qc_mode, quantity, status) VALUES (?, ?, ?, 2, ?, 'RM', 'RM', 1, 'PENDING_ACK')",
                    c2Id, s.markId, s.requestId, c2Ref);
            jdbc.update("INSERT INTO vendor_rework_cycle_pieces (rework_cycle_id, piece_operation_id, piece_id) VALUES (?, ?, ?)",
                    c1Id, s.poIds.get(1), s.pieceIds.get(1));
            jdbc.update("INSERT INTO vendor_rework_cycle_pieces (rework_cycle_id, piece_operation_id, piece_id) VALUES (?, ?, ?)",
                    c2Id, s.poIds.get(3), s.pieceIds.get(3));

            // C4: Sync CLOSED_NO_REWORK twice on cycle 2 -> exactly 1 OPEN qc_exception
            VendorDcRequestRemoteResponse rwRemote = new VendorDcRequestRemoteResponse(
                    s.requestId, "DC_RAISED", "SINGLE", "v-1", "Vendor A", null, s.scNumber, "PO-1",
                    "Prod", "Op", BigDecimal.valueOf(4), null, "dc-A", "SDC/A", "line-A", "OPEN",
                    null, null, null, null, null, null, null, null, "RM", false, null,
                    List.of(
                            new RmReworkCycleRemote(c1Ref.toString(), null, "rw-1", "MARKED_OKAY", BigDecimal.ONE,
                                    "dc-rw1", "RW/1", "v-1", "Vendor A", null, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO),
                            new RmReworkCycleRemote(c2Ref.toString(), null, "rw-2", "CLOSED_NO_REWORK", BigDecimal.ONE,
                                    null, null, null, null, null, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO)));
            svc.processPolledReturnAndDualMatch(s.markId, rwRemote);
            svc.processPolledReturnAndDualMatch(s.markId, rwRemote);

            // R2-BUG-14: MARKED_OKAY alone must NOT advance cycle 1 piece; cycle 2 piece stayed FAILED & got 1 qc_exception
            assertEquals("FAILED", jdbc.queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, s.poIds.get(1)));
            assertEquals("FAILED", jdbc.queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, s.poIds.get(3)));
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM qc_exceptions WHERE piece_id = ? AND status = 'OPEN'", Integer.class, s.pieceIds.get(3)));

            // Once cycle 1 actually reaches PASSED, cycle 1 piece advances to QC_PENDING
            VendorDcRequestRemoteResponse rwPassed = new VendorDcRequestRemoteResponse(
                    s.requestId, "DC_RAISED", "SINGLE", "v-1", "Vendor A", null, s.scNumber, "PO-1",
                    "Prod", "Op", BigDecimal.valueOf(4), null, "dc-A", "SDC/A", "line-A", "OPEN",
                    null, null, null, null, null, null, null, null, "RM", false, null,
                    List.of(
                            new RmReworkCycleRemote(c1Ref.toString(), null, "rw-1", "PASSED", BigDecimal.ONE,
                                    "dc-rw1", "RW/1", "v-1", "Vendor A", null, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE, BigDecimal.ZERO),
                            new RmReworkCycleRemote(c2Ref.toString(), null, "rw-2", "CLOSED_NO_REWORK", BigDecimal.ONE,
                                    null, null, null, null, null, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO)));
            svc.processPolledReturnAndDualMatch(s.markId, rwPassed);
            assertEquals("QC_PENDING", jdbc.queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, s.poIds.get(1)));

            // C4 read-only RM rework view works even when V2 switch is OFF
            when(rmPort.isV2Enabled()).thenReturn(false);
            assertEquals(2, svc.listRmReworkItems().size());
        });
    }

    @Test
    void s3_productionMode_reworkNoDoubleCount_duplicateGuard_andContinueH1() throws Exception {
        var cfg = requireLocalPgConfig();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_s15_s3prod", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            Seed s = seedBase(jdbc, "PRODUCTION", 2);
            seedDcLine(jdbc, s, "dc-1", "SDC/1", "item-1", 2, 2, 2, 0, 0, false);
            seedTrip(jdbc, s, "item-1", 1, List.of(0, 1));

            RmVendorRequestPort rmPort = mock(RmVendorRequestPort.class);
            when(rmPort.isEnabled()).thenReturn(true);
            when(rmPort.isV2Enabled()).thenReturn(true);
            when(rmPort.isReturnQcEnabled()).thenReturn(true);
            VendorReturnQcService svc = newReturnQcService(ds, rmPort, mock(VendorQcFinalizerPort.class), JsonMapper.builder().build());

            // Original submit: piece 0 FAIL, piece 1 FAIL -> settled_prod_rejected_qty = 2
            svc.recordV2BatchSubmissions(s.markId, s.requestId, s.scId, "PRODUCTION",
                    List.of(
                            new V2PieceVerdictSubmission(s.poIds.get(0), s.pieceIds.get(0), "FAIL", "dim out"),
                            new V2PieceVerdictSubmission(s.poIds.get(1), s.pieceIds.get(1), "FAIL", "burr")),
                    s.userId, Instant.now());
            assertEquals(2, jdbc.queryForObject("SELECT settled_prod_rejected_qty FROM vendor_marks WHERE id = ?", Integer.class, s.markId));
            assertEquals(2, jdbc.queryForObject("SELECT settled_prod_rejected_qty FROM vendor_request_dc_lines WHERE vendor_mark_id = ?", Integer.class, s.markId));

            // H1: CONTINUE (Accept as is) on original fail (piece 0) -> passed +1, rejected -1
            svc.onPmDispositionExecuted(s.poIds.get(0), s.pieceIds.get(0), "CONTINUE", "acceptable", s.userId, Instant.now());
            assertEquals(1, jdbc.queryForObject("SELECT settled_prod_passed_qty FROM vendor_marks WHERE id = ?", Integer.class, s.markId));
            assertEquals(1, jdbc.queryForObject("SELECT settled_prod_rejected_qty FROM vendor_marks WHERE id = ?", Integer.class, s.markId));

            // C6 (3A): Piece 1 goes to rework cycle 1 -> returned -> passed -> original counts NOT doubled!
            UUID c1Id = UUID.randomUUID();
            jdbc.update("INSERT INTO vendor_rework_cycles (id, vendor_mark_id, request_id, cycle_no, rework_ref, origin, qc_mode, quantity, status) VALUES (?, ?, ?, 1, ?, 'PRODUCTION', 'PRODUCTION', 1, 'RE_DISPATCHED')",
                    c1Id, s.markId, s.requestId, UUID.randomUUID());
            jdbc.update("INSERT INTO vendor_rework_cycle_pieces (rework_cycle_id, piece_operation_id, piece_id) VALUES (?, ?, ?)",
                    c1Id, s.poIds.get(1), s.pieceIds.get(1));

            svc.recordV2BatchSubmissions(s.markId, s.requestId, s.scId, "PRODUCTION",
                    List.of(new V2PieceVerdictSubmission(s.poIds.get(1), s.pieceIds.get(1), "PASS", "rw ok")),
                    s.userId, Instant.now());
            assertEquals("PASS", jdbc.queryForObject("SELECT verdict FROM vendor_rework_cycle_pieces WHERE rework_cycle_id = ?", String.class, c1Id));
            // Original settled counts stay 1 passed / 1 rejected!
            assertEquals(1, jdbc.queryForObject("SELECT settled_prod_passed_qty FROM vendor_marks WHERE id = ?", Integer.class, s.markId));
            assertEquals(1, jdbc.queryForObject("SELECT settled_prod_rejected_qty FROM vendor_marks WHERE id = ?", Integer.class, s.markId));

            // Duplicate submission on already-decided rework piece is ignored (still 1 rework verdict row for PASS)
            svc.recordV2BatchSubmissions(s.markId, s.requestId, s.scId, "PRODUCTION",
                    List.of(new V2PieceVerdictSubmission(s.poIds.get(1), s.pieceIds.get(1), "PASS", "dup")),
                    s.userId, Instant.now());
            assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM vendor_qc_verdicts WHERE piece_operation_id = ?", Integer.class, s.poIds.get(1)));
        });
    }

    @Test
    void s4_s5_cumulativeAdminClosure6Then10_pollingSupersededAndH5_m5NotFound_reportsAndExcel() throws Exception {
        var cfg = requireLocalPgConfig();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_s15_s45", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            Seed s = seedBase(jdbc, "PRODUCTION", 10);
            seedDcLine(jdbc, s, "dc-1", "SDC/100", "item-100", 10, 6, 6, 0, 0, false);
            seedTrip(jdbc, s, "item-100", 1, List.of(0, 1, 2, 3, 4, 5));

            // Serial 0 already FAILED (must stay for PM/Admin!)
            jdbc.update("UPDATE piece_operations SET status = 'FAILED' WHERE id = ?", s.poIds.get(0));
            jdbc.update("""
                    INSERT INTO vendor_qc_verdicts (
                        id, piece_operation_id, piece_id, vendor_mark_id, request_id,
                        verification_mode, verdict, apply_status, differs_from_rm, submitted_by, dc_item_id
                    ) VALUES (?, ?, ?, ?, ?, 'PRODUCTION', 'FAIL', 'APPLIED', FALSE, ?, 'item-100')
                    """, UUID.randomUUID(), s.poIds.get(0), s.pieceIds.get(0), s.markId, s.requestId, s.userId);

            RmVendorRequestPort rmPort = mock(RmVendorRequestPort.class);
            when(rmPort.isEnabled()).thenReturn(true);
            when(rmPort.isV2Enabled()).thenReturn(true);
            when(rmPort.isReturnQcEnabled()).thenReturn(true);
            VendorQcFinalizerPort finalizer = mock(VendorQcFinalizerPort.class);
            VendorReturnQcService retSvc = newReturnQcService(ds, rmPort, finalizer, JsonMapper.builder().build());

            // Closure 1: adminClosedQty = 6, actualReceivedQty = 6 -> passes only 5 QC_PENDING (serials 1..5), skips failed serial 0
            VendorDcRequestRemoteResponse c1Remote = new VendorDcRequestRemoteResponse(
                    s.requestId, "DC_RAISED", "DUAL", "v-1", "Vendor A", null, s.scNumber, "PO-1",
                    "Prod", "Op", BigDecimal.valueOf(10), null, "dc-1", "SDC/100", "item-100", "OPEN",
                    null, null, null, null, null, null, null, null, "PRODUCTION", false, null, null, BigDecimal.ZERO,
                    List.of(new RemoteDcLine("dc-1", "SDC/100", "item-100", "v-1", "Vendor A", BigDecimal.valueOf(10),
                            "OPEN", BigDecimal.valueOf(6), BigDecimal.valueOf(6), BigDecimal.ZERO, BigDecimal.ZERO,
                            null, false, BigDecimal.valueOf(6), true, BigDecimal.valueOf(6),
                            "2026-12-30T05:00:00Z", "Admin A", "First closure")));
            retSvc.processPolledReturnAndDualMatch(s.markId, c1Remote);

            var lineAfter1 = jdbc.queryForMap("SELECT admin_closed_applied_qty, settled_prod_passed_qty, rm_dc_line_closed, admin_closed_by FROM vendor_request_dc_lines WHERE vendor_mark_id = ?", s.markId);
            assertEquals(6, ((Number) lineAfter1.get("admin_closed_applied_qty")).intValue());
            assertEquals(5, ((Number) lineAfter1.get("settled_prod_passed_qty")).intValue());
            assertEquals(Boolean.FALSE, lineAfter1.get("rm_dc_line_closed"));
            assertEquals("Admin A", lineAfter1.get("admin_closed_by"));

            // Inward 4 more (serials 6..9) with adminClosedQty still 6 -> stays QC_PENDING (normal flow!)
            jdbc.update("UPDATE piece_operations SET status = 'PASSED' WHERE id IN (?, ?, ?, ?, ?)",
                    s.poIds.get(1), s.poIds.get(2), s.poIds.get(3), s.poIds.get(4), s.poIds.get(5));
            VendorDcRequestRemoteResponse inward2Remote = new VendorDcRequestRemoteResponse(
                    s.requestId, "DC_RAISED", "DUAL", "v-1", "Vendor A", null, s.scNumber, "PO-1",
                    "Prod", "Op", BigDecimal.valueOf(10), null, "dc-1", "SDC/100", "item-100", "OPEN",
                    null, null, null, null, null, null, null, null, "PRODUCTION", false, null, null, BigDecimal.ZERO,
                    List.of(new RemoteDcLine("dc-1", "SDC/100", "item-100", "v-1", "Vendor A", BigDecimal.valueOf(10),
                            "OPEN", BigDecimal.valueOf(10), BigDecimal.valueOf(4), BigDecimal.valueOf(5), BigDecimal.ZERO,
                            null, false, BigDecimal.valueOf(10), true, BigDecimal.valueOf(6),
                            "2026-12-30T05:00:00Z", "Admin A", "First closure")));
            retSvc.processPolledReturnAndDualMatch(s.markId, inward2Remote);
            assertEquals("QC_PENDING", jdbc.queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, s.poIds.get(6)));

            // Closure 2: cumulative adminClosedQty = 10 -> passes ONLY the 4 new undecided pieces (delta = 4)
            VendorDcRequestRemoteResponse c2Remote = new VendorDcRequestRemoteResponse(
                    s.requestId, "DC_RAISED", "DUAL", "v-1", "Vendor A", null, s.scNumber, "PO-1",
                    "Prod", "Op", BigDecimal.valueOf(10), null, "dc-1", "SDC/100", "item-100", "OPEN",
                    null, null, null, null, null, null, null, null, "PRODUCTION", false, null, null, BigDecimal.ZERO,
                    List.of(new RemoteDcLine("dc-1", "SDC/100", "item-100", "v-1", "Vendor A", BigDecimal.valueOf(10),
                            "OPEN", BigDecimal.valueOf(10), BigDecimal.valueOf(4), BigDecimal.valueOf(5), BigDecimal.ZERO,
                            null, false, BigDecimal.valueOf(10), true, BigDecimal.valueOf(10),
                            "2026-12-30T06:00:00Z", "Admin B", "Second closure")));
            retSvc.processPolledReturnAndDualMatch(s.markId, c2Remote);

            var lineAfter2 = jdbc.queryForMap("SELECT admin_closed_applied_qty, settled_prod_passed_qty FROM vendor_request_dc_lines WHERE vendor_mark_id = ?", s.markId);
            assertEquals(10, ((Number) lineAfter2.get("admin_closed_applied_qty")).intValue());
            assertEquals(9, ((Number) lineAfter2.get("settled_prod_passed_qty")).intValue());
            ArgumentCaptor<VendorQcVerdictPayload> cap = ArgumentCaptor.forClass(VendorQcVerdictPayload.class);
            verify(rmPort, org.mockito.Mockito.times(2)).enqueueQcVerdict(cap.capture(), any(), any());
            assertEquals(List.of(5, 4), cap.getAllValues().stream().map(p -> p.quantity()).toList());

            // S5 Item 2a: fractional returnedQty rejected visibly, never rounded
            VendorDcRequestRemoteResponse fracRemote = new VendorDcRequestRemoteResponse(
                    s.requestId, "DC_RAISED", "DUAL", "v-1", "Vendor A", null, s.scNumber, "PO-1",
                    "Prod", "Op", BigDecimal.valueOf(10), null, "dc-1", "SDC/100", "item-100", "OPEN",
                    null, null, null, null, null, null, null, null, "PRODUCTION", false, null, null, BigDecimal.ZERO,
                    List.of(new RemoteDcLine("dc-1", "SDC/100", "item-100", "v-1", "Vendor A", BigDecimal.valueOf(10),
                            "OPEN", new BigDecimal("2.5"), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO)));
            retSvc.processPolledReturnAndDualMatch(s.markId, fracRemote);
            assertTrue(String.valueOf(jdbc.queryForObject("SELECT return_anomaly FROM vendor_marks WHERE id = ?", String.class, s.markId))
                    .contains("Fractional quantity 2.5"));

            // S5 Item 1: Real DB SQL + Excel exports for all 3 reports
            VendorReportService reportSvc = new VendorReportService(new NamedParameterJdbcTemplate(ds));
            var history = reportSvc.getPieceHistory(s.scNumber, null, null);
            assertFalse(history.isEmpty());
            var rejections = reportSvc.getVendorRejections(s.vendorId, null, null);
            assertEquals(1, rejections.size());
            var pending = reportSvc.getPendingWithVendor(s.vendorId, s.scNumber, 0);
            assertEquals(1, pending.size());
            try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(reportSvc.buildPieceHistoryWorkbook(history)))) {
                assertTrue(wb.getSheetAt(0).getLastRowNum() >= 1);
            }
            try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(reportSvc.buildVendorRejectionWorkbook(rejections)))) {
                assertEquals(1, wb.getSheetAt(0).getLastRowNum());
            }
            try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(reportSvc.buildPendingWithVendorWorkbook(pending)))) {
                assertEquals(1, wb.getSheetAt(0).getLastRowNum());
            }

            // S4.0a: Superseded FAILED_REWORK cycle with child PASSED + rm_dc_line_closed=TRUE stops polling
            jdbc.update("""
                    UPDATE vendor_marks
                    SET status = 'RETURNED', pending_qty = 0, dc_linked_quantity = 10, returned_quantity = 10,
                        settled_prod_passed_qty = 9, settled_prod_rejected_qty = 1,
                        verdict_send_status = 'SENT', rm_qc_pending_qty = 0, rm_dc_line_closed = TRUE, return_anomaly = NULL
                    WHERE id = ?
                    """, s.markId);
            jdbc.update("UPDATE vendor_qc_verdicts SET rm_verdict_action = 'REWORK' WHERE piece_operation_id = ?", s.poIds.get(0));
            UUID rw1 = UUID.randomUUID();
            jdbc.update("INSERT INTO vendor_rework_cycles (id, vendor_mark_id, request_id, cycle_no, rework_ref, origin, qc_mode, quantity, status) VALUES (?, ?, ?, 1, ?, 'PRODUCTION', 'PRODUCTION', 1, 'FAILED_REWORK')",
                    rw1, s.markId, s.requestId, UUID.randomUUID());
            jdbc.update("INSERT INTO vendor_rework_cycles (id, vendor_mark_id, request_id, parent_rework_id, cycle_no, rework_ref, origin, qc_mode, quantity, status) VALUES (?, ?, ?, ?, 2, ?, 'PRODUCTION', 'PRODUCTION', 1, 'PASSED')",
                    UUID.randomUUID(), s.markId, s.requestId, rw1, UUID.randomUUID());

            // Seed a second mark returning 404 to test S5 M5 missing-request alert
            Seed s404 = seedBase(jdbc, "PRODUCTION", 1);
            when(rmPort.getRequest(s404.requestId)).thenReturn(RemoteCallResult.notFoundRequest(404, "missing"));

            VendorRequestService reqSvc = newRequestService(ds, rmPort, retSvc);
            reqSvc.pollStatusOnce();

            // First mark was NOT polled (superseded FAILED_REWORK + dcLineClosed stopped it!)
            verify(rmPort, never()).getRequest(s.requestId);
            // Second mark got visible 404 alert
            assertTrue(String.valueOf(jdbc.queryForObject("SELECT last_poll_error FROM vendor_marks WHERE id = ?", String.class, s404.markId))
                    .contains("404"));
        });
    }

    private static VendorReturnQcService newReturnQcService(
            DataSource ds, RmVendorRequestPort rmPort, VendorQcFinalizerPort finalizer, ObjectMapper mapper) {
        PlatformTransactionManager tm = Phase34DbTestFixtures.txManager(ds);
        return new VendorReturnQcService(
                new NamedParameterJdbcTemplate(ds),
                Phase34DbTestFixtures.providerOf(rmPort),
                Phase34DbTestFixtures.providerOf(finalizer),
                mapper,
                Phase34DbTestFixtures.providerOf(tm));
    }

    private static VendorRequestService newRequestService(
            DataSource ds, RmVendorRequestPort rmPort, VendorReturnQcService retSvc) {
        PlatformTransactionManager tm = Phase34DbTestFixtures.txManager(ds);
        return new VendorRequestService(
                new NamedParameterJdbcTemplate(ds),
                Phase34DbTestFixtures.providerOf(rmPort),
                Phase34DbTestFixtures.providerOf(null),
                JsonMapper.builder().build(),
                Phase34DbTestFixtures.providerOf(tm),
                Phase34DbTestFixtures.providerOf(retSvc));
    }

    private record Seed(UUID userId, UUID scId, String scNumber, UUID vendorId, UUID markId,
                        UUID requestId, List<UUID> pieceIds, List<UUID> poIds) {
    }

    private static Seed seedBase(JdbcTemplate jdbc, String mode, int qty) {
        String suf = UUID.randomUUID().toString().substring(0, 6);
        UUID secId = Phase34DbTestFixtures.seedSection(jdbc, suf);
        UUID userId = Phase34DbTestFixtures.seedUser(jdbc, secId, suf);
        UUID vendorId = Phase34DbTestFixtures.seedVendor(jdbc, "V-" + suf, "Vendor " + suf, true);
        UUID opId = Phase34DbTestFixtures.seedOperation(jdbc, secId, "OP-" + suf, "IN_HOUSE");
        String scNo = "SC-" + suf;
        UUID scId = Phase34DbTestFixtures.seedSc(jdbc, userId, scNo, "ACTIVE");
        UUID scProdId = Phase34DbTestFixtures.seedScProduct(jdbc, scId, "Prod " + suf, qty);
        UUID stepId = Phase34DbTestFixtures.seedStep(jdbc, scId, scProdId, 1, opId, null);
        UUID markId = UUID.randomUUID();
        UUID reqId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO vendor_marks (
                    id, sc_id, sc_product_id, snapshot_step_id, operation_id, vendor_id,
                    quantity, dc_linked_quantity, returned_quantity, cancelled_quantity,
                    status, created_by, request_id, verification_mode, pending_qty, send_status
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 0, 'AT_VENDOR', ?, ?, ?, 0, 'SENT')
                """, markId, scId, scProdId, stepId, opId, vendorId, qty, qty, 0, userId, reqId, mode);
        List<UUID> pieceIds = new java.util.ArrayList<>();
        List<UUID> poIds = new java.util.ArrayList<>();
        for (int i = 1; i <= qty; i++) {
            UUID pid = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status, created_at, updated_at)
                    VALUES (?, ?, ?, ?, ?, 'IN_PRODUCTION', NOW(), NOW())
                    """, pid, scId, scProdId, i, scNo + "/" + i);
            UUID poid = Phase34DbTestFixtures.seedPieceOp(jdbc, scId, pid, stepId, 1, "WAITING");
            jdbc.update("UPDATE piece_operations SET vendor_mark_id = ? WHERE id = ?", markId, poid);
            pieceIds.add(pid);
            poIds.add(poid);
        }
        return new Seed(userId, scId, scNo, vendorId, markId, reqId, pieceIds, poIds);
    }

    private static void seedDcLine(
            JdbcTemplate jdbc, Seed s, String dcId, String dcNumber, String dcItemId,
            int qty, int ret, int pend, int pass, int rej, boolean closed) {
        jdbc.update("""
                INSERT INTO vendor_request_dc_lines (
                    id, vendor_mark_id, request_id, dc_id, dc_number, dc_item_id,
                    quantity, rm_returned_qty_seen, rm_qc_pending_qty, rm_qc_passed_qty,
                    rm_qc_rejected_qty, rm_dc_line_closed
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, UUID.randomUUID(), s.markId, s.requestId, dcId, dcNumber, dcItemId,
                qty, ret, pend, pass, rej, closed);
    }

    private static void seedTrip(JdbcTemplate jdbc, Seed s, String dcItemId, int tripNo, List<Integer> indices) {
        UUID tripId = UUID.randomUUID();
        Integer prevSeen = jdbc.queryForObject(
                "SELECT COALESCE(MAX(new_qty_seen), 0) FROM vendor_return_trips WHERE vendor_mark_id = ?",
                Integer.class, s.markId);
        int prev = prevSeen != null ? prevSeen : 0;
        jdbc.update("""
                INSERT INTO vendor_return_trips (
                    id, vendor_mark_id, request_id, trip_no, prev_qty_seen, new_qty_seen, returned_qty, dc_item_id
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, tripId, s.markId, s.requestId, tripNo, prev, prev + indices.size(), indices.size(), dcItemId);
        for (int idx : indices) {
            jdbc.update("UPDATE piece_operations SET status = 'QC_PENDING' WHERE id = ?", s.poIds.get(idx));
            jdbc.update("INSERT INTO vendor_return_trip_pieces (trip_id, piece_operation_id, piece_id) VALUES (?, ?, ?)",
                    tripId, s.poIds.get(idx), s.pieceIds.get(idx));
        }
    }

    private static void insertOutbox(JdbcTemplate jdbc, UUID id, UUID markId, String json, String status) {
        jdbc.update("""
                INSERT INTO outbox_events (
                    id, aggregate_type, aggregate_id, event_type, payload, status, attempts, next_retry_at, created_at
                ) VALUES (?, 'VENDOR_MARK', ?, 'RM_VENDOR_QC_VERDICT', CAST(? AS jsonb), ?, 0, ?, ?)
                """, id, markId.toString(), json, status, Timestamp.from(Instant.now().minusSeconds(60)),
                Timestamp.from(Instant.now()));
    }
}
