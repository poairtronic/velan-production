package com.velan.production.vendor.internal.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.velan.production.integration.api.RmVendorRequestDtos.RemoteCallResult;
import com.velan.production.integration.api.RmVendorRequestDtos.VendorDcRequestRemoteResponse;
import com.velan.production.integration.api.RmVendorRequestDtos.VendorQcVerdictPayload;
import com.velan.production.integration.api.RmVendorRequestDtos.VendorQcVerdictRemoteResponse;
import com.velan.production.integration.api.RmVendorRequestPort;
import com.velan.production.quality.api.VendorQcFinalizerPort;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.vendor.api.VendorReturnQcBridgePort.V2PieceVerdictSubmission;
import java.math.BigDecimal;
import java.sql.ResultSet;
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
import org.springframework.transaction.support.SimpleTransactionStatus;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class VendorDcS1FixesUnitTests {

    private static final Instant NOW = Instant.parse("2026-12-30T10:30:00Z");

    private NamedParameterJdbcTemplate jdbc;
    private RmVendorRequestPort rmPort;
    private VendorReturnQcService service;
    private List<CapturedUpdate> updates;

    @BeforeEach
    void setUp() {
        jdbc = mock(NamedParameterJdbcTemplate.class);
        rmPort = mock(RmVendorRequestPort.class);
        VendorQcFinalizerPort finalizer = mock(VendorQcFinalizerPort.class);
        updates = new ArrayList<>();

        when(rmPort.isV2Enabled()).thenReturn(true);
        when(rmPort.isReturnQcEnabled()).thenReturn(true);

        when(jdbc.update(anyString(), any(SqlParameterSource.class))).thenAnswer(inv -> {
            updates.add(new CapturedUpdate(
                    inv.getArgument(0, String.class),
                    inv.getArgument(1, SqlParameterSource.class)));
            return 1;
        });

        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenAnswer(inv -> new SimpleTransactionStatus());
        ObjectMapper mapper = JsonMapper.builder().build();

        service = new VendorReturnQcService(
                jdbc,
                providerOf(rmPort),
                providerOf(finalizer),
                mapper,
                providerOf(txManager));
    }

    @Test
    void recordV2BatchSubmissions_v2Disabled_throwsVisibleError() {
        when(rmPort.isV2Enabled()).thenReturn(false);

        IllegalStateException ex = assertThrows(IllegalStateException.class, () ->
                service.recordV2BatchSubmissions(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        "PRODUCTION",
                        List.of(new V2PieceVerdictSubmission(UUID.randomUUID(), UUID.randomUUID(), "PASS", null)),
                        UUID.randomUUID(),
                        NOW));
        assertTrue(ex.getMessage().contains("VENDOR_DC_V2_ENABLED"));
    }

    @Test
    void recordV2BatchSubmissions_missingDcItemId_throwsValidationException() {
        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class))).thenReturn(List.of());
        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class), eq(String.class))).thenReturn(List.of());

        assertThrows(ValidationException.class, () ->
                service.recordV2BatchSubmissions(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        "PRODUCTION",
                        List.of(new V2PieceVerdictSubmission(UUID.randomUUID(), UUID.randomUUID(), "PASS", null)),
                        UUID.randomUUID(),
                        NOW));
        verify(rmPort, never()).enqueueQcVerdict(any(), any(), any());
    }

    @Test
    void onPmDispositionExecuted_continueMissingDcItemId_throwsValidationException() {
        UUID verdictId = UUID.randomUUID();
        UUID markId = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        Map<String, Object> row = new HashMap<>();
        row.put("verdict_id", verdictId);
        row.put("vendor_mark_id", markId);
        row.put("request_id", requestId);
        row.put("dc_item_id", null);
        row.put("sc_id", scId);
        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class))).thenReturn(List.of(row));
        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class), eq(String.class))).thenReturn(List.of());

        assertThrows(ValidationException.class, () ->
                service.onPmDispositionExecuted(
                        UUID.randomUUID(), UUID.randomUUID(), "CONTINUE", "Accepted by PM", UUID.randomUUID(), NOW));
        verify(rmPort, never()).enqueueQcVerdict(any(), any(), any());
    }

    @Test
    void processPolledReturnAndDualMatch_singleLineReturnTrip_insertsDcItemId() {
        UUID markId = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID poId = UUID.randomUUID();
        UUID pieceId = UUID.randomUUID();

        Map<String, Object> mark = new HashMap<>();
        mark.put("id", markId);
        mark.put("sc_id", scId);
        mark.put("request_id", requestId);
        mark.put("quantity", 1);
        mark.put("cancelled_quantity", 0);
        mark.put("status", "AT_VENDOR");
        mark.put("verification_mode", "PRODUCTION");
        mark.put("dc_number", "SDC/001");
        mark.put("rm_returned_qty_seen", 0);
        mark.put("rm_qc_pending_qty", 0);
        mark.put("rm_qc_passed_qty", 0);
        mark.put("rm_qc_rejected_qty", 0);
        mark.put("settled_prod_passed_qty", 0);
        mark.put("settled_prod_rejected_qty", 0);
        mark.put("settled_rm_passed_qty", 0);
        mark.put("settled_rm_rejected_qty", 0);

        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class)))
                .thenAnswer(inv -> {
                    String sql = inv.getArgument(0, String.class);
                    if (sql.contains("FROM vendor_marks") && sql.contains("FOR UPDATE")) {
                        return List.of(mark);
                    }
                    if (sql.contains("FROM piece_operations po")) {
                        return List.of(Map.of("po_id", poId, "piece_id", pieceId, "op_status", "WAITING"));
                    }
                    return List.of();
                });
        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), eq(Integer.class))).thenReturn(0);

        VendorDcRequestRemoteResponse remote = new VendorDcRequestRemoteResponse(
                requestId, "DC_RAISED", "DUAL", "v1", "Vendor A", null, "SC-1", "PO-1",
                "Shaft", "Plating", BigDecimal.ONE, null, "dc1", "SDC/001", "dc-item-single-1", "OPEN",
                null, null, null,
                BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE,
                "PRODUCTION", Boolean.FALSE, null, null, null, null);

        service.processPolledReturnAndDualMatch(markId, remote);

        CapturedUpdate tripInsert = findUpdates("INSERT INTO vendor_return_trips").getFirst();
        assertTrue(tripInsert.sql.contains("dc_item_id"));
        assertEquals("dc-item-single-1", tripInsert.param("dcItemId"));
    }

    @Test
    void dispatchVerdictOutboxBatch_v2DisabledWithPendingOutbox_flagsVisibleFailure() {
        UUID markId = UUID.randomUUID();
        when(rmPort.isV2Enabled()).thenReturn(false);
        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class), eq(String.class)))
                .thenReturn(List.of(markId.toString()));

        int processed = service.dispatchVerdictOutboxBatch();

        assertEquals(0, processed);
        CapturedUpdate markUpdate = findUpdates("UPDATE vendor_marks").getFirst();
        assertTrue(markUpdate.sql.contains("'FAILED'"));
        assertTrue(String.valueOf(markUpdate.param("err")).contains("VENDOR_DC_V2_ENABLED"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void dispatchVerdictOutboxBatch_missingDcItemId_deadLettersAndFlagsFailureWithoutCallingRm() {
        UUID outboxId = UUID.randomUUID();
        UUID markId = UUID.randomUUID();
        UUID verdictId = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        String json = """
                {"verdictId":"%s","requestId":"%s","passedQty":1,"rejectedQty":0,"qcMode":"PRODUCTION","isFinal":true,"action":"PASS","quantity":1}
                """.formatted(verdictId, requestId);

        stubClaimedOutbox(outboxId, markId, json);
        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class), eq(String.class))).thenReturn(List.of());

        int processed = service.dispatchVerdictOutboxBatch();

        assertEquals(1, processed);
        verify(rmPort, never()).sendQcVerdict(any());
        CapturedUpdate outboxUpdate = findUpdates("UPDATE outbox_events").stream()
                .filter(u -> u.sql.contains("sent_at")).findFirst().orElseThrow();
        assertEquals("DEAD_LETTER", outboxUpdate.param("status"));
        assertTrue(String.valueOf(outboxUpdate.param("error")).contains("dcItemId"));
        assertTrue(findUpdates("UPDATE vendor_marks").getFirst().sql.contains("'FAILED'"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void dispatchVerdictOutboxBatch_rm200PendingDidNotDrop_marksSentWithWarning() {
        UUID outboxId = UUID.randomUUID();
        UUID markId = UUID.randomUUID();
        UUID verdictId = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        String json = """
                {"verdictId":"%s","requestId":"%s","dcItemId":"item-1","passedQty":1,"rejectedQty":0,"qcMode":"PRODUCTION","isFinal":true,"action":"PASS","quantity":1}
                """.formatted(verdictId, requestId);

        stubClaimedOutbox(outboxId, markId, json);
        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class), eq(Integer.class)))
                .thenReturn(List.of(2));
        when(rmPort.sendQcVerdict(any())).thenReturn(RemoteCallResult.ok(
                new VendorQcVerdictRemoteResponse(
                        verdictId, requestId, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.valueOf(2), "OPEN"),
                200));

        service.dispatchVerdictOutboxBatch();

        ArgumentCaptor<VendorQcVerdictPayload> captor = ArgumentCaptor.forClass(VendorQcVerdictPayload.class);
        verify(rmPort).sendQcVerdict(captor.capture());
        assertEquals("item-1", captor.getValue().dcItemId());

        CapturedUpdate outboxUpdate = findUpdates("UPDATE outbox_events").stream()
                .filter(u -> u.sql.contains("sent_at")).findFirst().orElseThrow();
        assertEquals("PUBLISHED", outboxUpdate.param("status"));
        assertEquals(0, findUpdates("SET verdict_send_status = 'FAILED'").size());
        CapturedUpdate markUpdate = findUpdates("SET verdict_send_status = 'SENT'").getFirst();
        String warn = String.valueOf(markUpdate.param("warn"));
        assertTrue(warn.contains("delivered; RM pending count not confirmed"));
        assertTrue(warn.contains("before: 2, after: 2"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void dispatchVerdictOutboxBatch_rm200MissingPendingQty_marksSentWithWarning() {
        UUID outboxId = UUID.randomUUID();
        UUID markId = UUID.randomUUID();
        UUID verdictId = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        String json = """
                {"verdictId":"%s","requestId":"%s","dcItemId":"item-1","passedQty":1,"rejectedQty":0,"qcMode":"PRODUCTION","isFinal":true,"action":"PASS","quantity":1}
                """.formatted(verdictId, requestId);

        stubClaimedOutbox(outboxId, markId, json);
        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class), eq(Integer.class)))
                .thenReturn(List.of(2));
        when(rmPort.sendQcVerdict(any())).thenReturn(RemoteCallResult.ok(
                new VendorQcVerdictRemoteResponse(
                        verdictId, requestId, BigDecimal.ONE, BigDecimal.ZERO, null, "OPEN"),
                200));

        service.dispatchVerdictOutboxBatch();

        CapturedUpdate outboxUpdate = findUpdates("UPDATE outbox_events").stream()
                .filter(u -> u.sql.contains("sent_at")).findFirst().orElseThrow();
        assertEquals("PUBLISHED", outboxUpdate.param("status"));
        assertEquals(0, findUpdates("SET verdict_send_status = 'FAILED'").size());
        CapturedUpdate markUpdate = findUpdates("SET verdict_send_status = 'SENT'").getFirst();
        String warn = String.valueOf(markUpdate.param("warn"));
        assertTrue(warn.contains("delivered; RM pending count not confirmed"));
        assertTrue(warn.contains("before: 2, after: missing"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void dispatchVerdictOutboxBatch_retryAfterPollAlreadyUpdatedPending_marksSentWithWarning() {
        UUID outboxId = UUID.randomUUID();
        UUID markId = UUID.randomUUID();
        UUID verdictId = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        String json = """
                {"verdictId":"%s","requestId":"%s","dcItemId":"item-1","passedQty":1,"rejectedQty":0,"qcMode":"PRODUCTION","isFinal":true,"action":"PASS","quantity":1}
                """.formatted(verdictId, requestId);

        stubClaimedOutbox(outboxId, markId, json);
        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class), eq(Integer.class)))
                .thenReturn(List.of(1));
        when(rmPort.sendQcVerdict(any())).thenReturn(RemoteCallResult.ok(
                new VendorQcVerdictRemoteResponse(
                        verdictId, requestId, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE, "OPEN"),
                200));

        service.dispatchVerdictOutboxBatch();

        CapturedUpdate outboxUpdate = findUpdates("UPDATE outbox_events").stream()
                .filter(u -> u.sql.contains("sent_at")).findFirst().orElseThrow();
        assertEquals("PUBLISHED", outboxUpdate.param("status"));
        assertEquals(0, findUpdates("SET verdict_send_status = 'FAILED'").size());
        CapturedUpdate markUpdate = findUpdates("SET verdict_send_status = 'SENT'").getFirst();
        String warn = String.valueOf(markUpdate.param("warn"));
        assertTrue(warn.contains("delivered; RM pending count not confirmed"));
        assertTrue(warn.contains("before: 1, after: 1"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void dispatchVerdictOutboxBatch_rm200PendingDropped_marksSentWithNoWarning() {
        UUID outboxId = UUID.randomUUID();
        UUID markId = UUID.randomUUID();
        UUID verdictId = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        String json = """
                {"verdictId":"%s","requestId":"%s","dcItemId":"item-1","passedQty":1,"rejectedQty":0,"qcMode":"PRODUCTION","isFinal":true,"action":"PASS","quantity":1}
                """.formatted(verdictId, requestId);

        stubClaimedOutbox(outboxId, markId, json);
        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class), eq(Integer.class)))
                .thenReturn(List.of(2));
        when(rmPort.sendQcVerdict(any())).thenReturn(RemoteCallResult.ok(
                new VendorQcVerdictRemoteResponse(
                        verdictId, requestId, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE, "OPEN"),
                200));

        service.dispatchVerdictOutboxBatch();

        CapturedUpdate outboxUpdate = findUpdates("UPDATE outbox_events").stream()
                .filter(u -> u.sql.contains("sent_at")).findFirst().orElseThrow();
        assertEquals("PUBLISHED", outboxUpdate.param("status"));
        assertNull(outboxUpdate.param("error"));
        CapturedUpdate markUpdate = findUpdates("SET verdict_send_status = 'SENT'").getFirst();
        assertNull(markUpdate.param("warn"));
        assertEquals(0, findUpdates("SET verdict_send_status = 'FAILED'").size());
    }

    @SuppressWarnings("unchecked")
    @Test
    void listAnomalies_includesSentWithPendingCountWarning() {
        when(jdbc.query(anyString(), any(RowMapper.class))).thenReturn(List.of());

        service.listAnomalies();

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(sqlCaptor.capture(), any(RowMapper.class));
        assertTrue(sqlCaptor.getValue().contains(
                "vm.verdict_send_status = 'SENT' AND vm.verdict_send_error IS NOT NULL"));
    }

    @SuppressWarnings("unchecked")
    private void stubClaimedOutbox(UUID outboxId, UUID markId, String json) {
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> {
                    RowMapper<?> mapper = inv.getArgument(2, RowMapper.class);
                    ResultSet rs = mock(ResultSet.class);
                    when(rs.getObject("id", UUID.class)).thenReturn(outboxId);
                    when(rs.getString("aggregate_id")).thenReturn(markId.toString());
                    when(rs.getString("payload_text")).thenReturn(json);
                    when(rs.getInt("attempts")).thenReturn(0);
                    return List.of(mapper.mapRow(rs, 0));
                });
    }

    private List<CapturedUpdate> findUpdates(String sqlSubstring) {
        return updates.stream().filter(u -> u.sql.contains(sqlSubstring)).toList();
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
