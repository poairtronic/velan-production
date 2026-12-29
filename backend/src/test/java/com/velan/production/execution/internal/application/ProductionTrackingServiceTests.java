package com.velan.production.execution.internal.application;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ProductionTrackingServiceTests {

    @Mock
    private NamedParameterJdbcTemplate jdbc;

    @Test
    void filterNormalizedDefaultsTo14DaysAndSwapsInvertedRange() {
        var def = new ProductionTrackingService.TrackingFilter(null, null, null, null, null, null, null).normalized();
        LocalDate today = LocalDate.now(ProductionTrackingService.IST_ZONE);
        assertEquals(today, def.toDate());
        assertEquals(today.minusDays(13), def.fromDate());

        LocalDate d1 = LocalDate.of(2026, 12, 20);
        LocalDate d2 = LocalDate.of(2026, 12, 10);
        var swapped = new ProductionTrackingService.TrackingFilter(d1, d2, null, null, null, null, null).normalized();
        assertEquals(d2, swapped.fromDate());
        assertEquals(d1, swapped.toDate());
    }

    @Test
    @SuppressWarnings("unchecked")
    void overviewCombinesAllFourStagesSafely() {
        var service = new ProductionTrackingService(jdbc);
        when(jdbc.queryForObject(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(new ProductionTrackingService.StageTotals(10, 12, 7, 8, 3, 4))
                .thenReturn(new ProductionTrackingService.CountPair(5, 6))
                .thenReturn(new ProductionTrackingService.VendorTotals(14, 3, 2, 4))
                .thenReturn(new ProductionTrackingService.CountPair(2, 2));
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of(new ProductionTrackingService.OperationBreakdownRow(
                        UUID.randomUUID(), "Turning", 10, 12, 8, 4, 5, 6, 14, 6)));

        var ov = service.getOverview(new ProductionTrackingService.TrackingFilter(
                LocalDate.of(2026, 12, 15), LocalDate.of(2026, 12, 29), null, null, null, null, null));

        assertEquals(10, ov.operatorTotals().assignedPieces());
        assertEquals(8, ov.operatorTotals().completedOps());
        assertEquals(4, ov.operatorTotals().leftOverOps());
        assertEquals(5, ov.waitingHall().pieces());
        assertEquals(14, ov.vendorTotals().dispatchedUnreturnedQty());
        assertEquals(3, ov.vendorTotals().waitingForDcQty());
        assertEquals(4, ov.vendorTotals().rmQcPendingQty());
        assertEquals(2, ov.vendorQcPieceOps().ops());
        assertTrue(ov.operationBreakdown().getFirst().operationName().equals("Turning"));
    }
}
