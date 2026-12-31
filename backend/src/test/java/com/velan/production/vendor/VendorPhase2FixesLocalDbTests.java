package com.velan.production.vendor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.velan.production.integration.api.RmScPollCompletedEvent;
import com.velan.production.integration.api.RmVendorRequestDtos.RemoteCallResult;
import com.velan.production.integration.api.RmVendorRequestDtos.RemoteDcLine;
import com.velan.production.integration.api.RmVendorRequestDtos.RmReworkCycleRemote;
import com.velan.production.integration.api.RmVendorRequestDtos.VendorDcRequestRemoteResponse;
import com.velan.production.integration.api.RmVendorRequestPort;
import com.velan.production.order.internal.application.RmScSyncReconciliationService;
import com.velan.production.quality.api.ExceptionExecutionCommand;
import com.velan.production.quality.api.VendorQcFinalizerPort;
import com.velan.production.quality.api.VendorQcFinalizerPort.FinalizedPieceVerdict;
import com.velan.production.quality.api.domain.ExecutionType;
import com.velan.production.quality.api.domain.ReturnMode;
import com.velan.production.quality.internal.application.QcExceptionService;
import com.velan.production.quality.internal.application.ReplacementReleaseService;
import com.velan.production.quality.internal.application.ReturnExecutionService;
import com.velan.production.quality.internal.application.S6AttentionWorkflowService;
import com.velan.production.quality.internal.infrastructure.JdbcExceptionExecutionRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionService;
import com.velan.production.vendor.internal.application.VendorRequestService;
import com.velan.production.vendor.internal.application.VendorReturnQcService;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class VendorPhase2FixesLocalDbTests {

    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-30T12:00:00Z"), ZoneOffset.UTC);

    private static DatabaseTestSupport.DbConfig requireLocalPgConfig() {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        String lower = cfg.jdbcUrl().toLowerCase();
        if (lower.contains("neon.tech") || (!lower.contains("localhost") && !lower.contains("127.0.0.1"))) {
            throw new IllegalStateException("SAFETY ABORT: DB test must run on local Postgres only, got: " + cfg.jdbcUrl());
        }
        return cfg;
    }

    @Test
    void bug06_returnToVendorAndInHouse_allThreeVariants_includingVendorInRange() throws Exception {
        var cfg = requireLocalPgConfig();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_bug06_ret", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            TransactionTemplate tx = new TransactionTemplate(Phase34DbTestFixtures.txManager(ds));

            String suf = UUID.randomUUID().toString().substring(0, 6);
            UUID secId = Phase34DbTestFixtures.seedSection(jdbc, suf);
            UUID pmId = Phase34DbTestFixtures.seedUser(jdbc, secId, "pm-" + suf);
            UUID opIh = Phase34DbTestFixtures.seedOperation(jdbc, secId, "IH-" + suf, "IN_HOUSE");
            UUID opV1 = Phase34DbTestFixtures.seedOperation(jdbc, secId, "V1-" + suf, "VENDOR");
            UUID opV2 = Phase34DbTestFixtures.seedOperation(jdbc, secId, "V2-" + suf, "VENDOR");
            UUID opQc = Phase34DbTestFixtures.seedOperation(jdbc, secId, "QC-" + suf, "QC");
            UUID scId = Phase34DbTestFixtures.seedSc(jdbc, pmId, "SC-B06-" + suf, "ACTIVE");
            UUID scProdId = Phase34DbTestFixtures.seedScProduct(jdbc, scId, "Prod-B06-" + suf, 6);

            UUID s1 = Phase34DbTestFixtures.seedStep(jdbc, scId, scProdId, 1, opIh, null);
            UUID s2 = Phase34DbTestFixtures.seedStep(jdbc, scId, scProdId, 2, opV1, null);
            UUID s3 = Phase34DbTestFixtures.seedStep(jdbc, scId, scProdId, 3, opV2, null);
            UUID s4 = Phase34DbTestFixtures.seedStep(jdbc, scId, scProdId, 4, opQc, null);

            JdbcExceptionExecutionRepository repo = new JdbcExceptionExecutionRepository(Phase34DbTestFixtures.providerOf(jdbc));
            PermissionService perm = mock(PermissionService.class);
            when(perm.has("QC_DISPOSITION_DECIDE")).thenReturn(true);
            ReturnExecutionService retSvc = new ReturnExecutionService(
                    repo, perm, null, mock(AuditService.class), JsonMapper.builder().build(), FIXED_CLOCK);
            AuthenticatedUser pm = new AuthenticatedUser(pmId, "pm-" + suf, List.of("PM"), false);

            // Verify S6AttentionWorkflowService.getAttentionOptions() includes VENDOR step s2
            S6AttentionWorkflowService s6 = new S6AttentionWorkflowService(
                    Phase34DbTestFixtures.providerOf(jdbc),
                    mock(QcExceptionService.class),
                    mock(com.velan.production.quality.internal.application.ExceptionExecutionDispatcherService.class),
                    mock(ReplacementReleaseService.class),
                    Phase34DbTestFixtures.providerOf(null),
                    Phase34DbTestFixtures.providerOf(perm),
                    Phase34DbTestFixtures.providerOf(FIXED_CLOCK),
                    Phase34DbTestFixtures.providerOf(null));
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> earlier = (List<Map<String, Object>>) s6.getAttentionOptions(scProdId, s3).get("earlierOperations");
            assertTrue(earlier.stream().anyMatch(m -> "VENDOR".equals(m.get("operation_kind")) && s2.equals(m.get("snapshot_step_id"))));

            Object[][] matrix = {
                    {1, ReturnMode.RANGE, s1},
                    {2, ReturnMode.RANGE, s2},
                    {3, ReturnMode.SINGLE_SKIP, s1},
                    {4, ReturnMode.SINGLE_SKIP, s2},
                    {5, ReturnMode.SINGLE_PLUS_FAILED, s1},
                    {6, ReturnMode.SINGLE_PLUS_FAILED, s2},
            };

            for (Object[] row : matrix) {
                int serial = (int) row[0];
                ReturnMode mode = (ReturnMode) row[1];
                UUID target = (UUID) row[2];
                UUID exId = seedFailedPieceAtStep3(jdbc, scId, scProdId, pmId, suf, serial, s1, s2, s3, s4);

                tx.executeWithoutResult(st -> retSvc.executeBulk(
                        List.of(new ExceptionExecutionCommand(exId, ExecutionType.RETURN, target, null, "BUG-06 test " + mode, 1L, List.of(), List.of(), mode)),
                        "bug06-" + serial, pm));

                assertEquals("EXECUTED", jdbc.queryForObject("SELECT status FROM qc_exceptions WHERE id = ?", String.class, exId));
                assertEquals(mode.name(), jdbc.queryForObject("SELECT return_mode FROM qc_exceptions WHERE id = ?", String.class, exId));
                UUID pieceId = jdbc.queryForObject("SELECT piece_id FROM qc_exceptions WHERE id = ?", UUID.class, exId);
                assertEquals("IN_PRODUCTION_REWORK", jdbc.queryForObject("SELECT status FROM pieces WHERE id = ?", String.class, pieceId));
                assertEquals(1, jdbc.queryForObject(
                        "SELECT COUNT(*) FROM piece_operations WHERE piece_id = ? AND snapshot_step_id = ? AND attempt_no = 2 AND status = 'WAITING'",
                        Integer.class, pieceId, target));
                if (mode == ReturnMode.RANGE && target.equals(s1)) {
                    assertEquals(1, jdbc.queryForObject(
                            "SELECT COUNT(*) FROM piece_operations WHERE piece_id = ? AND snapshot_step_id = ? AND attempt_no = 2 AND status = 'PENDING'",
                            Integer.class, pieceId, s2));
                    assertEquals(1, jdbc.queryForObject(
                            "SELECT COUNT(*) FROM piece_operations WHERE piece_id = ? AND snapshot_step_id = ? AND attempt_no = 2 AND status = 'PENDING'",
                            Integer.class, pieceId, s3));
                } else if (mode == ReturnMode.SINGLE_PLUS_FAILED) {
                    assertEquals(1, jdbc.queryForObject(
                            "SELECT COUNT(*) FROM piece_operations WHERE piece_id = ? AND snapshot_step_id = ? AND attempt_no = 2 AND status = 'PENDING'",
                            Integer.class, pieceId, s3));
                }
            }
        });
    }

    @Test
    void bug08_markedOkayWithoutDcStillPolls_andSyncsNewVendorReworkAndVendorChanged() throws Exception {
        var cfg = requireLocalPgConfig();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_bug08_rw", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            NamedParameterJdbcTemplate named = new NamedParameterJdbcTemplate(ds);
            PlatformTransactionManager tm = Phase34DbTestFixtures.txManager(ds);

            SeedMark s = seedRmMark(jdbc, "Old Vendor Works", "rm-v-old", 2);
            jdbc.update("UPDATE vendor_marks SET status = 'RETURNED', returned_quantity = 2, rm_returned_qty_seen = 2, rm_dc_line_closed = TRUE, settled_rm_rejected_qty = 2 WHERE id = ?", s.markId);
            UUID rwRef = UUID.randomUUID();
            UUID rwId = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO vendor_rework_cycles (id, vendor_mark_id, request_id, cycle_no, rework_ref, origin, qc_mode, quantity, status, rework_dc_number)
                    VALUES (?, ?, ?, 1, ?, 'RM', 'RM', 2, 'MARKED_OKAY', NULL)
                    """, rwId, s.markId, s.reqId, rwRef);

            RmVendorRequestPort rmPort = mock(RmVendorRequestPort.class);
            when(rmPort.isEnabled()).thenReturn(true);
            when(rmPort.isV2Enabled()).thenReturn(true);
            when(rmPort.isReturnQcEnabled()).thenReturn(true);
            when(rmPort.getRequest(eq(s.reqId))).thenReturn(RemoteCallResult.ok(
                    new VendorDcRequestRemoteResponse(
                            s.reqId, "DC_RAISED", "SINGLE", "rm-v-old", "Old Vendor Works", null, s.scNumber, "PO-1",
                            "Prod", "Op", BigDecimal.valueOf(2), null, "dc-orig", "SDC/2627/0003", "line-orig", "CLOSED",
                            null, null, null, BigDecimal.valueOf(2), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.valueOf(2),
                            BigDecimal.valueOf(2), "RM", true, null,
                            List.of(new RmReworkCycleRemote(
                                    rwRef.toString(), null, "rw-item-1", "PASSED", BigDecimal.valueOf(2),
                                    "dc-new", "SDC/2627/0004", "rm-v-new", "New Vendor Works", "2026-12-30T11:00:00Z",
                                    BigDecimal.valueOf(2), BigDecimal.ZERO, BigDecimal.valueOf(2), BigDecimal.ZERO)),
                            BigDecimal.ZERO, List.of()), 200));

            VendorQcFinalizerPort finalizer = mock(VendorQcFinalizerPort.class);
            VendorReturnQcService returnQcSvc = new VendorReturnQcService(
                    named, Phase34DbTestFixtures.providerOf(rmPort), Phase34DbTestFixtures.providerOf(finalizer),
                    JsonMapper.builder().build(), Phase34DbTestFixtures.providerOf(tm));
            VendorRequestService reqSvc = new VendorRequestService(
                    named, Phase34DbTestFixtures.providerOf(rmPort),
                    Phase34DbTestFixtures.providerOf(null),
                    JsonMapper.builder().build(),
                    Phase34DbTestFixtures.providerOf(tm),
                    Phase34DbTestFixtures.providerOf(returnQcSvc));

            int polled = reqSvc.pollStatusOnce();
            assertEquals(1, polled, "MARKED_OKAY cycle with rework_dc_number=NULL must keep polling");

            Map<String, Object> rw = jdbc.queryForMap(
                    "SELECT status, rework_dc_number, rework_vendor_name, rework_vendor_changed, rework_vendor_change_note FROM vendor_rework_cycles WHERE id = ?", rwId);
            assertEquals("PASSED", rw.get("status"));
            assertEquals("SDC/2627/0004", rw.get("rework_dc_number"));
            assertEquals("New Vendor Works", rw.get("rework_vendor_name"));
            assertEquals(Boolean.TRUE, rw.get("rework_vendor_changed"));
            assertTrue(String.valueOf(rw.get("rework_vendor_change_note")).contains("Old Vendor Works"));
            assertTrue(String.valueOf(rw.get("rework_vendor_change_note")).contains("New Vendor Works"));
        });
    }

    @Test
    void rmReworkPassedMovesPieceOn_closedNoReworkCreatesAttention_andNoFalseAnomaly() throws Exception {
        var cfg = requireLocalPgConfig();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_rm_rw_auto", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            NamedParameterJdbcTemplate named = new NamedParameterJdbcTemplate(ds);

            SeedMark s = seedRmMark(jdbc, "Vendor A", "rm-v-a", 2);
            jdbc.update("UPDATE vendor_marks SET status = 'RETURNED', returned_quantity = 2, settled_rm_rejected_qty = 2 WHERE id = ?", s.markId);
            jdbc.update("""
                    INSERT INTO vendor_request_dc_lines (
                        id, vendor_mark_id, request_id, dc_id, dc_number, dc_item_id,
                        quantity, dc_status, rm_returned_qty_seen, rm_qc_pending_qty,
                        rm_qc_passed_qty, rm_qc_rejected_qty, settled_rm_passed_qty, settled_rm_rejected_qty
                    ) VALUES (?, ?, ?, 'dc-1', 'SDC/2627/0002', 'line-1', 2, 'CLOSED', 2, 0, 0, 2, 0, 2)
                    """, UUID.randomUUID(), s.markId, s.reqId);
            jdbc.update("UPDATE piece_operations SET status = 'FAILED', vendor_mark_id = ? WHERE id IN (?, ?)",
                    s.markId, s.poIds.get(0), s.poIds.get(1));
            jdbc.update("UPDATE pieces SET status = 'ON_HOLD_QC_FAILED' WHERE id IN (?, ?)",
                    s.pieceIds.get(0), s.pieceIds.get(1));

            RmVendorRequestPort rmPort = mock(RmVendorRequestPort.class);
            when(rmPort.isEnabled()).thenReturn(true);
            when(rmPort.isV2Enabled()).thenReturn(true);
            when(rmPort.isReturnQcEnabled()).thenReturn(true);
            VendorQcFinalizerPort finalizer = mock(VendorQcFinalizerPort.class);
            VendorReturnQcService svc = new VendorReturnQcService(
                    named, Phase34DbTestFixtures.providerOf(rmPort), Phase34DbTestFixtures.providerOf(finalizer),
                    JsonMapper.builder().build(), Phase34DbTestFixtures.providerOf(Phase34DbTestFixtures.txManager(ds)));

            UUID ref1 = UUID.randomUUID();
            UUID ref2 = UUID.randomUUID();
            // Simulate RM line reporting 2 pass + 2 reject alongside reworkCycles (previously triggered false anomaly!)
            VendorDcRequestRemoteResponse remote = new VendorDcRequestRemoteResponse(
                    s.reqId, "DC_RAISED", "SINGLE", "rm-v-a", "Vendor A", null, s.scNumber, "PO-1",
                    "Prod", "Op", BigDecimal.valueOf(2), null, "dc-1", "SDC/2627/0002", "line-1", "CLOSED",
                    null, null, null, BigDecimal.valueOf(2), BigDecimal.ZERO, BigDecimal.valueOf(2), BigDecimal.valueOf(2),
                    BigDecimal.valueOf(2), "RM", false, null,
                    List.of(
                            new RmReworkCycleRemote(ref1.toString(), null, "rw-1", "PASSED", BigDecimal.ONE,
                                    "dc-1", "SDC/2627/0002", "rm-v-a", "Vendor A", "2026-12-30T11:00:00Z",
                                    BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE, BigDecimal.ZERO),
                            new RmReworkCycleRemote(ref2.toString(), null, "rw-2", "CLOSED_NO_REWORK", BigDecimal.ONE,
                                    null, null, null, null, null,
                                    BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO)),
                    BigDecimal.ZERO,
                    List.of(new RemoteDcLine(
                            "dc-1", "SDC/2627/0002", "line-1", "rm-v-a", "Vendor A", BigDecimal.valueOf(2),
                            "CLOSED", BigDecimal.valueOf(2), BigDecimal.ZERO, BigDecimal.valueOf(2), BigDecimal.valueOf(2),
                            null, false, BigDecimal.valueOf(2), false, null, null, null, null)));

            svc.processPolledReturnAndDualMatch(s.markId, remote);

            // 1) NO false anomaly when reworkCycles explains rejected -> passed
            assertNull(jdbc.queryForObject("SELECT return_anomaly FROM vendor_marks WHERE id = ?", String.class, s.markId));
            // 2) Both RM-origin rework cycles auto-linked their failed piece
            assertEquals(2, jdbc.queryForObject(
                    "SELECT COUNT(*) FROM vendor_rework_cycle_pieces vrcp JOIN vendor_rework_cycles vrc ON vrc.id = vrcp.rework_cycle_id WHERE vrc.vendor_mark_id = ?",
                    Integer.class, s.markId));
            // 3) Cycle 1 PASSED piece finalized as PASS
            @SuppressWarnings("unchecked")
            ArgumentCaptor<List<FinalizedPieceVerdict>> cap = ArgumentCaptor.forClass(List.class);
            verify(finalizer).finalizeApprovedPieceVerdicts(cap.capture(), any(), any(), eq(false));
            assertEquals(1, cap.getValue().size());
            assertEquals("PASS", cap.getValue().getFirst().verdict());
            // 4) Cycle 2 CLOSED_NO_REWORK piece inserted into qc_exceptions (Attention)
            assertEquals(1, jdbc.queryForObject(
                    "SELECT COUNT(*) FROM qc_exceptions WHERE sc_id = ? AND status = 'OPEN'", Integer.class, s.scId));
        });
    }

    @Test
    void bug09_syncReconciliation_treatsSetQtyAsTotalPieces_andLeavesOddOrFractionalRejected() throws Exception {
        var cfg = requireLocalPgConfig();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_bug09_sets", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            NamedParameterJdbcTemplate named = new NamedParameterJdbcTemplate(ds);

            String suf = UUID.randomUUID().toString().substring(0, 6);
            UUID secId = Phase34DbTestFixtures.seedSection(jdbc, suf);
            UUID userId = Phase34DbTestFixtures.seedUser(jdbc, secId, suf);
            UUID scId = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO sc_headers (id, sc_number, status, source, rm_sc_ref, created_by, version, created_at, updated_at)
                    VALUES (?, ?, 'DRAFT_INTAKE', 'RM', ?, ?, 0, NOW(), NOW())
                    """, scId, "SC-SET6-" + suf, "rm-sc-set6", userId);
            UUID prodHm = UUID.randomUUID();
            UUID prodLm = UUID.randomUUID();
            jdbc.update("INSERT INTO products (id, name, active, created_at, updated_at) VALUES (?, ?, TRUE, NOW(), NOW())", prodHm, "Valve Set hm " + suf);
            jdbc.update("INSERT INTO products (id, name, active, created_at, updated_at) VALUES (?, ?, TRUE, NOW(), NOW())", prodLm, "Valve Set lm " + suf);
            UUID spHm = UUID.randomUUID(), spLm = UUID.randomUUID();
            jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity, rm_item_id, set_half, design_confirmed, is_stock, version) VALUES (?, ?, ?, 3, 'rm-item-6', 'HM', FALSE, FALSE, 0)", spHm, scId, prodHm);
            jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity, rm_item_id, set_half, design_confirmed, is_stock, version) VALUES (?, ?, ?, 3, 'rm-item-6', 'LM', FALSE, FALSE, 0)", spLm, scId, prodLm);

            String rawJson = """
                    {
                      "rmScId": "rm-sc-set6",
                      "scNumber": "SC-SET6",
                      "rmItems": [
                        {"rmItemId": "rm-item-6", "partName": "Valve Set", "quantity": 6, "isSet": true},
                        {"rmItemId": "rm-item-odd", "partName": "Odd Set", "quantity": 3, "isSet": true},
                        {"rmItemId": "rm-item-frac", "partName": "Frac Set", "quantity": 4.5, "isSet": true}
                      ]
                    }
                    """;
            jdbc.update("""
                    INSERT INTO rm_inbox_events (id, entity_type, external_id, payload_hash, normalized_payload, raw_payload, status, first_seen_at, last_seen_at, retry_count)
                    VALUES (?, 'SC', 'rm-sc-set6', ?, '{}'::jsonb, ?::jsonb, 'CONSUMED', NOW(), NOW(), 0)
                    """, UUID.randomUUID(), "a".repeat(64), rawJson);

            RmScSyncReconciliationService recon = new RmScSyncReconciliationService(
                    named, JsonMapper.builder().build(), null, "");
            recon.onRmScPollCompleted(new RmScPollCompletedEvent(
                    Instant.parse("2026-12-30T12:00:00Z"), Instant.parse("2026-12-30T12:00:05Z"),
                    true, List.of("rm-sc-set6"), List.of()));

            assertEquals(3, jdbc.queryForObject("SELECT quantity FROM sc_products WHERE id = ?", Integer.class, spHm));
            assertEquals(3, jdbc.queryForObject("SELECT quantity FROM sc_products WHERE id = ?", Integer.class, spLm));
            // Odd and fractional set items must NOT be auto-inserted as unsplit rows
            assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM sc_products WHERE sc_id = ?", Integer.class, scId));
        });
    }

    @Test
    void r2Bug13_optionBCompletion_transitionsReworkPieceToInProductionWithoutNullEventType() throws Exception {
        var cfg = requireLocalPgConfig();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_r2_bug13", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            TransactionTemplate tx = new TransactionTemplate(Phase34DbTestFixtures.txManager(ds));

            String suf = UUID.randomUUID().toString().substring(0, 6);
            UUID secId = Phase34DbTestFixtures.seedSection(jdbc, suf);
            UUID pmId = Phase34DbTestFixtures.seedUser(jdbc, secId, "pm-" + suf);
            UUID opIh = Phase34DbTestFixtures.seedOperation(jdbc, secId, "IH-" + suf, "IN_HOUSE");
            UUID opV1 = Phase34DbTestFixtures.seedOperation(jdbc, secId, "V1-" + suf, "VENDOR");
            UUID opV2 = Phase34DbTestFixtures.seedOperation(jdbc, secId, "V2-" + suf, "VENDOR");
            UUID opQc = Phase34DbTestFixtures.seedOperation(jdbc, secId, "QC-" + suf, "QC");
            UUID scId = Phase34DbTestFixtures.seedSc(jdbc, pmId, "SC-B13-" + suf, "ACTIVE");
            UUID scProdId = Phase34DbTestFixtures.seedScProduct(jdbc, scId, "Prod-B13-" + suf, 2);

            UUID s1 = Phase34DbTestFixtures.seedStep(jdbc, scId, scProdId, 1, opIh, null);
            UUID s2 = Phase34DbTestFixtures.seedStep(jdbc, scId, scProdId, 2, opV1, null);
            UUID s3 = Phase34DbTestFixtures.seedStep(jdbc, scId, scProdId, 3, opV2, null);
            UUID s4 = Phase34DbTestFixtures.seedStep(jdbc, scId, scProdId, 4, opQc, null);

            UUID pRework = UUID.randomUUID();
            UUID pExtra = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status, created_at, updated_at)
                    VALUES (?, ?, ?, 1, ?, 'IN_PRODUCTION_REWORK', NOW(), NOW()),
                           (?, ?, ?, 2, ?, 'IN_PRODUCTION_EXTRA_PROCESS', NOW(), NOW())
                    """, pRework, scId, scProdId, "B13-" + suf + "-001", pExtra, scId, scProdId, "B13-" + suf + "-002");
            Phase34DbTestFixtures.seedPieceOp(jdbc, scId, pRework, s1, 2, "PASSED");
            Phase34DbTestFixtures.seedPieceOp(jdbc, scId, pRework, s2, 2, "PENDING");
            Phase34DbTestFixtures.seedPieceOp(jdbc, scId, pRework, s3, 2, "PENDING");
            Phase34DbTestFixtures.seedPieceOp(jdbc, scId, pRework, s4, 1, "PENDING");
            Phase34DbTestFixtures.seedPieceOp(jdbc, scId, pExtra, s1, 1, "PASSED");
            Phase34DbTestFixtures.seedPieceOp(jdbc, scId, pExtra, s4, 1, "PENDING");

            var publisher = mock(org.springframework.context.ApplicationEventPublisher.class);
            var completion = new com.velan.production.execution.internal.application.OptionBCompletionService(jdbc, publisher);

            tx.executeWithoutResult(st -> completion.recalculateForPieces(List.of(pRework, pExtra), pmId));

            assertEquals("IN_PRODUCTION", jdbc.queryForObject("SELECT status FROM pieces WHERE id = ?", String.class, pRework));
            assertEquals("IN_PRODUCTION", jdbc.queryForObject("SELECT status FROM pieces WHERE id = ?", String.class, pExtra));
            assertEquals(2, jdbc.queryForObject(
                    "SELECT COUNT(*) FROM piece_events WHERE sc_id = ? AND event_type = 'PIECE_RESUMED' AND to_status = 'IN_PRODUCTION'",
                    Integer.class, scId));
        });
    }

    @Test
    void r2Bug14_markedOkayAloneDoesNotAdvancePieceOrStopPolling() throws Exception {
        var cfg = requireLocalPgConfig();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_r2_bug14", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            NamedParameterJdbcTemplate named = new NamedParameterJdbcTemplate(ds);
            PlatformTransactionManager tm = Phase34DbTestFixtures.txManager(ds);

            SeedMark s = seedRmMark(jdbc, "Vendor A", "rm-v-a", 1);
            jdbc.update("UPDATE vendor_marks SET status = 'RETURNED', returned_quantity = 1, rm_returned_qty_seen = 1, rm_dc_line_closed = FALSE, settled_rm_rejected_qty = 1 WHERE id = ?", s.markId);
            jdbc.update("UPDATE piece_operations SET status = 'FAILED', vendor_mark_id = ? WHERE id = ?", s.markId, s.poIds.get(0));
            jdbc.update("UPDATE pieces SET status = 'ON_HOLD_QC_FAILED' WHERE id = ?", s.pieceIds.get(0));

            UUID rwRef = UUID.randomUUID();
            RmVendorRequestPort rmPort = mock(RmVendorRequestPort.class);
            when(rmPort.isEnabled()).thenReturn(true);
            when(rmPort.isV2Enabled()).thenReturn(true);
            when(rmPort.isReturnQcEnabled()).thenReturn(true);
            when(rmPort.getRequest(eq(s.reqId))).thenReturn(RemoteCallResult.ok(
                    new VendorDcRequestRemoteResponse(
                            s.reqId, "DC_RAISED", "SINGLE", "rm-v-a", "Vendor A", null, s.scNumber, "PO-1",
                            "Prod", "Op", BigDecimal.ONE, null, "dc-1", "SDC/1", "line-1", "PARTIALLY_RETURNED",
                            null, null, null, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE,
                            BigDecimal.ONE, "RM", false, null,
                            List.of(new RmReworkCycleRemote(
                                    rwRef.toString(), null, "rw-item-1", "MARKED_OKAY", BigDecimal.ONE,
                                    null, null, null, null, null,
                                    BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO)),
                            BigDecimal.ZERO, List.of()), 200));

            VendorQcFinalizerPort finalizer = mock(VendorQcFinalizerPort.class);
            VendorReturnQcService returnQcSvc = new VendorReturnQcService(
                    named, Phase34DbTestFixtures.providerOf(rmPort), Phase34DbTestFixtures.providerOf(finalizer),
                    JsonMapper.builder().build(), Phase34DbTestFixtures.providerOf(tm));
            VendorRequestService reqSvc = new VendorRequestService(
                    named, Phase34DbTestFixtures.providerOf(rmPort),
                    Phase34DbTestFixtures.providerOf(null),
                    JsonMapper.builder().build(),
                    Phase34DbTestFixtures.providerOf(tm),
                    Phase34DbTestFixtures.providerOf(returnQcSvc));

            assertEquals(1, reqSvc.pollStatusOnce());
            assertEquals("FAILED", jdbc.queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, s.poIds.get(0)));
            assertEquals("ON_HOLD_QC_FAILED", jdbc.queryForObject("SELECT status FROM pieces WHERE id = ?", String.class, s.pieceIds.get(0)));
            assertEquals(Boolean.FALSE, jdbc.queryForObject("SELECT rm_dc_line_closed FROM vendor_marks WHERE id = ?", Boolean.class, s.markId));
            // Must keep polling on next cycle too (even if rm_dc_line_closed were somehow true)
            jdbc.update("UPDATE vendor_marks SET rm_dc_line_closed = TRUE WHERE id = ?", s.markId);
            reqSvc.pollStatusOnce();
            verify(rmPort, org.mockito.Mockito.times(2)).getRequest(eq(s.reqId));
        });
    }

    @Test
    void r2Bug16_reworkReturnUsesActualDcItemIdAndPassVerdictIncludesReworkRef() throws Exception {
        var cfg = requireLocalPgConfig();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_r2_bug16", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            NamedParameterJdbcTemplate named = new NamedParameterJdbcTemplate(ds);
            PlatformTransactionManager tm = Phase34DbTestFixtures.txManager(ds);

            SeedMark s = seedRmMark(jdbc, "Vendor P", "rm-v-p", 1);
            jdbc.update("UPDATE vendor_marks SET verification_mode = 'PRODUCTION', status = 'RETURNED', returned_quantity = 1, rm_returned_qty_seen = 1, settled_prod_rejected_qty = 1 WHERE id = ?", s.markId);
            jdbc.update("""
                    INSERT INTO vendor_request_dc_lines (
                        id, vendor_mark_id, request_id, dc_id, dc_number, dc_item_id,
                        quantity, dc_status, rm_returned_qty_seen, rm_qc_pending_qty,
                        rm_qc_passed_qty, rm_qc_rejected_qty
                    ) VALUES (?, ?, ?, 'dc-orig', 'SDC/100', 'dci-real-100', 1, 'PARTIALLY_RETURNED', 1, 1, 0, 0)
                    """, UUID.randomUUID(), s.markId, s.reqId);
            jdbc.update("UPDATE piece_operations SET status = 'WAITING', vendor_mark_id = ? WHERE id = ?", s.markId, s.poIds.get(0));

            UUID rwRef = UUID.randomUUID();
            UUID rwId = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO vendor_rework_cycles (id, vendor_mark_id, request_id, cycle_no, rework_ref, origin, qc_mode, quantity, status, rework_dc_id, rework_dc_number, rm_returned_qty_seen)
                    VALUES (?, ?, ?, 1, ?, 'PRODUCTION', 'PRODUCTION', 1, 'RE_DISPATCHED', 'dc-orig', 'SDC/100', 0)
                    """, rwId, s.markId, s.reqId, rwRef);
            jdbc.update("""
                    INSERT INTO vendor_rework_cycle_pieces (rework_cycle_id, piece_operation_id, piece_id)
                    VALUES (?, ?, ?)
                    """, rwId, s.poIds.get(0), s.pieceIds.get(0));

            RmVendorRequestPort rmPort = mock(RmVendorRequestPort.class);
            when(rmPort.isEnabled()).thenReturn(true);
            when(rmPort.isV2Enabled()).thenReturn(true);
            when(rmPort.isReturnQcEnabled()).thenReturn(true);
            VendorReturnQcService svc = new VendorReturnQcService(
                    named, Phase34DbTestFixtures.providerOf(rmPort),
                    Phase34DbTestFixtures.providerOf(mock(VendorQcFinalizerPort.class)),
                    JsonMapper.builder().build(), Phase34DbTestFixtures.providerOf(tm));

            // Simulate RM returning rework item with rmReworkItemId != delivery_challan_items.id
            VendorDcRequestRemoteResponse remote = new VendorDcRequestRemoteResponse(
                    s.reqId, "DC_RAISED", "DUAL", "rm-v-p", "Vendor P", null, s.scNumber, "PO-1",
                    "Prod", "Op", BigDecimal.ONE, null, "dc-orig", "SDC/100", "dci-real-100", "PARTIALLY_RETURNED",
                    null, null, null, BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ZERO,
                    BigDecimal.ONE, "PRODUCTION", false, null,
                    List.of(new RmReworkCycleRemote(
                            rwRef.toString(), null, "rm-rework-pk-NOT-dc-item", "QC_PENDING", BigDecimal.ONE,
                            "dc-orig", "SDC/100", "rm-v-p", "Vendor P", "2026-12-30T12:00:00Z",
                            BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ZERO)),
                    BigDecimal.ZERO,
                    List.of(new RemoteDcLine(
                            "dc-orig", "SDC/100", "dci-real-100", "rm-v-p", "Vendor P", BigDecimal.ONE,
                            "PARTIALLY_RETURNED", BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ZERO,
                            null, false, BigDecimal.ONE, false, null, null, null, null)));

            svc.processPolledReturnAndDualMatch(s.markId, remote);

            String tripDcItemId = jdbc.queryForObject(
                    "SELECT dc_item_id FROM vendor_return_trips WHERE vendor_mark_id = ? ORDER BY trip_no DESC LIMIT 1",
                    String.class, s.markId);
            assertEquals("dci-real-100", tripDcItemId, "Must store delivery_challan_items.id, never rmReworkItemId");

            UUID actorId = jdbc.queryForObject("SELECT created_by FROM vendor_marks WHERE id = ?", UUID.class, s.markId);
            svc.recordV2BatchSubmissions(
                    s.markId, s.reqId, s.scId, "PRODUCTION",
                    List.of(new com.velan.production.vendor.api.VendorReturnQcBridgePort.V2PieceVerdictSubmission(
                            s.poIds.get(0), s.pieceIds.get(0), "PASS", "Rework passed")),
                    actorId, Instant.parse("2026-12-30T12:05:00Z"));

            ArgumentCaptor<com.velan.production.integration.api.RmVendorRequestDtos.VendorQcVerdictPayload> payloadCap =
                    ArgumentCaptor.forClass(com.velan.production.integration.api.RmVendorRequestDtos.VendorQcVerdictPayload.class);
            verify(rmPort).enqueueQcVerdict(payloadCap.capture(), eq(s.scId), eq(s.markId));
            assertEquals("PASS", payloadCap.getValue().action());
            assertEquals("dci-real-100", payloadCap.getValue().dcItemId());
            assertEquals(rwRef, payloadCap.getValue().reworkRef());
            assertEquals(1, payloadCap.getValue().quantity());
        });
    }

    @Test
    void r2Bug16_newVendorReworkPass_resolvesDistinctReworkDcItemIdViaIntegrationDcs() throws Exception {
        var cfg = requireLocalPgConfig();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_r2_bug16_newv", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            NamedParameterJdbcTemplate named = new NamedParameterJdbcTemplate(ds);
            PlatformTransactionManager tm = Phase34DbTestFixtures.txManager(ds);

            SeedMark s = seedRmMark(jdbc, "Old Vendor", "rm-v-old", 1);
            jdbc.update("UPDATE vendor_marks SET verification_mode = 'PRODUCTION', status = 'RETURNED', returned_quantity = 1, rm_returned_qty_seen = 1, settled_prod_rejected_qty = 1 WHERE id = ?", s.markId);
            jdbc.update("""
                    INSERT INTO vendor_request_dc_lines (
                        id, vendor_mark_id, request_id, dc_id, dc_number, dc_item_id,
                        quantity, dc_status, rm_returned_qty_seen, rm_qc_pending_qty,
                        rm_qc_passed_qty, rm_qc_rejected_qty
                    ) VALUES (?, ?, ?, 'dc-orig', 'SDC/100', 'dci-orig-100', 1, 'PARTIALLY_RETURNED', 1, 0, 0, 1)
                    """, UUID.randomUUID(), s.markId, s.reqId);

            UUID rwRef = UUID.randomUUID();
            UUID rwId = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO vendor_rework_cycles (id, vendor_mark_id, request_id, cycle_no, rework_ref, origin, qc_mode, quantity, status, rework_dc_id, rework_dc_number, rm_returned_qty_seen)
                    VALUES (?, ?, ?, 1, ?, 'PRODUCTION', 'PRODUCTION', 1, 'QC_PENDING', 'dc-new-999', 'SDC/999', 1)
                    """, rwId, s.markId, s.reqId, rwRef);

            UUID verdictId = UUID.randomUUID();
            String payloadJson = """
                    {"verdictId":"%s","requestId":"%s","dcItemId":"dci-orig-100","action":"PASS","quantity":1,"passedQty":1,"rejectedQty":0,"qcMode":"PRODUCTION","isFinal":true,"reworkRef":"%s"}
                    """.formatted(verdictId, s.reqId, rwRef);
            jdbc.update("""
                    INSERT INTO outbox_events (id, aggregate_type, aggregate_id, event_type, payload, status, attempts, next_retry_at, sc_id)
                    VALUES (?, 'VENDOR_MARK', ?, 'RM_VENDOR_QC_VERDICT', CAST(? AS jsonb), 'PENDING', 0, NOW(), ?)
                    """, UUID.randomUUID(), s.markId.toString(), payloadJson, s.scId);

            RmVendorRequestPort rmPort = mock(RmVendorRequestPort.class);
            when(rmPort.isEnabled()).thenReturn(true);
            when(rmPort.isV2Enabled()).thenReturn(true);
            when(rmPort.isReturnQcEnabled()).thenReturn(true);
            when(rmPort.findReworkDcItemId(eq("dc-new-999"), eq("SDC/999"), any(), any()))
                    .thenReturn(java.util.Optional.of("dci-new-999"));
            when(rmPort.sendQcVerdict(any())).thenReturn(RemoteCallResult.ok(
                    new com.velan.production.integration.api.RmVendorRequestDtos.VendorQcVerdictRemoteResponse(
                            verdictId, s.reqId, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ZERO, "PARTIALLY_RETURNED"), 200));

            VendorReturnQcService svc = new VendorReturnQcService(
                    named, Phase34DbTestFixtures.providerOf(rmPort),
                    Phase34DbTestFixtures.providerOf(mock(VendorQcFinalizerPort.class)),
                    JsonMapper.builder().build(), Phase34DbTestFixtures.providerOf(tm));

            int sent = svc.dispatchVerdictOutboxBatch();
            assertEquals(1, sent);
            ArgumentCaptor<com.velan.production.integration.api.RmVendorRequestDtos.VendorQcVerdictPayload> sentCap =
                    ArgumentCaptor.forClass(com.velan.production.integration.api.RmVendorRequestDtos.VendorQcVerdictPayload.class);
            verify(rmPort).sendQcVerdict(sentCap.capture());
            assertEquals("dci-new-999", sentCap.getValue().dcItemId());
            assertEquals(rwRef, sentCap.getValue().reworkRef());
        });
    }

    @Test
    void chainedExtraOps_chainOf2AndChainOf3_inHouseAndVendor_resolveAllEarlierFailedStepsAndOpenNextStep() throws Exception {
        var cfg = requireLocalPgConfig();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_extra_chain", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            TransactionTemplate tx = new TransactionTemplate(Phase34DbTestFixtures.txManager(ds));

            String suf = UUID.randomUUID().toString().substring(0, 6);
            UUID secId = Phase34DbTestFixtures.seedSection(jdbc, suf);
            UUID pmId = Phase34DbTestFixtures.seedUser(jdbc, secId, "pm-" + suf);
            UUID opTurn = Phase34DbTestFixtures.seedOperation(jdbc, secId, "IH-" + suf, "IN_HOUSE");
            UUID opHt = Phase34DbTestFixtures.seedOperation(jdbc, secId, "HT-" + suf, "VENDOR");
            UUID opExIh = Phase34DbTestFixtures.seedOperation(jdbc, secId, "EXIH-" + suf, "IN_HOUSE");
            UUID opExVnd = Phase34DbTestFixtures.seedOperation(jdbc, secId, "EXV-" + suf, "VENDOR");
            UUID opFqc = Phase34DbTestFixtures.seedOperation(jdbc, secId, "FQC-" + suf, "QC");
            UUID scId = Phase34DbTestFixtures.seedSc(jdbc, pmId, "SC-EXC-" + suf, "ACTIVE");
            UUID scProdId = Phase34DbTestFixtures.seedScProduct(jdbc, scId, "Prod-EXC-" + suf, 3);

            UUID s1 = Phase34DbTestFixtures.seedStep(jdbc, scId, scProdId, 1, opTurn, null);
            UUID s2 = Phase34DbTestFixtures.seedStep(jdbc, scId, scProdId, 2, opHt, null);
            UUID s3 = Phase34DbTestFixtures.seedStep(jdbc, scId, scProdId, 3, opFqc, null);

            JdbcExceptionExecutionRepository exRepo = new JdbcExceptionExecutionRepository(Phase34DbTestFixtures.providerOf(jdbc));
            com.velan.production.quality.internal.infrastructure.JdbcQcExecutionRepository qcRepo =
                    new com.velan.production.quality.internal.infrastructure.JdbcQcExecutionRepository(Phase34DbTestFixtures.providerOf(jdbc));
            Instant now = Instant.parse("2026-12-31T05:00:00Z");

            // Case 1: chain of 2 (VENDOR -> EXV -> EXV pass)
            // Case 2: chain of 3 in-house (VENDOR -> EXIH -> EXIH -> EXIH pass)
            // Case 3: chain of 3 vendor (VENDOR -> EXV -> EXV -> EXV pass)
            Object[][] cases = {
                    {1, new UUID[]{opExVnd, opExVnd}},
                    {2, new UUID[]{opExIh, opExIh, opExIh}},
                    {3, new UUID[]{opExVnd, opExVnd, opExVnd}},
            };

            for (Object[] tc : cases) {
                int serial = (int) tc[0];
                UUID[] chainOps = (UUID[]) tc[1];

                UUID pieceId = UUID.randomUUID();
                jdbc.update("""
                        INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status, created_at, updated_at)
                        VALUES (?, ?, ?, ?, ?, 'IN_PRODUCTION_EXTRA_PROCESS', NOW(), NOW())
                        """, pieceId, scId, scProdId, serial, "EXC-" + suf + "-00" + serial);
                Phase34DbTestFixtures.seedPieceOp(jdbc, scId, pieceId, s1, 1, "PASSED");
                UUID origFailedPo = Phase34DbTestFixtures.seedPieceOp(jdbc, scId, pieceId, s2, 1, "FAILED");
                UUID fqcPo = Phase34DbTestFixtures.seedPieceOp(jdbc, scId, pieceId, s3, 1, "PENDING");

                List<UUID> allFailedPos = new java.util.ArrayList<>();
                allFailedPos.add(origFailedPo);
                UUID prevFailedPo = origFailedPo;
                UUID lastExtraPo = null;

                for (int i = 0; i < chainOps.length; i++) {
                    boolean isLast = (i == chainOps.length - 1);
                    UUID exStepId = UUID.randomUUID();
                    jdbc.update("""
                            INSERT INTO sc_product_template_steps (
                                id, sc_id, sc_product_id, source_template_id, step_order,
                                node_type, operation_id, is_extra_process, scoped_piece_id, source_exception_id
                            ) VALUES (?, ?, ?, NULL, 2, 'OPERATION', ?, TRUE, ?, NULL)
                            """, exStepId, scId, scProdId, chainOps[i], pieceId);
                    UUID exPoId = Phase34DbTestFixtures.seedPieceOp(jdbc, scId, pieceId, exStepId, 1, isLast ? "PASSED" : "FAILED");
                    UUID qeId = UUID.randomUUID();
                    jdbc.update("""
                            INSERT INTO qc_exceptions (
                                id, sc_id, piece_id, piece_operation_id, exception_type,
                                reason, status, extra_step_id, raised_by, attempt_no, version
                            ) VALUES (?, ?, ?, ?, 'QC_FAIL', 'Chain test', ?, ?, ?, 1, 1)
                            """, qeId, scId, pieceId, prevFailedPo, isLast ? "EXECUTED" : "RESOLVED", exStepId, pmId);
                    if (!isLast) {
                        allFailedPos.add(exPoId);
                    }
                    prevFailedPo = exPoId;
                    lastExtraPo = exPoId;
                }

                UUID finalExtraPo = lastExtraPo;
                tx.executeWithoutResult(st -> {
                    exRepo.resolveExtraProcessOnQcPass(List.of(finalExtraPo), pmId, now);
                    var nextRows = qcRepo.findNextPendingOperationsForPieces(List.of(pieceId));
                    assertEquals(1, nextRows.size(), "FQC must open for case serial=" + serial);
                    assertEquals(fqcPo, nextRows.getFirst().nextPieceOperationId());
                    qcRepo.markPieceOperationsReady(List.of(fqcPo));
                });

                for (UUID fp : allFailedPos) {
                    assertEquals("RESOLVED_BY_EXTRA",
                            jdbc.queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, fp),
                            "Earlier failed op must be RESOLVED_BY_EXTRA for case serial=" + serial);
                }
                assertEquals("PASSED", jdbc.queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, finalExtraPo));
                assertEquals("WAITING", jdbc.queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, fqcPo));
            }
        });
    }

    @Test
    void rmSyncReconciliation_usesIdWithRmItemIdFallback_skipsUnparsedAndInvalidLines_autoHealsAndAllowsAutoStart() throws Exception {
        var cfg = requireLocalPgConfig();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_rm_del_fix", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            NamedParameterJdbcTemplate named = new NamedParameterJdbcTemplate(ds);
            var mapper = JsonMapper.builder().build();

            String suf = UUID.randomUUID().toString().substring(0, 6);
            UUID secId = Phase34DbTestFixtures.seedSection(jdbc, suf);
            UUID pmId = Phase34DbTestFixtures.seedUser(jdbc, secId, "pm-" + suf);
            UUID opTurn = Phase34DbTestFixtures.seedOperation(jdbc, secId, "OP-" + suf, "IN_HOUSE");

            // SC 1: live shape rmItems[].id + odd set + fractional + genuinely removed line
            UUID sc1 = Phase34DbTestFixtures.seedSc(jdbc, pmId, "SC-HEAL-" + suf, "DRAFT_INTAKE");
            jdbc.update("UPDATE sc_headers SET source = 'RM', rm_sc_ref = 'rm-sc-heal-1' WHERE id = ?", sc1);

            UUID spLive = Phase34DbTestFixtures.seedScProduct(jdbc, sc1, "Live Part", 4);
            UUID spOdd = Phase34DbTestFixtures.seedScProduct(jdbc, sc1, "Odd Set Part", 3);
            UUID spFrac = Phase34DbTestFixtures.seedScProduct(jdbc, sc1, "Frac Part", 2);
            UUID spGone = Phase34DbTestFixtures.seedScProduct(jdbc, sc1, "Gone Part", 1);
            Phase34DbTestFixtures.seedStep(jdbc, sc1, spLive, 1, opTurn, null);

            jdbc.update("""
                    UPDATE sc_products
                    SET rm_item_id = 'id-live-1', rm_deleted_at = NOW(), design_confirmed = TRUE,
                        rm_requested_qty = 4, rm_issued_qty = 4
                    WHERE id = ?
                    """, spLive);
            jdbc.update("UPDATE sc_products SET rm_item_id = 'id-odd-1' WHERE id = ?", spOdd);
            jdbc.update("UPDATE sc_products SET rm_item_id = 'id-frac-1' WHERE id = ?", spFrac);
            jdbc.update("UPDATE sc_products SET rm_item_id = 'id-gone-1' WHERE id = ?", spGone);

            // Seed pre-existing OPEN ITEM_DELETED_IN_RM attention row matching RmScSyncReconciliationService fingerprint
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            String fpLive = java.util.HexFormat.of().formatHex(
                    md.digest(("ITEM_DELETED_IN_RM:" + spLive).getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            jdbc.update("""
                    INSERT INTO rm_intake_attention (id, reason_code, severity, rm_sc_id, sc_id, rm_item_id, sc_number, detail_json, fingerprint, status, created_at)
                    VALUES (?, 'ITEM_DELETED_IN_RM', 'WARN', 'rm-sc-heal-1', ?, 'id-live-1', ?, '{}'::jsonb, ?, 'OPEN', NOW())
                    """, UUID.randomUUID(), sc1, "SC-HEAL-" + suf, fpLive);

            String rawSc1 = """
                    {
                      "id": "rm-sc-heal-1",
                      "createdAt": "2026-12-31T05:00:00Z",
                      "rmItems": [
                        {"id": "id-live-1", "partName": "Live Part", "quantity": "4.000", "isSet": false},
                        {"id": "id-odd-1", "partName": "Odd Set Part", "quantity": "3.000", "isSet": true},
                        {"id": "id-frac-1", "partName": "Frac Part", "quantity": "2.500", "isSet": false}
                      ]
                    }
                    """;
            String normSc1 = """
                    {
                      "items": [
                        {"rmItemId": "id-legacy-norm", "quantity": 7}
                      ]
                    }
                    """;
            jdbc.update("""
                    INSERT INTO rm_inbox_events (id, entity_type, external_id, payload_hash, normalized_payload, raw_payload, status, first_seen_at, last_seen_at, retry_count)
                    VALUES (?, 'SC', 'rm-sc-heal-1', ?, ?::jsonb, ?::jsonb, 'CONSUMED', NOW(), NOW(), 0)
                    """, UUID.randomUUID(), "b".repeat(64), normSc1, rawSc1);

            // SC 2: non-empty rmItems where zero items parse (missing both id and rmItemId) -> must NOT mark deleted
            UUID sc2 = Phase34DbTestFixtures.seedSc(jdbc, pmId, "SC-SKIP-" + suf, "DRAFT_INTAKE");
            jdbc.update("UPDATE sc_headers SET source = 'RM', rm_sc_ref = 'rm-sc-skip-2' WHERE id = ?", sc2);
            UUID spSkip = Phase34DbTestFixtures.seedScProduct(jdbc, sc2, "Skip Part", 2);
            jdbc.update("UPDATE sc_products SET rm_item_id = 'id-skip-1' WHERE id = ?", spSkip);
            String rawSc2 = """
                    {
                      "id": "rm-sc-skip-2",
                      "createdAt": "2026-12-31T05:00:00Z",
                      "rmItems": [
                        {"unknownIdField": "xyz", "partName": "Skip Part", "quantity": "2.000", "isSet": false}
                      ]
                    }
                    """;
            String normSc2 = """
                    {
                      "rmItems": [
                        {"id": "id-raw-norm", "quantity": 5}
                      ]
                    }
                    """;
            jdbc.update("""
                    INSERT INTO rm_inbox_events (id, entity_type, external_id, payload_hash, normalized_payload, raw_payload, status, first_seen_at, last_seen_at, retry_count)
                    VALUES (?, 'SC', 'rm-sc-skip-2', ?, ?::jsonb, ?::jsonb, 'CONSUMED', NOW(), NOW(), 0)
                    """, UUID.randomUUID(), "c".repeat(64), normSc2, rawSc2);

            RmScSyncReconciliationService recon = new RmScSyncReconciliationService(named, mapper, null, "");
            recon.onRmScPollCompleted(new RmScPollCompletedEvent(
                    Instant.parse("2026-12-31T05:00:00Z"), Instant.parse("2026-12-31T05:00:05Z"),
                    true, List.of("rm-sc-heal-1", "rm-sc-skip-2"), List.of()));

            // Auto-healed live line + resolved attention
            assertEquals(true, jdbc.queryForObject("SELECT rm_deleted_at IS NULL FROM sc_products WHERE id = ?", Boolean.class, spLive));
            assertEquals("RESOLVED", jdbc.queryForObject("SELECT status FROM rm_intake_attention WHERE fingerprint = ?", String.class, fpLive));
            // Odd-set and fractional lines NOT flagged deleted
            assertEquals(true, jdbc.queryForObject("SELECT rm_deleted_at IS NULL FROM sc_products WHERE id = ?", Boolean.class, spOdd));
            assertEquals(true, jdbc.queryForObject("SELECT rm_deleted_at IS NULL FROM sc_products WHERE id = ?", Boolean.class, spFrac));
            // Genuinely removed line IS flagged deleted
            assertEquals(true, jdbc.queryForObject("SELECT rm_deleted_at IS NOT NULL FROM sc_products WHERE id = ?", Boolean.class, spGone));
            // Unparseable non-empty rmItems SC NOT flagged deleted
            assertEquals(true, jdbc.queryForObject("SELECT rm_deleted_at IS NULL FROM sc_products WHERE id = ?", Boolean.class, spSkip));

            // Auto-start can now release pieces on the healed live line
            var autoStart = new com.velan.production.order.internal.application.AutoStartProductionService(
                    named, Phase34DbTestFixtures.txManager(ds));
            int released = autoStart.autoStartForSizeCard(sc1);
            assertEquals(4, released);
            assertEquals(4, jdbc.queryForObject("SELECT COUNT(*) FROM pieces WHERE sc_product_id = ?", Integer.class, spLive));

            // JdbcScReconciliationQueryPort parses both legacy normalized (items[].rmItemId) and live (rmItems[].id)
            var queryPort = new com.velan.production.reconciliation.internal.infrastructure.JdbcScReconciliationQueryPort(named, mapper);
            var snap = queryPort.loadSnapshot();
            assertEquals(1, snap.rmScItemsByRmScId().get("rm-sc-heal-1").size());
            assertEquals("id-legacy-norm", snap.rmScItemsByRmScId().get("rm-sc-heal-1").getFirst().rmItemId());
            assertEquals(1, snap.rmScItemsByRmScId().get("rm-sc-skip-2").size());
            assertEquals("id-raw-norm", snap.rmScItemsByRmScId().get("rm-sc-skip-2").getFirst().rmItemId());
        });
    }

    private record SeedMark(UUID scId, String scNumber, UUID scProdId, UUID markId, UUID reqId, List<UUID> pieceIds, List<UUID> poIds) {
    }

    private static SeedMark seedRmMark(JdbcTemplate jdbc, String vendorName, String rmVendorId, int qty) {
        String suf = UUID.randomUUID().toString().substring(0, 6);
        UUID secId = Phase34DbTestFixtures.seedSection(jdbc, suf);
        UUID userId = Phase34DbTestFixtures.seedUser(jdbc, secId, suf);
        UUID vendorId = Phase34DbTestFixtures.seedVendor(jdbc, "V-" + suf, vendorName, true);
        UUID opId = Phase34DbTestFixtures.seedOperation(jdbc, secId, "OP-" + suf, "VENDOR");
        UUID scId = Phase34DbTestFixtures.seedSc(jdbc, userId, "SC-" + suf, "ACTIVE");
        UUID scProdId = Phase34DbTestFixtures.seedScProduct(jdbc, scId, "Prod-" + suf, qty);
        UUID stepId = Phase34DbTestFixtures.seedStep(jdbc, scId, scProdId, 1, opId, null);
        UUID markId = UUID.randomUUID();
        UUID reqId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO vendor_marks (
                    id, sc_id, sc_product_id, snapshot_step_id, operation_id, vendor_id,
                    quantity, dc_linked_quantity, returned_quantity, cancelled_quantity,
                    status, created_by, request_id, rm_vendor_id, requested_vendor_name,
                    verification_mode, pending_qty, send_status
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 0, 0, 'AT_VENDOR', ?, ?, ?, ?, 'RM', 0, 'SENT')
                """, markId, scId, scProdId, stepId, opId, vendorId, qty, qty, userId, reqId, rmVendorId, vendorName);
        java.util.List<UUID> pieceIds = new java.util.ArrayList<>();
        java.util.List<UUID> poIds = new java.util.ArrayList<>();
        for (int i = 1; i <= qty; i++) {
            UUID pid = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status, created_at, updated_at)
                    VALUES (?, ?, ?, ?, ?, 'IN_PRODUCTION', NOW(), NOW())
                    """, pid, scId, scProdId, i, "SC-" + suf + "-00" + i);
            UUID poid = Phase34DbTestFixtures.seedPieceOp(jdbc, scId, pid, stepId, 1, "QC_PENDING");
            pieceIds.add(pid);
            poIds.add(poid);
        }
        return new SeedMark(scId, "SC-" + suf, scProdId, markId, reqId, pieceIds, poIds);
    }

    private static UUID seedFailedPieceAtStep3(
            JdbcTemplate jdbc, UUID scId, UUID scProdId, UUID pmId, String suf, int serial,
            UUID s1, UUID s2, UUID s3, UUID s4) {
        UUID pieceId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, 'ON_HOLD_QC_FAILED', NOW(), NOW())
                """, pieceId, scId, scProdId, serial, "B06-" + suf + "-00" + serial);
        Phase34DbTestFixtures.seedPieceOp(jdbc, scId, pieceId, s1, 1, "PASSED");
        Phase34DbTestFixtures.seedPieceOp(jdbc, scId, pieceId, s2, 1, "PASSED");
        UUID po3 = Phase34DbTestFixtures.seedPieceOp(jdbc, scId, pieceId, s3, 1, "FAILED");
        Phase34DbTestFixtures.seedPieceOp(jdbc, scId, pieceId, s4, 1, "PENDING");
        UUID exId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO qc_exceptions (id, sc_id, piece_id, piece_operation_id, exception_type, reason, status, raised_by, attempt_no, version)
                VALUES (?, ?, ?, ?, 'OTHER', 'BUG-06 test failure', 'DECIDED', ?, 1, 1)
                """, exId, scId, pieceId, po3, pmId);
        jdbc.update("""
                INSERT INTO pm_dispositions (id, sc_id, qc_exception_id, piece_id, piece_operation_id, disposition, reason, decided_by, decided_at)
                VALUES (?, ?, ?, ?, ?, 'RETURN_TO_EARLIER_OPERATION', 'Return test reason longer than ten chars', ?, NOW())
                """, UUID.randomUUID(), scId, exId, pieceId, po3, pmId);
        return exId;
    }
}
