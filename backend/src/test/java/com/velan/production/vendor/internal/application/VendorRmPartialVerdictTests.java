package com.velan.production.vendor.internal.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.velan.production.integration.api.RmVendorRequestDtos.VendorDcRequestRemoteResponse;
import com.velan.production.integration.api.RmVendorRequestPort;
import com.velan.production.quality.api.VendorQcFinalizerPort;
import com.velan.production.quality.api.VendorQcFinalizerPort.FinalizedPieceVerdict;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

class VendorRmPartialVerdictTests {

    @SuppressWarnings("unchecked")
    private VendorReturnQcService createService(
            NamedParameterJdbcTemplate jdbc,
            RmVendorRequestPort rmPort,
            VendorQcFinalizerPort finalizer) {
        ObjectProvider<RmVendorRequestPort> rmProvider = mock(ObjectProvider.class);
        ObjectProvider<VendorQcFinalizerPort> finProvider = mock(ObjectProvider.class);
        ObjectProvider<PlatformTransactionManager> tmProvider = mock(ObjectProvider.class);
        when(rmProvider.getIfAvailable()).thenReturn(rmPort);
        when(finProvider.getIfAvailable()).thenReturn(finalizer);
        when(tmProvider.getIfAvailable()).thenReturn(null);
        return new VendorReturnQcService(jdbc, rmProvider, finProvider, new ObjectMapper(), tmProvider);
    }

    @Test
    void rmModePartialVerdictAppliesPassAndFailImmediatelyWithoutHoldingBatch() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        RmVendorRequestPort rmPort = mock(RmVendorRequestPort.class);
        VendorQcFinalizerPort finalizer = mock(VendorQcFinalizerPort.class);
        when(rmPort.isReturnQcEnabled()).thenReturn(true);
        when(rmPort.isV2Enabled()).thenReturn(true);

        UUID markId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        UUID po1 = UUID.randomUUID();
        UUID po2 = UUID.randomUUID();
        UUID piece1 = UUID.randomUUID();
        UUID piece2 = UUID.randomUUID();
        UUID prodId = UUID.randomUUID();
        UUID stepId = UUID.randomUUID();
        UUID tripId = UUID.randomUUID();

        when(jdbc.queryForList(contains("FROM vendor_marks"), any(SqlParameterSource.class)))
                .thenReturn(List.of(Map.ofEntries(
                        Map.entry("id", markId),
                        Map.entry("sc_id", scId),
                        Map.entry("request_id", requestId),
                        Map.entry("quantity", 2),
                        Map.entry("cancelled_quantity", 0),
                        Map.entry("status", "RETURNED"),
                        Map.entry("verification_mode", "RM"),
                        Map.entry("dc_number", "DC-100"),
                        Map.entry("rm_returned_qty_seen", 2),
                        Map.entry("rm_qc_pending_qty", 0),
                        Map.entry("rm_qc_passed_qty", 1),
                        Map.entry("rm_qc_rejected_qty", 1),
                        Map.entry("settled_prod_passed_qty", 0),
                        Map.entry("settled_prod_rejected_qty", 0),
                        Map.entry("settled_rm_passed_qty", 0),
                        Map.entry("settled_rm_rejected_qty", 0))));

        when(jdbc.queryForList(contains("FROM vendor_return_trip_pieces tp"), any(SqlParameterSource.class)))
                .thenReturn(List.of(
                        Map.of(
                                "piece_operation_id", po1,
                                "piece_id", piece1,
                                "sc_id", scId,
                                "sc_product_id", prodId,
                                "snapshot_step_id", stepId,
                                "serial_number", "S-001",
                                "op_status", "QC_PENDING",
                                "piece_status", "IN_PRODUCTION",
                                "trip_id", tripId),
                        Map.of(
                                "piece_operation_id", po2,
                                "piece_id", piece2,
                                "sc_id", scId,
                                "sc_product_id", prodId,
                                "snapshot_step_id", stepId,
                                "serial_number", "S-002",
                                "op_status", "QC_PENDING",
                                "piece_status", "IN_PRODUCTION",
                                "trip_id", tripId)));

        VendorDcRequestRemoteResponse remote = new VendorDcRequestRemoteResponse(
                requestId, "RETURNED", "RM", "v-1", "Vendor A", "rm-sc-1", "SC-100", "PO-100",
                "Prod A", "OP10", java.math.BigDecimal.valueOf(2), null,
                "dc-id", "DC-100", "dc-item-id", "RETURNED", null, null, null,
                java.math.BigDecimal.valueOf(2), java.math.BigDecimal.ZERO,
                java.math.BigDecimal.ONE, java.math.BigDecimal.ONE, java.math.BigDecimal.valueOf(2));

        VendorReturnQcService service = createService(jdbc, rmPort, finalizer);
        service.processPolledReturnAndDualMatch(markId, remote);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<FinalizedPieceVerdict>> captor = ArgumentCaptor.forClass(List.class);
        verify(finalizer).finalizeApprovedPieceVerdicts(captor.capture(), any(), any(), anyBoolean());
        List<FinalizedPieceVerdict> applied = captor.getValue();
        assertEquals(2, applied.size());
        assertEquals("PASS", applied.get(0).verdict());
        assertEquals(piece1, applied.get(0).pieceId());
        assertEquals("FAIL", applied.get(1).verdict());
        assertEquals(piece2, applied.get(1).pieceId());
    }

    @Test
    void legacySingleModeStillHoldsMixedBatch() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        RmVendorRequestPort rmPort = mock(RmVendorRequestPort.class);
        VendorQcFinalizerPort finalizer = mock(VendorQcFinalizerPort.class);
        when(rmPort.isReturnQcEnabled()).thenReturn(true);
        when(rmPort.isV2Enabled()).thenReturn(false);

        UUID markId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();

        when(jdbc.queryForList(contains("FROM vendor_marks"), any(SqlParameterSource.class)))
                .thenReturn(List.of(Map.ofEntries(
                        Map.entry("id", markId),
                        Map.entry("sc_id", scId),
                        Map.entry("request_id", requestId),
                        Map.entry("quantity", 2),
                        Map.entry("cancelled_quantity", 0),
                        Map.entry("status", "RETURNED"),
                        Map.entry("verification_mode", "SINGLE"),
                        Map.entry("dc_number", "DC-200"),
                        Map.entry("rm_returned_qty_seen", 2),
                        Map.entry("rm_qc_pending_qty", 0),
                        Map.entry("rm_qc_passed_qty", 1),
                        Map.entry("rm_qc_rejected_qty", 1),
                        Map.entry("settled_prod_passed_qty", 0),
                        Map.entry("settled_prod_rejected_qty", 0),
                        Map.entry("settled_rm_passed_qty", 0),
                        Map.entry("settled_rm_rejected_qty", 0))));

        when(jdbc.queryForList(contains("FROM vendor_return_trip_pieces tp"), any(SqlParameterSource.class)))
                .thenReturn(List.of(
                        Map.of(
                                "piece_operation_id", UUID.randomUUID(),
                                "piece_id", UUID.randomUUID(),
                                "sc_id", scId,
                                "sc_product_id", UUID.randomUUID(),
                                "snapshot_step_id", UUID.randomUUID(),
                                "serial_number", "S-001",
                                "op_status", "QC_PENDING",
                                "piece_status", "IN_PRODUCTION",
                                "trip_id", UUID.randomUUID()),
                        Map.of(
                                "piece_operation_id", UUID.randomUUID(),
                                "piece_id", UUID.randomUUID(),
                                "sc_id", scId,
                                "sc_product_id", UUID.randomUUID(),
                                "snapshot_step_id", UUID.randomUUID(),
                                "serial_number", "S-002",
                                "op_status", "QC_PENDING",
                                "piece_status", "IN_PRODUCTION",
                                "trip_id", UUID.randomUUID())));

        VendorDcRequestRemoteResponse remote = new VendorDcRequestRemoteResponse(
                requestId, "RETURNED", "SINGLE", "v-1", "Vendor A", "rm-sc-2", "SC-200", "PO-200",
                "Prod A", "OP10", java.math.BigDecimal.valueOf(2), null,
                "dc-id", "DC-200", "dc-item-id", "RETURNED", null, null, null,
                java.math.BigDecimal.valueOf(2), java.math.BigDecimal.ZERO,
                java.math.BigDecimal.ONE, java.math.BigDecimal.ONE, java.math.BigDecimal.valueOf(2));

        VendorReturnQcService service = createService(jdbc, rmPort, finalizer);
        service.processPolledReturnAndDualMatch(markId, remote);

        verify(finalizer, never()).finalizeApprovedPieceVerdicts(any(), any(), any(), anyBoolean());
        verify(jdbc).update(contains("return_anomaly = :msg"), any(SqlParameterSource.class));
    }
}
