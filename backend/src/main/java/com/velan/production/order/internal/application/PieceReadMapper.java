package com.velan.production.order.internal.application;

import com.velan.production.order.api.PieceSummaryResponse;
import com.velan.production.order.api.SizeCardPiecesSummaryResponse;
import com.velan.production.shared.error.ValidationException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Pure mapping, status validation, and paging helpers for Phase 19.5 piece read endpoints.
 */
public final class PieceReadMapper {

    public static final int DEFAULT_PAGE_SIZE = 50;
    public static final int MAX_PAGE_SIZE = 200;

    public static final List<String> ALL_PIECE_STATUSES = List.of(
            "CREATED",
            "AWAITING_MATERIAL",
            "IN_PRODUCTION",
            "ON_HOLD_QC_FAILED",
            "IN_PRODUCTION_REWORK",
            "IN_PRODUCTION_EXTRA_PROCESS",
            "AWAITING_REPLACEMENT_RELEASE",
            "COMPLETED",
            "SCRAPPED",
            "REJECTED",
            "CANCELLED");

    public static final List<String> ALL_OPERATION_STATUSES = List.of(
            "PENDING",
            "WAITING",
            "READY",
            "OPENED",
            "QC_PENDING",
            "QC_IN_PROGRESS",
            "PASSED",
            "FAILED",
            "CONCESSION_ACCEPTED",
            "BYPASSED",
            "RESOLVED_BY_EXTRA",
            "RESOLVED_BY_RETURN",
            "CANCELLED");

    private static final Set<String> VALID_PIECE_STATUSES = Set.copyOf(ALL_PIECE_STATUSES);

    private static final Set<String> TERMINAL_OR_DONE_OP_STATUSES = Set.of(
            "PASSED",
            "CONCESSION_ACCEPTED",
            "BYPASSED",
            "RESOLVED_BY_EXTRA",
            "RESOLVED_BY_RETURN",
            "CANCELLED");

    private static final Set<String> COMPLETED_OP_STATUSES = Set.of(
            "PASSED",
            "CONCESSION_ACCEPTED",
            "BYPASSED",
            "RESOLVED_BY_EXTRA",
            "RESOLVED_BY_RETURN");

    private PieceReadMapper() {
    }

    public record PagingParams(int page, int size) {
    }

    public static PagingParams normalizePaging(Integer page, Integer size) {
        int p = page == null ? 0 : page;
        int s = size == null ? DEFAULT_PAGE_SIZE : size;
        if (p < 0) {
            throw new ValidationException("page must be >= 0");
        }
        if (s <= 0) {
            s = DEFAULT_PAGE_SIZE;
        }
        if (s > MAX_PAGE_SIZE) {
            throw new ValidationException("size must be <= " + MAX_PAGE_SIZE);
        }
        return new PagingParams(p, s);
    }

    public static String normalizeStatusFilter(String status) {
        if (status == null || status.isBlank()) {
            return null;
        }
        String normalized = status.trim().toUpperCase(Locale.ROOT);
        if (!VALID_PIECE_STATUSES.contains(normalized)) {
            throw new ValidationException("Invalid piece status filter: " + status.trim());
        }
        return normalized;
    }

    public static Integer normalizeSerialNoFilter(Integer serialNo) {
        if (serialNo == null) {
            return null;
        }
        if (serialNo < 1) {
            throw new ValidationException("serialNo filter must be >= 1");
        }
        return serialNo;
    }

    public static PieceSummaryResponse toPieceSummary(
            OrderRepository.PieceListRow piece,
            List<OrderRepository.PieceOperationSummaryRow> operations) {
        int completed = 0;
        PieceSummaryResponse.CurrentOperationSummary current = null;
        for (OrderRepository.PieceOperationSummaryRow op : operations) {
            if (COMPLETED_OP_STATUSES.contains(op.status())) {
                completed++;
            }
            if (current == null && !TERMINAL_OR_DONE_OP_STATUSES.contains(op.status())) {
                current = new PieceSummaryResponse.CurrentOperationSummary(
                        op.stepOrder(),
                        op.operationCode(),
                        op.operationName(),
                        op.status());
            }
        }
        return new PieceSummaryResponse(
                piece.pieceId(),
                piece.serialNo(),
                piece.serialNumber(),
                piece.status(),
                piece.isReplacement(),
                completed,
                operations.size(),
                current);
    }

    public static SizeCardPiecesSummaryResponse.ProductPiecesSummary toProductSummary(
            OrderRepository.SummaryProductRow product,
            Map<String, Integer> pieceCounts,
            Map<String, Integer> opCounts) {
        Map<String, Integer> fullPieces = new LinkedHashMap<>();
        for (String st : ALL_PIECE_STATUSES) {
            fullPieces.put(st, pieceCounts == null ? 0 : pieceCounts.getOrDefault(st, 0));
        }
        Map<String, Integer> fullOps = new LinkedHashMap<>();
        for (String st : ALL_OPERATION_STATUSES) {
            fullOps.put(st, opCounts == null ? 0 : opCounts.getOrDefault(st, 0));
        }
        return new SizeCardPiecesSummaryResponse.ProductPiecesSummary(
                product.scProductId(),
                product.productName(),
                product.quantity(),
                fullPieces,
                fullOps);
    }
}
