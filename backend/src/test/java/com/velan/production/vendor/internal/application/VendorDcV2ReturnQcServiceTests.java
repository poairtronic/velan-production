package com.velan.production.vendor.internal.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.velan.production.execution.internal.infrastructure.JdbcWorklistRepository;
import com.velan.production.integration.api.RmVendorRequestDtos.RemoteCallResult;
import com.velan.production.integration.api.RmVendorRequestDtos.RmReworkCycleRemote;
import com.velan.production.integration.api.RmVendorRequestDtos.RmVerdictRecord;
import com.velan.production.integration.api.RmVendorRequestDtos.VendorDcRequestRemoteResponse;
import com.velan.production.integration.api.RmVendorRequestDtos.VendorQcVerdictPayload;
import com.velan.production.integration.api.RmVendorRequestDtos.VendorQcVerdictRemoteResponse;
import com.velan.production.integration.api.RmVendorRequestPort;
import com.velan.production.quality.api.VendorQcFinalizerPort;
import com.velan.production.vendor.api.VendorReturnQcBridgePort.V2PieceVerdictSubmission;
import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class VendorDcV2ReturnQcServiceTests {

    private static final Instant NOW = Instant.parse("2026-12-28T11:00:00Z");

    private NamedParameterJdbcTemplate jdbc;
    private RmVendorRequestPort rmPort;
    private VendorQcFinalizerPort finalizer;
    private VendorReturnQcService service;
    private List<CapturedUpdate> updates;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        jdbc = mock(NamedParameterJdbcTemplate.class);
        rmPort = mock(RmVendorRequestPort.class);
        finalizer = mock(VendorQcFinalizerPort.class);
        updates = new ArrayList<>();

        when(rmPort.isV2Enabled()).thenReturn(true);
        when(rmPort.isReturnQcEnabled()).thenReturn(true);

        when(jdbc.update(anyString(), any(SqlParameterSource.class))).thenAnswer(inv -> {
            String sql = inv.getArgument(0, String.class);
            SqlParameterSource params = inv.getArgument(1, SqlParameterSource.class);
            updates.add(new CapturedUpdate(sql, params));
            return 1;
        });

        ObjectProvider<RmVendorRequestPort> rmProvider = providerOf(rmPort);
        ObjectProvider<VendorQcFinalizerPort> finalizerProvider = providerOf(finalizer);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenAnswer(inv -> new SimpleTransactionStatus());
        ObjectProvider<PlatformTransactionManager> txProvider = providerOf(txManager);
        ObjectMapper mapper = JsonMapper.builder().build();

        service = new VendorReturnQcService(jdbc, rmProvider, finalizerProvider, mapper, txProvider);
    }

    @Test
    void recordV2BatchSubmissions_productionMode_appliesVerdictsCreatesReworkAndEnqueuesPayload() {
        UUID markId = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        UUID passPo = UUID.randomUUID();
        UUID failPo = UUID.randomUUID();

        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class), eq(UUID.class)))
                .thenReturn(List.of(UUID.randomUUID()));
        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class)))
                .thenReturn(List.of());
        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), eq(Integer.class)))
                .thenReturn(0);

        service.recordV2BatchSubmissions(
                markId,
                requestId,
                scId,
                "PRODUCTION",
                List.of(
                        new V2PieceVerdictSubmission(passPo, UUID.randomUUID(), "PASS", null),
                        new V2PieceVerdictSubmission(failPo, UUID.randomUUID(), "FAIL", "Surface scratch")),
                actorId,
                NOW);

        List<CapturedUpdate> verdictInserts = findUpdates("INSERT INTO vendor_qc_verdicts");
        assertEquals(2, verdictInserts.size());
        assertTrue(verdictInserts.get(0).sql.contains("'APPLIED'"));
        assertEquals("PRODUCTION", verdictInserts.get(0).param("mode"));

        List<CapturedUpdate> reworkInserts = findUpdates("INSERT INTO vendor_rework_cycles");
        assertEquals(1, reworkInserts.size());
        assertEquals(1, reworkInserts.getFirst().param("qty"));
        assertEquals(1, reworkInserts.getFirst().param("cycleNo"));
        assertNull(reworkInserts.getFirst().param("parentId"));
        UUID createdReworkRef = (UUID) reworkInserts.getFirst().param("reworkRef");
        assertNotNull(createdReworkRef);

        assertEquals(1, findUpdates("INSERT INTO vendor_rework_cycle_pieces").size());

        ArgumentCaptor<VendorQcVerdictPayload> captor = ArgumentCaptor.forClass(VendorQcVerdictPayload.class);
        verify(rmPort).enqueueQcVerdict(captor.capture(), eq(scId), eq(markId));
        VendorQcVerdictPayload sent = captor.getValue();
        assertEquals(1, sent.passedQty());
        assertEquals(1, sent.rejectedQty());
        assertEquals("PRODUCTION", sent.qcMode());
        assertEquals(Boolean.TRUE, sent.isFinal());
        assertEquals(createdReworkRef, sent.reworkRef());
        assertNull(sent.parentReworkRef());
    }

    @Test
    void recordV2BatchSubmissions_repeatRework_chainsParentReworkRefAndIncrementsCycleNo() {
        UUID markId = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        UUID failPo = UUID.randomUUID();
        UUID parentId = UUID.randomUUID();
        UUID parentRef = UUID.randomUUID();

        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class), eq(UUID.class)))
                .thenReturn(List.of());
        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class)))
                .thenReturn(List.of(Map.of("id", parentId, "rework_ref", parentRef, "cycle_no", 1)));

        service.recordV2BatchSubmissions(
                markId,
                requestId,
                scId,
                "BOTH",
                List.of(new V2PieceVerdictSubmission(failPo, UUID.randomUUID(), "FAIL", "Still out of spec")),
                actorId,
                NOW);

        CapturedUpdate reworkInsert = findUpdates("INSERT INTO vendor_rework_cycles").getFirst();
        assertEquals(parentId, reworkInsert.param("parentId"));
        assertEquals(2, reworkInsert.param("cycleNo"));
        assertEquals("BOTH", reworkInsert.param("mode"));

        ArgumentCaptor<VendorQcVerdictPayload> captor = ArgumentCaptor.forClass(VendorQcVerdictPayload.class);
        verify(rmPort).enqueueQcVerdict(captor.capture(), eq(scId), eq(markId));
        assertEquals(parentRef, captor.getValue().parentReworkRef());
        assertNotNull(captor.getValue().reworkRef());
    }

    @Test
    void recordV2BatchSubmissions_allPass_skipsReworkCycleAndSendsNullReworkRef() {
        UUID markId = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();

        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class), eq(UUID.class)))
                .thenReturn(List.of());

        service.recordV2BatchSubmissions(
                markId,
                requestId,
                scId,
                "PRODUCTION",
                List.of(new V2PieceVerdictSubmission(UUID.randomUUID(), UUID.randomUUID(), "PASS", null)),
                actorId,
                NOW);

        assertTrue(findUpdates("INSERT INTO vendor_rework_cycles").isEmpty());

        ArgumentCaptor<VendorQcVerdictPayload> captor = ArgumentCaptor.forClass(VendorQcVerdictPayload.class);
        verify(rmPort).enqueueQcVerdict(captor.capture(), eq(scId), eq(markId));
        assertEquals(1, captor.getValue().passedQty());
        assertEquals(0, captor.getValue().rejectedQty());
        assertNull(captor.getValue().reworkRef());
        assertNull(captor.getValue().parentReworkRef());
    }

    @Test
    void processPolledReturnAndDualMatch_v2FieldsWithoutQty_stillUpdatesClosedRecordAndRework() {
        UUID markId = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID validReworkRef = UUID.randomUUID();

        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class)))
                .thenAnswer(inv -> {
                    String sql = inv.getArgument(0, String.class);
                    if (sql.contains("FROM vendor_marks") && sql.contains("FOR UPDATE")) {
                        return List.of(markRow(markId, scId, requestId, 5, 0, "RETURNED", "BOTH", 5, 0, 0, 0, 0));
                    }
                    return List.of();
                });
        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), eq(Integer.class)))
                .thenReturn(0);

        VendorDcRequestRemoteResponse remote = new VendorDcRequestRemoteResponse(
                requestId, "DC_RAISED", "DUAL", "v1", "Vendor A", null, "SC-1", "PO-1",
                "Shaft", "Plating", BigDecimal.valueOf(5), null, "dc1", "DC/001", "item1", "CLOSED",
                null, null, null,
                null, null, null, null, null,
                "BOTH",
                Boolean.TRUE,
                new RmVerdictRecord(BigDecimal.valueOf(4), BigDecimal.valueOf(1), "Minor scuff", "2026-12-28T10:00:00Z"),
                List.of(
                        new RmReworkCycleRemote(null, null, "rw0", "PENDING_ACK", BigDecimal.ONE,
                                null, null, null, null, null, null, null, null, null),
                        new RmReworkCycleRemote("not-a-uuid", null, "rw-bad", "PENDING_ACK", BigDecimal.ONE,
                                null, null, null, null, null, null, null, null, null),
                        new RmReworkCycleRemote(validReworkRef.toString(), null, "rw1", "RE_DISPATCHED", BigDecimal.ONE,
                                "rdc1", "SDC/0099", "v2", "Vendor B", "2026-12-28T10:30:00Z",
                                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO)));

        service.processPolledReturnAndDualMatch(markId, remote);

        List<CapturedUpdate> closedUpdates = findUpdates("SET rm_dc_line_closed");
        assertEquals(1, closedUpdates.size());
        assertEquals(Boolean.TRUE, closedUpdates.getFirst().param("closed"));

        List<CapturedUpdate> recordUpdates = findUpdates("SET rm_record_passed_qty");
        assertEquals(1, recordUpdates.size());
        assertEquals(4, recordUpdates.getFirst().param("passed"));
        assertEquals(1, recordUpdates.getFirst().param("rejected"));
        assertEquals("Minor scuff", recordUpdates.getFirst().param("remarks"));

        List<CapturedUpdate> reworkInserts = findUpdates("INSERT INTO vendor_rework_cycles");
        assertEquals(1, reworkInserts.size());
        assertEquals(validReworkRef, reworkInserts.getFirst().param("reworkRef"));
        assertEquals("REWORK_DC_RAISED", reworkInserts.getFirst().param("status"));
        assertEquals("SDC/0099", reworkInserts.getFirst().param("dcNo"));
    }

    @Test
    void processPolledReturnAndDualMatch_rmModeNoDeltaRefresh_preservesReturnAnomalyInSql() {
        UUID markId = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();

        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class)))
                .thenAnswer(inv -> {
                    String sql = inv.getArgument(0, String.class);
                    if (sql.contains("FROM vendor_marks") && sql.contains("FOR UPDATE")) {
                        return List.of(markRow(markId, scId, requestId, 5, 0, "RETURNED", "RM", 5, 0, 0, 0, 0));
                    }
                    return List.of();
                });

        VendorDcRequestRemoteResponse remote = new VendorDcRequestRemoteResponse(
                requestId, "DC_RAISED", "SINGLE", "v1", "Vendor A", null, "SC-1", "PO-1",
                "Shaft", "Plating", BigDecimal.valueOf(5), null, "dc1", "DC/001", "item1", "OPEN",
                null, null, null,
                BigDecimal.valueOf(5), BigDecimal.valueOf(5), BigDecimal.ZERO, BigDecimal.ZERO, null,
                "RM", null, null, null);

        service.processPolledReturnAndDualMatch(markId, remote);

        List<CapturedUpdate> refreshUpdates = findUpdates("return_anomaly = CASE");
        assertEquals(1, refreshUpdates.size());
        assertTrue(refreshUpdates.getFirst().sql.contains("verification_mode IN ('SINGLE', 'RM')"));
    }

    @Test
    void processPolledReturnAndDualMatch_rmModeAutoApply_storesRmVerificationMode() {
        UUID markId = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID poId = UUID.randomUUID();
        UUID pieceId = UUID.randomUUID();
        UUID tripId = UUID.randomUUID();

        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class)))
                .thenAnswer(inv -> {
                    String sql = inv.getArgument(0, String.class);
                    if (sql.contains("FROM vendor_marks") && sql.contains("FOR UPDATE")) {
                        return List.of(markRow(markId, scId, requestId, 1, 0, "RETURNED", "RM", 1, 0, 0, 0, 0));
                    }
                    if (sql.contains("FROM vendor_return_trip_pieces")) {
                        return List.of(candidatePiece(poId, pieceId, scId, tripId, "SC1/001"));
                    }
                    return List.of();
                });

        VendorDcRequestRemoteResponse remote = new VendorDcRequestRemoteResponse(
                requestId, "DC_RAISED", "SINGLE", "v1", "Vendor A", null, "SC-1", "PO-1",
                "Shaft", "Plating", BigDecimal.ONE, null, "dc1", "DC/001", "item1", "OPEN",
                null, null, null,
                BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE, BigDecimal.ZERO, null,
                "RM", null, null, null);

        service.processPolledReturnAndDualMatch(markId, remote);

        verify(finalizer).finalizeApprovedPieceVerdicts(any(), any(), any());
        List<CapturedUpdate> verdictInserts = findUpdates("INSERT INTO vendor_qc_verdicts");
        assertEquals(1, verdictInserts.size());
        assertEquals("RM", verdictInserts.getFirst().param("mode"));
        assertEquals("PASS", verdictInserts.getFirst().param("verdict"));
    }

    @Test
    void resolveSingleMixedBatch_rmMode_storesRmVerificationMode() {
        UUID markId = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID poPass = UUID.randomUUID();
        UUID poFail = UUID.randomUUID();
        UUID tripId = UUID.randomUUID();

        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class)))
                .thenAnswer(inv -> {
                    String sql = inv.getArgument(0, String.class);
                    if (sql.contains("FROM vendor_marks") && sql.contains("FOR UPDATE")) {
                        return List.of(markRow(markId, scId, requestId, 2, 0, "RETURNED", "RM", 2, 0, 1, 1, 0));
                    }
                    if (sql.contains("FROM vendor_return_trip_pieces")) {
                        return List.of(
                                candidatePiece(poPass, UUID.randomUUID(), scId, tripId, "SC1/001"),
                                candidatePiece(poFail, UUID.randomUUID(), scId, tripId, "SC1/002"));
                    }
                    return List.of();
                });

        var resp = service.resolveSingleMixedBatch(markId, List.of(poFail), "Nick on edge", UUID.randomUUID());

        assertEquals("RESOLVED", resp.status());
        List<CapturedUpdate> verdictInserts = findUpdates("INSERT INTO vendor_qc_verdicts");
        assertEquals(2, verdictInserts.size());
        assertEquals("RM", verdictInserts.get(0).param("mode"));
        assertEquals("RM", verdictInserts.get(1).param("mode"));
    }

    @Test
    void processPolledReturnAndDualMatch_bothMode_doesNotFallbackToQcCountsWhenRmVerdictRecordMissing() {
        UUID markId = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();

        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class)))
                .thenAnswer(inv -> {
                    String sql = inv.getArgument(0, String.class);
                    if (sql.contains("FROM vendor_marks") && sql.contains("FOR UPDATE")) {
                        return List.of(markRow(markId, scId, requestId, 5, 0, "RETURNED", "BOTH", 5, 0, 0, 0, 0));
                    }
                    return List.of();
                });

        VendorDcRequestRemoteResponse remote = new VendorDcRequestRemoteResponse(
                requestId, "DC_RAISED", "DUAL", "v1", "Vendor A", null, "SC-1", "PO-1",
                "Shaft", "Plating", BigDecimal.valueOf(5), null, "dc1", "DC/001", "item1", "OPEN",
                null, null, null,
                BigDecimal.valueOf(5), BigDecimal.ZERO, BigDecimal.valueOf(4), BigDecimal.ONE, null,
                "BOTH", null, null, null);

        service.processPolledReturnAndDualMatch(markId, remote);

        assertTrue(findUpdates("SET rm_record_passed_qty").isEmpty());
        verify(finalizer, never()).finalizeApprovedPieceVerdicts(any(), any(), any());
    }

    @SuppressWarnings("unchecked")
    @Test
    void dispatchVerdictOutboxBatch_conflictStopsRetryAndMarksReworkConflict() {
        UUID outboxId = UUID.randomUUID();
        UUID markId = UUID.randomUUID();
        UUID verdictId = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        UUID reworkRef = UUID.randomUUID();
        String json = """
                {"verdictId":"%s","requestId":"%s","passedQty":3,"rejectedQty":1,"qcMode":"PRODUCTION","isFinal":true,"reworkRef":"%s"}
                """.formatted(verdictId, requestId, reworkRef);

        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> {
                    RowMapper<?> mapper = inv.getArgument(2, RowMapper.class);
                    java.sql.ResultSet rs = mock(java.sql.ResultSet.class);
                    when(rs.getObject("id", UUID.class)).thenReturn(outboxId);
                    when(rs.getString("aggregate_id")).thenReturn(markId.toString());
                    when(rs.getString("payload_text")).thenReturn(json);
                    when(rs.getInt("attempts")).thenReturn(0);
                    return List.of(mapper.mapRow(rs, 0));
                });
        when(rmPort.sendQcVerdict(any())).thenReturn(RemoteCallResult.conflict(409, "CONFLICT", "Already decided"));

        int processed = service.dispatchVerdictOutboxBatch();

        assertEquals(1, processed);
        CapturedUpdate outboxUpdate = findUpdates("UPDATE outbox_events").stream()
                .filter(u -> u.sql.contains("sent_at"))
                .findFirst().orElseThrow();
        assertEquals("DEAD_LETTER", outboxUpdate.param("status"));
        assertTrue(findUpdates("UPDATE vendor_marks").getFirst().sql.contains("'CONFLICT'"));
        assertTrue(findUpdates("UPDATE vendor_rework_cycles").getFirst().sql.contains("'CONFLICT'"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void dispatchVerdictOutboxBatch_okMarksPublishedAndReworkSentToRm() {
        UUID outboxId = UUID.randomUUID();
        UUID markId = UUID.randomUUID();
        UUID verdictId = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        UUID reworkRef = UUID.randomUUID();
        String json = """
                {"verdictId":"%s","requestId":"%s","passedQty":3,"rejectedQty":1,"qcMode":"BOTH","isFinal":true,"reworkRef":"%s"}
                """.formatted(verdictId, requestId, reworkRef);

        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> {
                    RowMapper<?> mapper = inv.getArgument(2, RowMapper.class);
                    java.sql.ResultSet rs = mock(java.sql.ResultSet.class);
                    when(rs.getObject("id", UUID.class)).thenReturn(outboxId);
                    when(rs.getString("aggregate_id")).thenReturn(markId.toString());
                    when(rs.getString("payload_text")).thenReturn(json);
                    when(rs.getInt("attempts")).thenReturn(0);
                    return List.of(mapper.mapRow(rs, 0));
                });
        when(rmPort.sendQcVerdict(any())).thenReturn(RemoteCallResult.ok(
                new VendorQcVerdictRemoteResponse(verdictId, requestId, BigDecimal.valueOf(3),
                        BigDecimal.ONE, BigDecimal.ZERO, "OPEN"),
                200));

        int processed = service.dispatchVerdictOutboxBatch();

        assertEquals(1, processed);
        CapturedUpdate outboxUpdate = findUpdates("UPDATE outbox_events").stream()
                .filter(u -> u.sql.contains("sent_at"))
                .findFirst().orElseThrow();
        assertEquals("PUBLISHED", outboxUpdate.param("status"));
        assertTrue(findUpdates("UPDATE vendor_marks").getFirst().sql.contains("'SENT'"));
        assertTrue(findUpdates("UPDATE vendor_rework_cycles").getFirst().sql.contains("'SENT_TO_RM'"));
    }

    @Test
    void qcWorklistWhereClause_excludesBothSingleAndRmVendorModes() throws Exception {
        Field field = JdbcWorklistRepository.class.getDeclaredField("QC_WORKLIST_WHERE_CLAUSE");
        field.setAccessible(true);
        String whereClause = (String) field.get(null);
        assertTrue(whereClause.contains("vm_single.verification_mode IN ('SINGLE', 'RM')"));
    }

    private List<CapturedUpdate> findUpdates(String sqlSubstring) {
        return updates.stream().filter(u -> u.sql.contains(sqlSubstring)).toList();
    }

    private static Map<String, Object> markRow(
            UUID markId,
            UUID scId,
            UUID requestId,
            int qty,
            int cancelledQty,
            String status,
            String mode,
            int rmSeen,
            int rmPending,
            int rmPassed,
            int rmRejected,
            int settledRmPassed) {
        Map<String, Object> map = new HashMap<>();
        map.put("id", markId);
        map.put("sc_id", scId);
        map.put("request_id", requestId);
        map.put("quantity", qty);
        map.put("cancelled_quantity", cancelledQty);
        map.put("status", status);
        map.put("verification_mode", mode);
        map.put("dc_number", "DC/001");
        map.put("rm_returned_qty_seen", rmSeen);
        map.put("rm_qc_pending_qty", rmPending);
        map.put("rm_qc_passed_qty", rmPassed);
        map.put("rm_qc_rejected_qty", rmRejected);
        map.put("settled_prod_passed_qty", 0);
        map.put("settled_prod_rejected_qty", 0);
        map.put("settled_rm_passed_qty", settledRmPassed);
        map.put("settled_rm_rejected_qty", 0);
        return map;
    }

    private static Map<String, Object> candidatePiece(
            UUID poId, UUID pieceId, UUID scId, UUID tripId, String serial) {
        Map<String, Object> map = new HashMap<>();
        map.put("piece_operation_id", poId);
        map.put("piece_id", pieceId);
        map.put("sc_id", scId);
        map.put("sc_product_id", UUID.randomUUID());
        map.put("snapshot_step_id", UUID.randomUUID());
        map.put("serial_number", serial);
        map.put("op_status", "QC_PENDING");
        map.put("piece_status", "IN_PRODUCTION");
        map.put("trip_id", tripId);
        return map;
    }

    private record CapturedUpdate(String sql, SqlParameterSource params) {
        Object param(String name) {
            return params instanceof MapSqlParameterSource ms ? ms.getValue(name) : null;
        }
    }

    private static <T> ObjectProvider<T> providerOf(T instance) {
        return new ObjectProvider<>() {
            @Override
            public T getObject(Object... args) {
                return instance;
            }

            @Override
            public T getIfAvailable() {
                return instance;
            }

            @Override
            public T getIfUnique() {
                return instance;
            }

            @Override
            public T getObject() {
                return instance;
            }

            @Override
            public void forEach(Consumer<? super T> action) {
                if (instance != null) {
                    action.accept(instance);
                }
            }
        };
    }
}
