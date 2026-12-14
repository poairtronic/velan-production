package com.velan.production.order.internal.application;

import com.velan.production.order.api.PieceDetailResponse;
import com.velan.production.order.api.PieceReadPort;
import com.velan.production.order.api.PieceSummaryResponse;
import com.velan.production.order.api.SizeCardPiecesSummaryResponse;
import com.velan.production.shared.error.MasterDataErrors;
import com.velan.production.shared.persistence.PageQuery;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PieceReadService implements PieceReadPort {

    private final OrderRepository repository;

    public PieceReadService(OrderRepository repository) {
        this.repository = repository;
    }

    @Transactional(readOnly = true)
    public PageQuery.PageResult<PieceSummaryResponse> listProductPieces(
            UUID scId,
            UUID scProductId,
            String status,
            Integer serialNo,
            Integer page,
            Integer size) {
        PieceReadMapper.PagingParams paging = PieceReadMapper.normalizePaging(page, size);
        String statusFilter = PieceReadMapper.normalizeStatusFilter(status);
        Integer serialFilter = PieceReadMapper.normalizeSerialNoFilter(serialNo);

        // Note: checkProductAndCountPieces takes scId, scProductId for EXISTS and again for COUNT
        OrderRepository.PieceListCheck check = repository.checkProductAndCountPieces(
                scId, scProductId, statusFilter, serialFilter);
        if (!check.productExists()) {
            throw MasterDataErrors.notFound("SizeCardProduct", scProductId);
        }

        long total = check.totalElements();
        int totalPages = total == 0 ? 0 : (int) ((total + paging.size() - 1) / paging.size());
        if (total == 0) {
            return new PageQuery.PageResult<>(List.of(), paging.page(), paging.size(), 0L, 0);
        }

        int offset = paging.page() * paging.size();
        List<OrderRepository.PieceListRow> rows = repository.findProductPiecesPage(
                scId, scProductId, statusFilter, serialFilter, paging.size(), offset);
        if (rows.isEmpty()) {
            return new PageQuery.PageResult<>(List.of(), paging.page(), paging.size(), total, totalPages);
        }

        List<UUID> pieceIds = rows.stream().map(r -> r.pieceId()).toList();
        List<OrderRepository.PieceOperationSummaryRow> allOps = repository.findPieceOperationsForPieceIds(pieceIds);
        Map<UUID, List<OrderRepository.PieceOperationSummaryRow>> opsByPiece = new LinkedHashMap<>();
        for (OrderRepository.PieceOperationSummaryRow op : allOps) {
            opsByPiece.computeIfAbsent(op.pieceId(), k -> new ArrayList<>()).add(op);
        }

        List<PieceSummaryResponse> items = new ArrayList<>(rows.size());
        for (OrderRepository.PieceListRow row : rows) {
            items.add(PieceReadMapper.toPieceSummary(
                    row, opsByPiece.getOrDefault(row.pieceId(), List.of())));
        }
        return new PageQuery.PageResult<>(items, paging.page(), paging.size(), total, totalPages);
    }

    @Transactional(readOnly = true)
    public PieceDetailResponse getPieceDetail(UUID pieceId) {
        OrderRepository.PieceHeaderRow header = repository.findPieceHeader(pieceId)
                .orElseThrow(() -> MasterDataErrors.notFound("Piece", pieceId));
        List<PieceDetailResponse.PieceOperationDetail> operations =
                repository.findPieceOperationsDetail(pieceId);
        return new PieceDetailResponse(
                header.pieceId(),
                header.serialNo(),
                header.serialNumber(),
                header.status(),
                header.isReplacement(),
                header.version(),
                header.scId(),
                header.scNumber(),
                header.scProductId(),
                header.productName(),
                header.createdAt(),
                header.updatedAt(),
                operations);
    }

    @Transactional(readOnly = true)
    public SizeCardPiecesSummaryResponse getSizeCardPiecesSummary(UUID scId) {
        List<OrderRepository.SummaryProductRow> products = repository.findSummaryProductsForSizeCard(scId)
                .orElseThrow(() -> MasterDataErrors.notFound("SizeCard", scId));
        if (products.isEmpty()) {
            return new SizeCardPiecesSummaryResponse(scId, List.of());
        }

        Map<UUID, Map<String, Integer>> pieceCounts = new LinkedHashMap<>();
        for (OrderRepository.GroupedStatusCountRow row : repository.countPiecesByProductAndStatus(scId)) {
            pieceCounts.computeIfAbsent(row.scProductId(), k -> new LinkedHashMap<>())
                    .put(row.status(), row.count());
        }

        Map<UUID, Map<String, Integer>> opCounts = new LinkedHashMap<>();
        for (OrderRepository.GroupedStatusCountRow row : repository.countOperationsByProductAndStatus(scId)) {
            opCounts.computeIfAbsent(row.scProductId(), k -> new LinkedHashMap<>())
                    .put(row.status(), row.count());
        }

        List<SizeCardPiecesSummaryResponse.ProductPiecesSummary> summaries = new ArrayList<>(products.size());
        for (OrderRepository.SummaryProductRow product : products) {
            summaries.add(PieceReadMapper.toProductSummary(
                    product,
                    pieceCounts.get(product.scProductId()),
                    opCounts.get(product.scProductId())));
        }
        return new SizeCardPiecesSummaryResponse(scId, summaries);
    }
}
