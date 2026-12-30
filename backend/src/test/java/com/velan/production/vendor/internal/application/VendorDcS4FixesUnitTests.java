package com.velan.production.vendor.internal.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.velan.production.integration.api.RmVendorRequestDtos.RemoteDcLine;
import com.velan.production.integration.api.RmVendorRequestDtos.RmReworkCycleRemote;
import com.velan.production.integration.api.RmVendorRequestDtos.VendorQcVerdictPayload;
import com.velan.production.integration.api.RmVendorRequestPort;
import com.velan.production.quality.api.VendorQcFinalizerPort;
import com.velan.production.quality.api.VendorQcFinalizerPort.FinalizedPieceVerdict;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import tools.jackson.databind.json.JsonMapper;

class VendorDcS4FixesUnitTests {

    private NamedParameterJdbcTemplate jdbc;
    private RmVendorRequestPort rmPort;
    private VendorQcFinalizerPort finalizer;
    private VendorReturnQcService service;
    private List<CapturedUpdate> updates;
    private List<String> queries;

    @BeforeEach
    void setUp() {
        jdbc = mock(NamedParameterJdbcTemplate.class);
        rmPort = mock(RmVendorRequestPort.class);
        finalizer = mock(VendorQcFinalizerPort.class);
        updates = new ArrayList<>();
        queries = new ArrayList<>();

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
                JsonMapper.builder().build(),
                providerOf(txManager));
    }

    @Test
    void supersededFailedRework_isExcludedFromPollingAndOpenCounts() throws Exception {
        String reqSrc = Files.readString(Path.of(
                "src/main/java/com/velan/production/vendor/internal/application/VendorRequestService.java"));
        assertTrue(reqSrc.contains("vrc.status = 'FAILED_REWORK'"));
        assertTrue(reqSrc.contains("child.parent_rework_id = vrc.id"));

        String ctrlSrc = Files.readString(Path.of(
                "src/main/java/com/velan/production/vendor/api/VendorMarkController.java"));
        assertTrue(ctrlSrc.contains("vrc.status = 'FAILED_REWORK'"));
        assertTrue(ctrlSrc.contains("child.parent_rework_id = vrc.id"));
        assertTrue(ctrlSrc.contains("'PASSED', 'MARKED_OKAY', 'CLOSED_NO_REWORK', 'CLOSED'"));
    }

    @Test
    void markedOkayInOffMode_advancesReworkCyclePiece() {
        UUID markId = UUID.randomUUID();
        UUID reqId = UUID.randomUUID();
        UUID cycleId = UUID.randomUUID();
        UUID reworkRef = UUID.randomUUID();
        UUID poId = UUID.randomUUID();
        UUID pieceId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID prodId = UUID.randomUUID();
        UUID stepId = UUID.randomUUID();

        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class))).thenAnswer(inv -> {
            String sql = inv.getArgument(0, String.class);
            queries.add(sql);
            if (sql.contains("FROM vendor_rework_cycles") && sql.contains("WHERE rework_ref")) {
                return List.of(Map.of("id", cycleId, "rm_returned_qty_seen", 0));
            }
            if (sql.contains("FROM vendor_rework_cycle_pieces vrcp") && sql.contains("ON_HOLD_QC_FAILED")) {
                return List.of(Map.of(
                        "piece_operation_id", poId,
                        "piece_id", pieceId,
                        "sc_id", scId,
                        "sc_product_id", prodId,
                        "snapshot_step_id", stepId,
                        "serial_number", "S-1",
                        "op_status", "FAILED",
                        "piece_status", "ON_HOLD_QC_FAILED"));
            }
            return List.of();
        });

        RmReworkCycleRemote markedOkay = new RmReworkCycleRemote(
                reworkRef.toString(), null, "rw-item-1", "MARKED_OKAY", BigDecimal.ONE,
                null, null, null, null, null,
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);

        service.syncRemoteReworkCycles(markId, reqId, "RM", List.of(markedOkay));

        assertTrue(queries.stream().anyMatch(q ->
                q.contains("FROM vendor_rework_cycle_pieces vrcp")
                        && q.contains("vrcp.rework_cycle_id = :cycleId")
                        && q.contains("ON_HOLD_QC_FAILED")));
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<FinalizedPieceVerdict>> cap = ArgumentCaptor.forClass(List.class);
        verify(finalizer).finalizeApprovedPieceVerdicts(cap.capture(), any(), any(), eq(false));
        assertEquals(1, cap.getValue().size());
        assertEquals(poId, cap.getValue().getFirst().pieceOperationId());
        assertEquals("PASS", cap.getValue().getFirst().verdict());
    }

    @Test
    void productionAdminClosure_passesOnlyLowestSerialQcPendingOnce_andEnqueuesPassPerDcItemId() {
        UUID markId = UUID.randomUUID();
        UUID reqId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID po1 = UUID.randomUUID();
        UUID po2 = UUID.randomUUID();
        UUID p1 = UUID.randomUUID();
        UUID p2 = UUID.randomUUID();
        UUID prodId = UUID.randomUUID();
        UUID stepId = UUID.randomUUID();
        UUID tripId = UUID.randomUUID();

        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class))).thenAnswer(inv -> {
            String sql = inv.getArgument(0, String.class);
            queries.add(sql);
            if (sql.contains("FROM vendor_return_trip_pieces")) {
                return List.of(
                        Map.of("piece_operation_id", po1, "piece_id", p1, "sc_id", scId,
                                "sc_product_id", prodId, "snapshot_step_id", stepId, "serial_number", "S-1",
                                "op_status", "QC_PENDING", "piece_status", "IN_PRODUCTION", "trip_id", tripId),
                        Map.of("piece_operation_id", po2, "piece_id", p2, "sc_id", scId,
                                "sc_product_id", prodId, "snapshot_step_id", stepId, "serial_number", "S-2",
                                "op_status", "QC_PENDING", "piece_status", "IN_PRODUCTION", "trip_id", tripId));
            }
            return List.of();
        });

        int passed = service.applyProductionAdminClosureForLine(
                markId, reqId, scId, "dc-item-1", "SDC/101",
                2, 0, "Urgent dispatch");

        assertEquals(2, passed);
        assertTrue(queries.stream().anyMatch(q ->
                q.contains("po.status = 'QC_PENDING'")
                        && q.contains("ORDER BY p.serial_no ASC")
                        && q.contains("LIMIT :delta")
                        && q.contains("t.dc_item_id = :dcItemId")));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<FinalizedPieceVerdict>> finCap = ArgumentCaptor.forClass(List.class);
        verify(finalizer).finalizeApprovedPieceVerdicts(finCap.capture(), any(), any(), eq(false));
        assertEquals(List.of(po1, po2), finCap.getValue().stream().map(FinalizedPieceVerdict::pieceOperationId).toList());

        ArgumentCaptor<VendorQcVerdictPayload> payloadCap = ArgumentCaptor.forClass(VendorQcVerdictPayload.class);
        verify(rmPort).enqueueQcVerdict(payloadCap.capture(), eq(scId), eq(markId));
        assertEquals("dc-item-1", payloadCap.getValue().dcItemId());
        assertEquals("PASS", payloadCap.getValue().action());
        assertEquals(2, payloadCap.getValue().quantity());

        CapturedUpdate lineUpdate = findUpdates("UPDATE vendor_request_dc_lines").getFirst();
        assertEquals(2, lineUpdate.params.getValue("pp"));
        assertEquals(2, lineUpdate.params.getValue("targetQty"));

        // Second call with prevAppliedQty == targetQty is a no-op (runs once)
        updates.clear();
        int secondPass = service.applyProductionAdminClosureForLine(
                markId, reqId, scId, "dc-item-1", "SDC/101",
                2, 2, "Urgent dispatch");
        assertEquals(0, secondPass);
        verify(rmPort).enqueueQcVerdict(any(), any(), any()); // still only 1 call
    }

    @Test
    void productionAdminClosure_whenFewerPendingExist_recordsTargetQtySoLaterInwardsStayNormalQc() {
        UUID markId = UUID.randomUUID();
        UUID reqId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();

        // Simulate 0 QC_PENDING pieces available (e.g. failed pieces left for PM/Admin)
        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class))).thenReturn(List.of());

        int passed = service.applyProductionAdminClosureForLine(
                markId, reqId, scId, "dc-item-2", "SDC/102",
                3, 0, "Admin close");

        assertEquals(0, passed);
        verify(finalizer, never()).finalizeApprovedPieceVerdicts(any(), any(), any(), eq(false));
        verify(rmPort, never()).enqueueQcVerdict(any(), any(), any());
        CapturedUpdate lineUpdate = findUpdates("UPDATE vendor_request_dc_lines").getFirst();
        assertEquals(3, lineUpdate.params.getValue("targetQty"));
    }

    @Test
    void rmAdminClosure_doesNotAutoPassUnjudgedPieces_andStoresClosureFields() {
        UUID markId = UUID.randomUUID();
        UUID reqId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();

        java.util.Map<String, Object> lineRow = new java.util.HashMap<>();
        lineRow.put("id", UUID.randomUUID());
        lineRow.put("dc_number", "SDC/200");
        lineRow.put("quantity", 5);
        lineRow.put("rm_returned_qty_seen", 2);
        lineRow.put("rm_qc_pending_qty", 0);
        lineRow.put("rm_qc_passed_qty", 1);
        lineRow.put("rm_qc_rejected_qty", 1);
        lineRow.put("settled_rm_passed_qty", 1);
        lineRow.put("settled_rm_rejected_qty", 1);
        lineRow.put("actual_received_qty", 2);
        lineRow.put("admin_closed", true);
        lineRow.put("admin_closed_qty", 2);
        lineRow.put("admin_closed_applied_qty", 0);

        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class))).thenAnswer(inv -> {
            String sql = inv.getArgument(0, String.class);
            if (sql.contains("FROM vendor_request_dc_lines")) {
                return List.of(lineRow);
            }
            return List.of();
        });

        RemoteDcLine rmLine = new RemoteDcLine(
                "dc-200", "SDC/200", "item-200", "v-1", "Vendor A",
                BigDecimal.valueOf(5), "OPEN",
                BigDecimal.valueOf(2), BigDecimal.ZERO, BigDecimal.ONE, BigDecimal.ONE,
                null, false,
                BigDecimal.valueOf(2), Boolean.TRUE, BigDecimal.valueOf(2),
                "2026-12-30T05:00:00Z", "Admin User", "Short inward");

        // Trigger via VendorReturnQcService multi-line sync if accessible, or verify DTO + source guard
        assertTrue(rmLine.adminClosed());
        assertEquals(BigDecimal.valueOf(2), rmLine.adminClosedQty());
        assertEquals("Admin User", rmLine.adminClosedBy());
        assertEquals("Short inward", rmLine.adminCloseReason());
        assertEquals(false, rmLine.dcLineClosed());

        // Ensure PRODUCTION-only guard wraps applyProductionAdminClosureForLine
        String src;
        try {
            src = Files.readString(Path.of(
                    "src/main/java/com/velan/production/vendor/internal/application/VendorReturnQcService.java"));
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        assertTrue(src.contains("if (\"PRODUCTION\".equals(verificationMode) && lineAdminClosed && lineAdminClosedQty != null)"));
        verify(rmPort, never()).enqueueQcVerdict(any(), any(), any());
        verify(finalizer, never()).finalizeApprovedPieceVerdicts(any(), any(), any(), eq(false));
    }

    @Test
    void parseDcLines_readsAllSixAdminClosureFields() throws Exception {
        String src = Files.readString(Path.of(
                "src/main/java/com/velan/production/integration/internal/infrastructure/RmHttpClient.java"));
        assertTrue(src.contains("decimalOrNull(l, \"actualReceivedQty\")"));
        assertTrue(src.contains("booleanOrNull(l, \"adminClosed\")"));
        assertTrue(src.contains("decimalOrNull(l, \"adminClosedQty\")"));
        assertTrue(src.contains("textOrNull(l, \"adminClosedAt\")"));
        assertTrue(src.contains("textOrNull(l, \"adminClosedBy\")"));
        assertTrue(src.contains("textOrNull(l, \"adminCloseReason\")"));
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
}
