package com.velan.production.order.internal.application;

import com.velan.production.order.api.PieceDetailResponse;
import com.velan.production.order.api.PieceSummaryResponse;
import com.velan.production.order.api.SizeCardPiecesSummaryResponse;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.persistence.PageQuery;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PieceReadServiceTests {

    @Test
    void listReturns404WhenProductNotOnSizeCardAndEmptyPageWhenDraft() {
        OrderRepository repository = mock(OrderRepository.class);
        PieceReadService service = new PieceReadService(repository);

        UUID scId = UUID.randomUUID();
        UUID scProdId = UUID.randomUUID();

        when(repository.checkProductAndCountPieces(scId, scProdId, null, null))
                .thenReturn(new OrderRepository.PieceListCheck(false, 0L));
        assertThrows(NotFoundException.class,
                () -> service.listProductPieces(scId, scProdId, null, null, null, null));

        when(repository.checkProductAndCountPieces(scId, scProdId, null, null))
                .thenReturn(new OrderRepository.PieceListCheck(true, 0L));
        PageQuery.PageResult<PieceSummaryResponse> empty =
                service.listProductPieces(scId, scProdId, null, null, null, null);
        assertTrue(empty.items().isEmpty());
        assertEquals(0L, empty.totalElements());
        assertEquals(50, empty.size());
        verify(repository, never()).findProductPiecesPage(any(), any(), any(), any(), anyInt(), anyInt());
    }

    @Test
    void detailAndSummaryThrow404WhenMissingAndMapWhenPresent() {
        OrderRepository repository = mock(OrderRepository.class);
        PieceReadService service = new PieceReadService(repository);

        UUID pieceId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID scProdId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-07T04:00:00Z");

        when(repository.findPieceHeader(pieceId)).thenReturn(Optional.empty());
        assertThrows(NotFoundException.class, () -> service.getPieceDetail(pieceId));

        when(repository.findPieceHeader(pieceId)).thenReturn(Optional.of(new OrderRepository.PieceHeaderRow(
                pieceId, 1, "SC-1/Body/001", "AWAITING_MATERIAL", false, 0L,
                scId, "SC-1", scProdId, "Body", now, now)));
        when(repository.findPieceOperationsDetail(pieceId)).thenReturn(List.of(
                new PieceDetailResponse.PieceOperationDetail(
                        UUID.randomUUID(), 3, "OPERATION", "OP1", "Facing",
                        "IN_HOUSE", false, false, "SUPERSEDED", 1, null, null, null, null, 0L),
                new PieceDetailResponse.PieceOperationDetail(
                        UUID.randomUUID(), 3, "OPERATION", "OP1", "Facing",
                        "IN_HOUSE", false, true, "BYPASSED", 2, null, null, null, null, 1L)));
        PieceDetailResponse detail = service.getPieceDetail(pieceId);
        assertEquals("SC-1/Body/001", detail.serialNumber());
        assertEquals(2, detail.operations().size());
        assertEquals("IN_HOUSE", detail.operations().get(0).operationKind());
        assertEquals("SUPERSEDED", detail.operations().get(0).status());
        assertEquals(1, detail.operations().get(0).attemptNo());
        assertEquals("BYPASSED", detail.operations().get(1).status());
        assertEquals(2, detail.operations().get(1).attemptNo());
        assertEquals(true, detail.operations().get(1).pieceScoped());

        when(repository.findSummaryProductsForSizeCard(scId)).thenReturn(Optional.empty());
        assertThrows(NotFoundException.class, () -> service.getSizeCardPiecesSummary(scId));

        when(repository.findSummaryProductsForSizeCard(scId)).thenReturn(Optional.of(List.of(
                new OrderRepository.SummaryProductRow(scProdId, "Body", 5))));
        when(repository.countPiecesByProductAndStatus(scId)).thenReturn(List.of(
                new OrderRepository.GroupedStatusCountRow(scProdId, "AWAITING_MATERIAL", 5)));
        when(repository.countOperationsByProductAndStatus(scId)).thenReturn(List.of(
                new OrderRepository.GroupedStatusCountRow(scProdId, "PENDING", 10)));

        SizeCardPiecesSummaryResponse summary = service.getSizeCardPiecesSummary(scId);
        assertEquals(1, summary.products().size());
        assertEquals(5, summary.products().getFirst().piecesByStatus().get("AWAITING_MATERIAL"));
        assertEquals(10, summary.products().getFirst().operationsByStatus().get("PENDING"));
    }
}
