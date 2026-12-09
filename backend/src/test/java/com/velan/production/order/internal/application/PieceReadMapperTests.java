package com.velan.production.order.internal.application;

import com.velan.production.order.api.PieceSummaryResponse;
import com.velan.production.order.api.SizeCardPiecesSummaryResponse;
import com.velan.production.shared.error.ValidationException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PieceReadMapperTests {

    @Test
    void normalizesPagingWithDefault50AndMax200() {
        PieceReadMapper.PagingParams def = PieceReadMapper.normalizePaging(null, null);
        assertEquals(0, def.page());
        assertEquals(50, def.size());

        PieceReadMapper.PagingParams max = PieceReadMapper.normalizePaging(2, 200);
        assertEquals(2, max.page());
        assertEquals(200, max.size());

        assertThrows(ValidationException.class, () -> PieceReadMapper.normalizePaging(-1, 50));
        assertThrows(ValidationException.class, () -> PieceReadMapper.normalizePaging(0, 201));
    }

    @Test
    void validatesPieceStatusAndSerialNoFilters() {
        assertNull(PieceReadMapper.normalizeStatusFilter(null));
        assertNull(PieceReadMapper.normalizeStatusFilter("   "));
        assertEquals("AWAITING_MATERIAL", PieceReadMapper.normalizeStatusFilter(" awaiting_material "));
        assertThrows(ValidationException.class, () -> PieceReadMapper.normalizeStatusFilter("NOT_A_STATUS"));

        assertNull(PieceReadMapper.normalizeSerialNoFilter(null));
        assertEquals(1, PieceReadMapper.normalizeSerialNoFilter(1));
        assertThrows(ValidationException.class, () -> PieceReadMapper.normalizeSerialNoFilter(0));
    }

    @Test
    void selectsCurrentOperationSkippingTerminalDoneStatuses() {
        UUID pieceId = UUID.randomUUID();
        OrderRepository.PieceListRow row = new OrderRepository.PieceListRow(
                pieceId, 1, "SC-1/Body/001", "IN_PRODUCTION", false);

        List<OrderRepository.PieceOperationSummaryRow> ops = List.of(
                new OrderRepository.PieceOperationSummaryRow(pieceId, 3, "OP1", "Facing", "PASSED"),
                new OrderRepository.PieceOperationSummaryRow(pieceId, 4, "OP2", "Turning", "CONCESSION_ACCEPTED"),
                new OrderRepository.PieceOperationSummaryRow(pieceId, 5, "OP3", "Drilling", "BYPASSED"),
                new OrderRepository.PieceOperationSummaryRow(pieceId, 6, "OP4", "Grinding", "READY"),
                new OrderRepository.PieceOperationSummaryRow(pieceId, 7, "OP5", "QC", "PENDING"));

        PieceSummaryResponse summary = PieceReadMapper.toPieceSummary(row, ops);
        assertEquals(3, summary.completedOperations());
        assertEquals(5, summary.totalOperations());
        assertNotNull(summary.currentOperation());
        assertEquals(6, summary.currentOperation().stepOrder());
        assertEquals("OP4", summary.currentOperation().operationCode());
        assertEquals("READY", summary.currentOperation().status());

        List<OrderRepository.PieceOperationSummaryRow> allDone = List.of(
                new OrderRepository.PieceOperationSummaryRow(pieceId, 3, "OP1", "Facing", "PASSED"),
                new OrderRepository.PieceOperationSummaryRow(pieceId, 4, "OP2", "Turning", "CANCELLED"));
        PieceSummaryResponse doneSummary = PieceReadMapper.toPieceSummary(row, allDone);
        assertEquals(1, doneSummary.completedOperations());
        assertEquals(2, doneSummary.totalOperations());
        assertNull(doneSummary.currentOperation());
    }

    @Test
    void populatesAllStatusesWithZeroDefaultsInProductSummary() {
        UUID scProdId = UUID.randomUUID();
        OrderRepository.SummaryProductRow prod = new OrderRepository.SummaryProductRow(scProdId, "Flange", 10);
        SizeCardPiecesSummaryResponse.ProductPiecesSummary summary = PieceReadMapper.toProductSummary(
                prod,
                Map.of("AWAITING_MATERIAL", 10),
                Map.of("PENDING", 30));

        assertEquals(11, summary.piecesByStatus().size());
        assertEquals(10, summary.piecesByStatus().get("AWAITING_MATERIAL"));
        assertEquals(0, summary.piecesByStatus().get("COMPLETED"));
        assertEquals(0, summary.piecesByStatus().get("REJECTED"));
        assertEquals(0, summary.piecesByStatus().get("AWAITING_REPLACEMENT_RELEASE"));
        assertEquals(10, summary.operationsByStatus().size());
        assertEquals(30, summary.operationsByStatus().get("PENDING"));
        assertEquals(0, summary.operationsByStatus().get("PASSED"));
    }
}
