package com.velan.production.vendor.internal.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.velan.production.integration.api.RmVendorRequestDtos.RemoteCallResult;
import com.velan.production.integration.api.RmVendorRequestDtos.RmReworkCycleRemote;
import com.velan.production.integration.api.RmVendorRequestDtos.VendorQcVerdictPayload;
import com.velan.production.integration.api.RmVendorRequestDtos.VendorQcVerdictRemoteResponse;
import com.velan.production.integration.api.RmVendorRequestPort;
import com.velan.production.quality.api.DecideQcExceptionCommand;
import com.velan.production.quality.api.ExceptionExecutionCommand;
import com.velan.production.quality.api.ExceptionExecutionResult;
import com.velan.production.quality.api.VendorQcFinalizerPort;
import com.velan.production.quality.api.domain.ExecutionType;
import com.velan.production.quality.api.domain.QcExceptionStatus;
import com.velan.production.quality.internal.application.ContinueExecutionService;
import com.velan.production.quality.internal.application.ExceptionExecutionDispatcherService;
import com.velan.production.quality.internal.application.ExtraProcessExecutionService;
import com.velan.production.quality.internal.application.ReturnExecutionService;
import com.velan.production.quality.internal.domain.ExceptionExecutionRepository;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionService;
import com.velan.production.vendor.api.VendorReturnQcBridgePort;
import com.velan.production.vendor.api.VendorReturnQcBridgePort.V2PieceVerdictSubmission;
import jakarta.validation.constraints.NotBlank;
import java.lang.reflect.RecordComponent;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.ResultSet;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class VendorDcS3FixesUnitTests {

    private NamedParameterJdbcTemplate jdbc;
    private RmVendorRequestPort rmPort;
    private VendorQcFinalizerPort finalizer;
    private VendorReturnQcService service;
    private List<CapturedUpdate> updates;
    private List<String> queries;
    private ObjectMapper mapper;

    @BeforeEach
    void setUp() {
        jdbc = mock(NamedParameterJdbcTemplate.class);
        rmPort = mock(RmVendorRequestPort.class);
        finalizer = mock(VendorQcFinalizerPort.class);
        updates = new ArrayList<>();
        queries = new ArrayList<>();
        mapper = JsonMapper.builder().build();

        when(rmPort.isEnabled()).thenReturn(true);
        when(rmPort.isV2Enabled()).thenReturn(true);
        when(jdbc.update(anyString(), any(SqlParameterSource.class))).thenAnswer(inv -> {
            String sql = inv.getArgument(0, String.class);
            SqlParameterSource params = inv.getArgument(1, SqlParameterSource.class);
            updates.add(new CapturedUpdate(sql, params));
            return 1;
        });

        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenAnswer(inv -> new SimpleTransactionStatus());

        service = new VendorReturnQcService(
                jdbc,
                providerOf(rmPort),
                providerOf(finalizer),
                mapper,
                providerOf(txManager));
    }

    @Test
    void originalFailThenReworkPass_doesNotDoubleCountOriginalSettledQty() {
        UUID markId = UUID.randomUUID();
        UUID reqId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID tripId = UUID.randomUUID();
        UUID poId = UUID.randomUUID();
        UUID pieceId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        Instant now = Instant.parse("2026-01-10T10:00:00Z");

        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class))).thenAnswer(inv -> {
            String sql = inv.getArgument(0, String.class);
            queries.add(sql);
            if (sql.contains("FROM vendor_return_trip_pieces")) {
                return List.of(Map.of("trip_id", tripId, "dc_item_id", "rw-item-1"));
            }
            return List.of();
        });
        // UPDATE vendor_rework_cycle_pieces ... WHERE verdict IS NULL returns 1 (rework piece!)
        when(jdbc.update(anyString(), any(SqlParameterSource.class))).thenAnswer(inv -> {
            String sql = inv.getArgument(0, String.class);
            SqlParameterSource params = inv.getArgument(1, SqlParameterSource.class);
            updates.add(new CapturedUpdate(sql, params));
            return 1;
        });

        service.recordV2BatchSubmissions(
                markId, reqId, scId, "PRODUCTION",
                List.of(new V2PieceVerdictSubmission(poId, pieceId, "PASS", "rework ok")),
                actorId, now);

        CapturedUpdate rwUpdate = findUpdates("UPDATE vendor_rework_cycle_pieces").getFirst();
        assertEquals("PASS", rwUpdate.params.getValue("verdict"));

        // Original settled_prod_* counts on vendor_marks must receive pp=0, pr=0 (ep=1 for RM send status)
        CapturedUpdate vmUpdate = findUpdates("UPDATE vendor_marks").getFirst();
        assertEquals(0, vmUpdate.params.getValue("pp"));
        assertEquals(0, vmUpdate.params.getValue("pr"));
        assertEquals(1, vmUpdate.params.getValue("ep"));

        // Original vendor_request_dc_lines.settled_prod_* must NOT be incremented for a rework pass
        assertTrue(findUpdates("UPDATE vendor_request_dc_lines").isEmpty());

        ArgumentCaptor<VendorQcVerdictPayload> captor = ArgumentCaptor.forClass(VendorQcVerdictPayload.class);
        verify(rmPort).enqueueQcVerdict(captor.capture(), eq(scId), eq(markId));
        assertEquals("PASS", captor.getValue().action());
        assertEquals("rw-item-1", captor.getValue().dcItemId());
        assertEquals(1, captor.getValue().quantity());
    }

    @Test
    void repeatRework_chainsParentRefAndDoesNotDoubleCountCycle2Pass() {
        UUID markId = UUID.randomUUID();
        UUID reqId = UUID.randomUUID();
        UUID cycle1Id = UUID.randomUUID();
        UUID cycle1Ref = UUID.randomUUID();
        UUID cycle2Ref = UUID.randomUUID();
        UUID poId = UUID.randomUUID();
        UUID pieceId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID tripId = UUID.randomUUID();

        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class), eq(UUID.class)))
                .thenReturn(List.of(cycle1Id));
        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), eq(Integer.class)))
                .thenReturn(1);
        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class))).thenAnswer(inv -> {
            String sql = inv.getArgument(0, String.class);
            if (sql.contains("FROM vendor_return_trip_pieces")) {
                return List.of(Map.of("trip_id", tripId, "dc_item_id", "rw-item-2"));
            }
            return List.of();
        });

        RmReworkCycleRemote cycle2Remote = new RmReworkCycleRemote(
                cycle2Ref.toString(),
                cycle1Ref.toString(),
                "rw-item-2",
                "REWORK_DC_RAISED",
                BigDecimal.ONE,
                "dc-rw-2",
                "RW/002",
                "v-1",
                "Vendor A",
                "2026-01-10T09:00:00Z",
                BigDecimal.ONE,
                BigDecimal.ONE,
                BigDecimal.ZERO,
                BigDecimal.ZERO);

        service.syncRemoteReworkCycles(markId, reqId, "PRODUCTION", List.of(cycle2Remote));

        CapturedUpdate insertCycle = findUpdates("INSERT INTO vendor_rework_cycles").getFirst();
        assertEquals(cycle1Id, insertCycle.params.getValue("parentId"));
        assertEquals(2, insertCycle.params.getValue("cycleNo"));
        assertEquals("RE_DISPATCHED", insertCycle.params.getValue("status"));

        updates.clear();
        service.recordV2BatchSubmissions(
                markId, reqId, scId, "PRODUCTION",
                List.of(new V2PieceVerdictSubmission(poId, pieceId, "PASS", "cycle 2 pass")),
                UUID.randomUUID(), Instant.parse("2026-01-11T10:00:00Z"));

        CapturedUpdate vmUpdate = findUpdates("UPDATE vendor_marks").getFirst();
        assertEquals(0, vmUpdate.params.getValue("pp"));
        assertEquals(0, vmUpdate.params.getValue("pr"));
        assertEquals(1, vmUpdate.params.getValue("ep"));
        assertTrue(findUpdates("UPDATE vendor_request_dc_lines").isEmpty());
    }

    @Test
    void duplicateSubmission_onDecidedReworkPiece_skipsCountsAndRmEnqueue() {
        UUID markId = UUID.randomUUID();
        UUID reqId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID tripId = UUID.randomUUID();
        UUID poId = UUID.randomUUID();
        UUID pieceId = UUID.randomUUID();

        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class))).thenAnswer(inv -> {
            String sql = inv.getArgument(0, String.class);
            if (sql.contains("FROM vendor_return_trip_pieces")) {
                return List.of(Map.of("trip_id", tripId, "dc_item_id", "rw-item-1"));
            }
            return List.of();
        });
        // rwUpdated == 0 (already decided), and COUNT(*) of vendor_rework_cycle_pieces == 1
        when(jdbc.update(anyString(), any(SqlParameterSource.class))).thenAnswer(inv -> {
            String sql = inv.getArgument(0, String.class);
            updates.add(new CapturedUpdate(sql, inv.getArgument(1, SqlParameterSource.class)));
            return sql.contains("UPDATE vendor_rework_cycle_pieces") ? 0 : 1;
        });
        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), eq(Integer.class)))
                .thenReturn(1);

        service.recordV2BatchSubmissions(
                markId, reqId, scId, "PRODUCTION",
                List.of(new V2PieceVerdictSubmission(poId, pieceId, "PASS", "dup")),
                UUID.randomUUID(), Instant.now());

        assertTrue(findUpdates("INSERT INTO vendor_qc_verdicts").isEmpty());
        assertTrue(findUpdates("UPDATE vendor_marks").isEmpty());
        assertTrue(findUpdates("UPDATE vendor_request_dc_lines").isEmpty());
        verify(rmPort, never()).enqueueQcVerdict(any(), any(), any());

        // Duplicate onPmDispositionExecuted (no row with rm_verdict_action IS NULL) also enqueues nothing
        service.onPmDispositionExecuted(poId, pieceId, "CONTINUE", "dup accept", UUID.randomUUID(), Instant.now());
        verify(rmPort, never()).enqueueQcVerdict(any(), any(), any());
    }

    @Test
    void continueDisposition_originalFailUpdatesSettled_reworkFailDoesNotDoubleCount() {
        UUID markId = UUID.randomUUID();
        UUID reqId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID verdictId = UUID.randomUUID();
        UUID poId = UUID.randomUUID();
        UUID pieceId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        Instant now = Instant.parse("2026-01-12T10:00:00Z");

        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class))).thenReturn(List.of(Map.of(
                "verdict_id", verdictId,
                "vendor_mark_id", markId,
                "request_id", reqId,
                "dc_item_id", "item-orig",
                "sc_id", scId)));

        // Case 1: Original fail -> increments settled_prod_passed_qty and decrements settled_prod_rejected_qty
        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), eq(Integer.class))).thenReturn(0);
        service.onPmDispositionExecuted(poId, pieceId, "CONTINUE", "within tolerance", actorId, now);

        assertTrue(updates.stream().anyMatch(u ->
                u.sql.contains("UPDATE vendor_marks")
                        && u.sql.contains("settled_prod_passed_qty = settled_prod_passed_qty + 1")
                        && u.sql.contains("settled_prod_rejected_qty = GREATEST(0, settled_prod_rejected_qty - 1)")));
        assertTrue(updates.stream().anyMatch(u ->
                u.sql.contains("UPDATE vendor_request_dc_lines")
                        && u.sql.contains("settled_prod_passed_qty = settled_prod_passed_qty + 1")
                        && u.sql.contains("settled_prod_rejected_qty = GREATEST(0, settled_prod_rejected_qty - 1)")));

        // Case 2: Rework fail -> updates vendor_rework_cycle_pieces to PASS and does NOT touch original settled counts
        updates.clear();
        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), eq(Integer.class))).thenReturn(1);
        service.onPmDispositionExecuted(poId, pieceId, "CONTINUE", "accepted after rework", actorId, now);

        assertTrue(updates.stream().anyMatch(u ->
                u.sql.contains("UPDATE vendor_rework_cycle_pieces vrcp")
                        && u.sql.contains("SET verdict = 'PASS'")));
        assertFalse(updates.stream().anyMatch(u -> u.sql.contains("settled_prod_passed_qty")));
        assertFalse(updates.stream().anyMatch(u -> u.sql.contains("UPDATE vendor_request_dc_lines")));
    }

    @Test
    void decideQcExceptionCommand_reasonHasNoNotBlankAnnotation() throws Exception {
        for (RecordComponent rc : DecideQcExceptionCommand.class.getRecordComponents()) {
            if ("reason".equals(rc.getName())) {
                assertNull(rc.getAnnotation(NotBlank.class));
            }
        }
        assertNull(DecideQcExceptionCommand.class.getDeclaredField("reason").getAnnotation(NotBlank.class));
    }

    @Test
    void exceptionExecutionDispatcher_notifiesVendorBridgeOnce_andS6HasNoDirectCall() throws Exception {
        ExtraProcessExecutionService extra = mock(ExtraProcessExecutionService.class);
        ReturnExecutionService ret = mock(ReturnExecutionService.class);
        ContinueExecutionService cont = mock(ContinueExecutionService.class);
        ExceptionExecutionRepository repo = mock(ExceptionExecutionRepository.class);
        PermissionService perm = mock(PermissionService.class);
        VendorReturnQcBridgePort bridge = mock(VendorReturnQcBridgePort.class);

        UUID exId = UUID.randomUUID();
        UUID pieceId = UUID.randomUUID();
        UUID poId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        AuthenticatedUser actor = new AuthenticatedUser(userId, "PM01", List.of("PM"), false);
        Clock clock = Clock.fixed(Instant.parse("2026-01-12T10:00:00Z"), ZoneOffset.UTC);

        when(perm.has("QC_DISPOSITION_DECIDE")).thenReturn(true);
        ExceptionExecutionResult execResult = new ExceptionExecutionResult(
                exId, pieceId, ExecutionType.CONTINUE, QcExceptionStatus.EXECUTED,
                null, null, null, userId, clock.instant(), 2L);
        when(cont.execute(any(), anyString(), eq(actor))).thenReturn(execResult);
        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class))).thenReturn(List.of(Map.of(
                "id", exId,
                "piece_id", pieceId,
                "piece_operation_id", poId)));

        ExceptionExecutionDispatcherService dispatcher = new ExceptionExecutionDispatcherService(
                extra, ret, emptyProvider(), providerOf(cont), repo, providerOf(perm),
                providerOf(bridge), providerOf(jdbc), providerOf(clock));

        ExceptionExecutionCommand cmd = new ExceptionExecutionCommand(
                exId, ExecutionType.CONTINUE, null, null, null, 2L, List.of(), List.of(), null);
        dispatcher.execute(cmd, "k-1", actor);
        verify(bridge).onPmDispositionExecuted(eq(poId), eq(pieceId), eq("CONTINUE"), any(), eq(userId), eq(clock.instant()));

        String s6Src = Files.readString(Path.of(
                "src/main/java/com/velan/production/quality/internal/application/S6AttentionWorkflowService.java"));
        assertFalse(s6Src.contains("onPmDispositionExecuted("));
    }

    @Test
    void processVerdictOutboxRow_doesNotHideAnotherDeadLetterFailureOnSameMark() {
        UUID rowId = UUID.randomUUID();
        UUID markId = UUID.randomUUID();
        UUID reqId = UUID.randomUUID();
        String payload = """
                {
                  "verdictId": "%s",
                  "requestId": "%s",
                  "passedQty": 1,
                  "rejectedQty": 0,
                  "qcMode": "PRODUCTION",
                  "dcItemId": "item-1",
                  "action": "PASS",
                  "quantity": 1
                }
                """.formatted(UUID.randomUUID(), reqId);

        when(jdbc.query(anyString(), any(SqlParameterSource.class),
                org.mockito.ArgumentMatchers.<RowMapper<Object>>any())).thenAnswer(inv -> {
            String sql = inv.getArgument(0, String.class);
            if (sql.contains("RETURNING o.id, o.aggregate_id")) {
                RowMapper<Object> rm = inv.getArgument(2);
                ResultSet rs = mock(ResultSet.class);
                when(rs.getObject("id", UUID.class)).thenReturn(rowId);
                when(rs.getString("aggregate_id")).thenReturn(markId.toString());
                when(rs.getString("payload_text")).thenReturn(payload);
                when(rs.getInt("attempts")).thenReturn(0);
                return List.of(rm.mapRow(rs, 0));
            }
            return List.of();
        });
        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), eq(Integer.class))).thenAnswer(inv -> {
            String sql = inv.getArgument(0, String.class);
            if (sql.contains("status = 'DEAD_LETTER'")) {
                return 1; // Another verdict on this same mark is DEAD_LETTER!
            }
            return 1;
        });
        when(rmPort.sendQcVerdict(any())).thenReturn(RemoteCallResult.ok(
                new VendorQcVerdictRemoteResponse(
                        UUID.randomUUID(), reqId, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ZERO, "OPEN"),
                200));

        int processed = service.dispatchVerdictOutboxBatch();
        assertEquals(1, processed);

        // This row itself becomes PUBLISHED, but vendor_marks.verdict_send_status MUST NOT be overwritten to SENT
        assertTrue(updates.stream().anyMatch(u ->
                u.sql.contains("UPDATE outbox_events")
                        && u.params.hasValue("status")
                        && "PUBLISHED".equals(u.params.getValue("status"))));
        assertFalse(updates.stream().anyMatch(u ->
                u.sql.contains("verdict_send_status = 'SENT'")));
    }

    @Test
    void reworkStatusMapping_returnsExactEightContractNames() {
        assertEquals("PENDING_ACK", VendorReturnQcService.mapRemoteReworkStatus("PENDING_ACK", null));
        assertEquals("MARKED_OKAY", VendorReturnQcService.mapRemoteReworkStatus("MARKED_OKAY", null));
        assertEquals("RE_DISPATCHED", VendorReturnQcService.mapRemoteReworkStatus("RE_DISPATCHED", "RW/1"));
        assertEquals("RE_DISPATCHED", VendorReturnQcService.mapRemoteReworkStatus("REWORK_DC_RAISED", "RW/1"));
        assertEquals("CLOSED_NO_REWORK", VendorReturnQcService.mapRemoteReworkStatus("CLOSED_NO_REWORK", null));
        assertEquals("QC_PENDING", VendorReturnQcService.mapRemoteReworkStatus("QC_PENDING", "RW/1"));
        assertEquals("PASSED", VendorReturnQcService.mapRemoteReworkStatus("PASSED", "RW/1"));
        assertEquals("FAILED_REWORK", VendorReturnQcService.mapRemoteReworkStatus("FAILED_REWORK", "RW/1"));
        assertEquals("PARTIALLY_RETURNED", VendorReturnQcService.mapRemoteReworkStatus("PARTIALLY_RETURNED", "RW/1"));
        // Dropped RETURNED / CLOSED fall back to RE_DISPATCHED (if DC present) or PENDING_ACK
        assertEquals("RE_DISPATCHED", VendorReturnQcService.mapRemoteReworkStatus("RETURNED", "RW/1"));
        assertEquals("PENDING_ACK", VendorReturnQcService.mapRemoteReworkStatus("CLOSED", null));
    }

    @Test
    void closedNoReworkAndPassedRework_scopeByCycleIdAndSurfaceAttention() {
        UUID markId = UUID.randomUUID();
        UUID reqId = UUID.randomUUID();
        UUID cycleId = UUID.randomUUID();
        UUID reworkRef = UUID.randomUUID();
        UUID poId = UUID.randomUUID();
        UUID pieceId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();

        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class))).thenAnswer(inv -> {
            String sql = inv.getArgument(0, String.class);
            queries.add(sql);
            if (sql.contains("FROM vendor_rework_cycles") && sql.contains("WHERE rework_ref")) {
                return List.of(Map.of("id", cycleId, "rm_returned_qty_seen", 0));
            }
            if (sql.contains("FROM vendor_rework_cycle_pieces vrcp") && sql.contains("NOT EXISTS")) {
                return List.of(Map.of("piece_operation_id", poId, "piece_id", pieceId, "sc_id", scId));
            }
            return List.of();
        });

        RmReworkCycleRemote closedNoRework = new RmReworkCycleRemote(
                reworkRef.toString(), null, "rw-item-9", "CLOSED_NO_REWORK", BigDecimal.ONE,
                null, null, null, null, null,
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);

        service.syncRemoteReworkCycles(markId, reqId, "RM", List.of(closedNoRework));

        assertTrue(queries.stream().anyMatch(q ->
                q.contains("FROM vendor_rework_cycle_pieces vrcp")
                        && q.contains("vrcp.rework_cycle_id = :cycleId")
                        && q.contains("NOT EXISTS")));
        CapturedUpdate insertEx = findUpdates("INSERT INTO qc_exceptions").getFirst();
        assertEquals(poId, insertEx.params.getValue("poId"));
        assertEquals(pieceId, insertEx.params.getValue("pieceId"));

        // C5: PASSED in RM mode queries ONLY pieces linked to this rework_cycle_id
        queries.clear();
        RmReworkCycleRemote passed = new RmReworkCycleRemote(
                reworkRef.toString(), null, "rw-item-9", "PASSED", BigDecimal.ONE,
                "dc-rw", "RW/9", null, null, null,
                BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE, BigDecimal.ZERO);
        service.syncRemoteReworkCycles(markId, reqId, "RM", List.of(passed));
        assertTrue(queries.stream().anyMatch(q ->
                q.contains("FROM vendor_rework_cycle_pieces vrcp")
                        && q.contains("vrcp.rework_cycle_id = :cycleId")
                        && q.contains("ON_HOLD_QC_FAILED")));
    }

    @Test
    void resolveSingleMixedBatch_scopedByDcItemId_updatesLineAndRecomputesMarkSum() {
        UUID markId = UUID.randomUUID();
        UUID reqId = UUID.randomUUID();
        UUID poPass = UUID.randomUUID();
        UUID poFail = UUID.randomUUID();
        UUID pPass = UUID.randomUUID();
        UUID pFail = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID prodId = UUID.randomUUID();
        UUID stepId = UUID.randomUUID();
        UUID tripId = UUID.randomUUID();

        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class))).thenAnswer(inv -> {
            String sql = inv.getArgument(0, String.class);
            queries.add(sql);
            if (sql.contains("FROM vendor_marks")) {
                return List.of(Map.of(
                        "id", markId, "request_id", reqId, "verification_mode", "RM", "status", "RETURNED",
                        "rm_qc_passed_qty", 5, "rm_qc_rejected_qty", 5,
                        "settled_rm_passed_qty", 0, "settled_rm_rejected_qty", 0));
            }
            if (sql.contains("FROM vendor_request_dc_lines")) {
                return List.of(Map.of(
                        "rm_qc_passed_qty", 1, "rm_qc_rejected_qty", 1,
                        "settled_rm_passed_qty", 0, "settled_rm_rejected_qty", 0));
            }
            if (sql.contains("FROM vendor_return_trip_pieces")) {
                return List.of(
                        Map.of("piece_operation_id", poPass, "piece_id", pPass, "sc_id", scId,
                                "sc_product_id", prodId, "snapshot_step_id", stepId, "serial_number", "S-1",
                                "op_status", "QC_PENDING", "piece_status", "IN_PRODUCTION", "trip_id", tripId),
                        Map.of("piece_operation_id", poFail, "piece_id", pFail, "sc_id", scId,
                                "sc_product_id", prodId, "snapshot_step_id", stepId, "serial_number", "S-2",
                                "op_status", "QC_PENDING", "piece_status", "IN_PRODUCTION", "trip_id", tripId));
            }
            return List.of();
        });

        VendorReturnQcService.SingleMixedBatchResolveResponse resp = service.resolveSingleMixedBatch(
                markId, "dc-line-A", List.of(poFail), "bad finish", UUID.randomUUID());

        assertEquals(1, resp.passedApplied());
        assertEquals(1, resp.rejectedApplied());
        assertTrue(queries.stream().anyMatch(q -> q.contains("t.dc_item_id = :dcItemId")));
        assertTrue(findUpdates("UPDATE vendor_request_dc_lines").stream().anyMatch(u ->
                "dc-line-A".equals(u.params.getValue("dcItemId"))));
        assertTrue(findUpdates("UPDATE vendor_marks vm").stream().anyMatch(u ->
                u.sql.contains("SUM(settled_rm_passed_qty)")));
        assertTrue(findUpdates("INSERT INTO vendor_qc_verdicts").stream().allMatch(u ->
                "dc-line-A".equals(u.params.getValue("dcItemId"))));
    }

    @Test
    void pollStopAndClosedSemantics_requireDcLineClosedAndAllTerminalStatuses() throws Exception {
        String reqSrc = Files.readString(Path.of(
                "src/main/java/com/velan/production/vendor/internal/application/VendorRequestService.java"));
        assertTrue(reqSrc.contains("COALESCE(vm.rm_dc_line_closed, FALSE) = TRUE"));
        assertTrue(reqSrc.contains("'PASSED', 'CLOSED_NO_REWORK', 'CLOSED'"));
        assertTrue(!reqSrc.contains("'MARKED_OKAY'"));

        String markCtrlSrc = Files.readString(Path.of(
                "src/main/java/com/velan/production/vendor/api/VendorMarkController.java"));
        assertTrue(markCtrlSrc.contains("Boolean.TRUE.equals(rmDcLineClosed)"));
        assertTrue(markCtrlSrc.contains("boolean dcLineClosed"));
    }

    private List<CapturedUpdate> findUpdates(String prefix) {
        return updates.stream().filter(u -> u.sql.contains(prefix)).toList();
    }

    private record CapturedUpdate(String sql, SqlParameterSource params) {
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> providerOf(T instance) {
        ObjectProvider<T> p = mock(ObjectProvider.class);
        when(p.getIfAvailable()).thenReturn(instance);
        when(p.getIfAvailable(any())).thenReturn(instance);
        return p;
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> emptyProvider() {
        ObjectProvider<T> p = mock(ObjectProvider.class);
        when(p.getIfAvailable()).thenReturn(null);
        return p;
    }
}
