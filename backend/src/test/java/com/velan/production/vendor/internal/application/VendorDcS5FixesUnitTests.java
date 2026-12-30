package com.velan.production.vendor.internal.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.velan.production.integration.api.RmVendorRequestDtos.RemoteCallResult;
import com.velan.production.integration.api.RmVendorRequestDtos.VendorQcVerdictPayload;
import com.velan.production.integration.api.RmVendorRequestPort;
import com.velan.production.quality.api.VendorQcFinalizerPort;
import com.velan.production.quality.api.VendorQcFinalizerPort.FinalizedPieceVerdict;
import com.velan.production.vendor.internal.application.VendorReportService.PendingWithVendorRow;
import com.velan.production.vendor.internal.application.VendorReportService.PieceHistoryRow;
import com.velan.production.vendor.internal.application.VendorReportService.VendorRejectionRow;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import tools.jackson.databind.json.JsonMapper;

class VendorDcS5FixesUnitTests {

    @Test
    void secondCumulativeAdminClosure_6Then10_passesOnlyFourNewUndecidedPieces() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        RmVendorRequestPort rmPort = mock(RmVendorRequestPort.class);
        VendorQcFinalizerPort finalizer = mock(VendorQcFinalizerPort.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenAnswer(inv -> new SimpleTransactionStatus());
        when(rmPort.isEnabled()).thenReturn(true);
        when(rmPort.isV2Enabled()).thenReturn(true);

        List<String> queries = new ArrayList<>();
        List<SqlParameterSource> updateParams = new ArrayList<>();
        List<String> updateSqls = new ArrayList<>();
        when(jdbc.update(anyString(), any(SqlParameterSource.class))).thenAnswer(inv -> {
            updateSqls.add(inv.getArgument(0, String.class));
            updateParams.add(inv.getArgument(1, SqlParameterSource.class));
            return 1;
        });

        UUID markId = UUID.randomUUID();
        UUID reqId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID prodId = UUID.randomUUID();
        UUID stepId = UUID.randomUUID();
        UUID tripId = UUID.randomUUID();

        List<UUID> newFourPoIds = List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class))).thenAnswer(inv -> {
            String sql = inv.getArgument(0, String.class);
            SqlParameterSource params = inv.getArgument(1, SqlParameterSource.class);
            queries.add(sql);
            assertEquals(4, params.getValue("delta"));
            List<Map<String, Object>> rows = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                rows.add(Map.of(
                        "piece_operation_id", newFourPoIds.get(i),
                        "piece_id", UUID.randomUUID(),
                        "sc_id", scId,
                        "sc_product_id", prodId,
                        "snapshot_step_id", stepId,
                        "serial_number", "S-" + (7 + i),
                        "op_status", "QC_PENDING",
                        "piece_status", "IN_PRODUCTION",
                        "trip_id", tripId));
            }
            return rows;
        });

        VendorReturnQcService svc = new VendorReturnQcService(
                jdbc, providerOf(rmPort), providerOf(finalizer), JsonMapper.builder().build(), providerOf(txManager));

        int passed = svc.applyProductionAdminClosureForLine(
                markId, reqId, scId, "dc-item-6-10", "SDC/610",
                10, 6, "Second admin closure");

        assertEquals(4, passed);
        assertTrue(queries.getFirst().contains("po.status = 'QC_PENDING'"));
        assertTrue(queries.getFirst().contains("NOT EXISTS"));
        assertTrue(queries.getFirst().contains("LIMIT :delta"));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<FinalizedPieceVerdict>> finCap = ArgumentCaptor.forClass(List.class);
        verify(finalizer).finalizeApprovedPieceVerdicts(finCap.capture(), any(), any(), eq(false));
        assertEquals(newFourPoIds, finCap.getValue().stream().map(v -> v.pieceOperationId()).toList());

        ArgumentCaptor<VendorQcVerdictPayload> payloadCap = ArgumentCaptor.forClass(VendorQcVerdictPayload.class);
        verify(rmPort).enqueueQcVerdict(payloadCap.capture(), eq(scId), eq(markId));
        assertEquals(4, payloadCap.getValue().quantity());
        assertEquals("PASS", payloadCap.getValue().action());
        assertEquals("dc-item-6-10", payloadCap.getValue().dcItemId());

        int lineIdx = updateSqls.indexOf(updateSqls.stream()
                .filter(s -> s.contains("UPDATE vendor_request_dc_lines")).findFirst().orElseThrow());
        assertEquals(10, updateParams.get(lineIdx).getValue("targetQty"));
        assertEquals(4, updateParams.get(lineIdx).getValue("pp"));
    }

    @Test
    void vendorQuantitySupport_rejectsFractionsAndNegatives_neverRounds() {
        assertEquals(6, VendorQuantitySupport.requireNonNegativeWholeInt(new BigDecimal("6.00"), "qty"));
        assertEquals(0, VendorQuantitySupport.requireNonNegativeWholeInt(BigDecimal.ZERO, "qty"));
        assertThrows(IllegalArgumentException.class,
                () -> VendorQuantitySupport.requireNonNegativeWholeInt(new BigDecimal("2.5"), "qty"));
        assertThrows(IllegalArgumentException.class,
                () -> VendorQuantitySupport.requireNonNegativeWholeInt(new BigDecimal("1.001"), "qty"));
        assertThrows(IllegalArgumentException.class,
                () -> VendorQuantitySupport.requireNonNegativeWholeInt(new BigDecimal("-1"), "qty"));
    }

    @Test
    void noSilentHalfUpRounding_remainsInVendorRequestOrReturnQcServices() throws Exception {
        String reqSrc = Files.readString(Path.of(
                "src/main/java/com/velan/production/vendor/internal/application/VendorRequestService.java"));
        String retSrc = Files.readString(Path.of(
                "src/main/java/com/velan/production/vendor/internal/application/VendorReturnQcService.java"));
        assertFalse(reqSrc.contains("HALF_UP"));
        assertFalse(retSrc.contains("HALF_UP"));
    }

    @Test
    void pollStatusOnce_surfacesNotFoundRequestAsVisiblePollError_andBoundsBatch() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        RmVendorRequestPort rmPort = mock(RmVendorRequestPort.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenAnswer(inv -> new SimpleTransactionStatus());
        when(rmPort.isEnabled()).thenReturn(true);
        when(rmPort.isV2Enabled()).thenReturn(true);

        UUID markId = UUID.randomUUID();
        UUID reqId = UUID.randomUUID();
        List<SqlParameterSource> queryParams = new ArrayList<>();
        when(jdbc.query(anyString(), any(SqlParameterSource.class), ArgumentMatchers.<RowMapper<Object>>any()))
                .thenAnswer(inv -> {
                    queryParams.add(inv.getArgument(1, SqlParameterSource.class));
                    RowMapper<Object> rm = inv.getArgument(2);
                    ResultSet rs = mock(ResultSet.class);
                    when(rs.getObject("id", UUID.class)).thenReturn(markId);
                    when(rs.getObject("request_id", UUID.class)).thenReturn(reqId);
                    when(rs.getString("status")).thenReturn("WAITING_FOR_DC");
                    when(rs.getString("send_status")).thenReturn("SENT");
                    when(rs.getString("last_poll_error")).thenReturn(null);
                    return List.of(rm.mapRow(rs, 0));
                });

        when(rmPort.getRequest(reqId)).thenReturn(RemoteCallResult.notFoundRequest(404, "missing"));

        List<SqlParameterSource> updateParams = new ArrayList<>();
        List<String> updateSqls = new ArrayList<>();
        when(jdbc.update(anyString(), any(SqlParameterSource.class))).thenAnswer(inv -> {
            updateSqls.add(inv.getArgument(0, String.class));
            updateParams.add(inv.getArgument(1, SqlParameterSource.class));
            return 1;
        });

        VendorRequestService svc = new VendorRequestService(
                jdbc, providerOf(rmPort), emptyProvider(), JsonMapper.builder().build(),
                providerOf(txManager), emptyProvider());
        svc.setPollBatchSize(25);
        svc.pollStatusOnce();

        assertEquals(25, queryParams.getFirst().getValue("batchSize"));
        assertTrue(updateSqls.stream().anyMatch(s -> s.contains("SET last_poll_error = :err")));
        assertTrue(String.valueOf(updateParams.getFirst().getValue("err")).contains("404"));
    }

    @Test
    void schedulerUsesDedicatedVendorDispatchInterval_andDeadCodeRemoved() throws Exception {
        String schedSrc = Files.readString(Path.of(
                "src/main/java/com/velan/production/vendor/internal/infrastructure/VendorRequestScheduler.java"));
        assertTrue(schedSrc.contains("app.integration.rm.vendor-request-dispatch-interval"));
        assertFalse(schedSrc.contains("app.integration.ecr.poll-interval"));

        String routeSrc = Files.readString(Path.of(
                "src/main/java/com/velan/production/execution/internal/application/PieceOperationRouteService.java"));
        assertFalse(routeSrc.contains("VENDOR_SENT"));

        String wqSrc = Files.readString(Path.of(
                "src/main/java/com/velan/production/execution/internal/application/WaitingQueueService.java"));
        assertFalse(wqSrc.contains("listWaitingQueue(UUID sectionId, UUID operationId, UUID productId)"));
    }

    @Test
    void vendorReportService_buildsValidExcelWorkbooksForAllThreeReports() throws Exception {
        VendorReportService reportService = new VendorReportService(mock(NamedParameterJdbcTemplate.class));

        byte[] pieceBytes = reportService.buildPieceHistoryWorkbook(List.of(new PieceHistoryRow(
                "S-1", "SC-1", "PO-1", "Valve", "Grinding", "Vendor A", "SDC/1", "item-1",
                "PRODUCTION", "PASS", "PASS", "", "2026-12-30T06:00:00Z", 0, "",
                "COMPLETED", "IN_PRODUCTION", "OK")));
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(pieceBytes))) {
            assertEquals("Piece History", wb.getSheetAt(0).getSheetName());
            assertEquals("S-1", wb.getSheetAt(0).getRow(1).getCell(0).getStringCellValue());
        }

        byte[] rejBytes = reportService.buildVendorRejectionWorkbook(List.of(new VendorRejectionRow(
                UUID.randomUUID(), "Vendor A", "Grinding", 10, 10, 8, 2,
                new BigDecimal("20.00"), 2, 1)));
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(rejBytes))) {
            assertEquals("Vendor Rejections", wb.getSheetAt(0).getSheetName());
            assertEquals(20.0, wb.getSheetAt(0).getRow(1).getCell(6).getNumericCellValue());
        }

        byte[] pendBytes = reportService.buildPendingWithVendorWorkbook(List.of(new PendingWithVendorRow(
                UUID.randomUUID(), "SC-1", "PO-1", "Valve", "Grinding", "Vendor A", "SDC/1",
                "2026-12-20T00:00:00Z", 10L, 6, 1, 5, 0, 1, "AT_VENDOR")));
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(pendBytes))) {
            assertEquals("Pending With Vendor", wb.getSheetAt(0).getSheetName());
            assertEquals(10.0, wb.getSheetAt(0).getRow(1).getCell(7).getNumericCellValue());
        }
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
