package com.velan.production.execution.internal.application;

import com.velan.production.execution.internal.application.CompletionReadRepository.PieceWorklistRow;
import com.velan.production.execution.internal.application.CompletionReadRepository.ProductBreakdownRow;
import com.velan.production.execution.internal.application.CompletionReadRepository.ScOverviewRow;
import com.velan.production.execution.internal.application.CompletionReadRepository.SetWorklistRow;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Phase 36.6 Read-only Completion APIs & Worklists.
 * Never mutates business state or triggers lifecycle transitions.
 */
@Service
public class CompletionReadService {

    private static final Set<String> INELIGIBLE_STATUSES = Set.of(
            "SCRAPPED", "REJECTED", "CANCELLED", "AWAITING_REPLACEMENT_RELEASE");

    private final CompletionReadRepository repository;

    public CompletionReadService(CompletionReadRepository repository) {
        this.repository = repository;
    }

    @Transactional(readOnly = true)
    public Optional<ScOverviewResponse> getScOverview(UUID scId) {
        return repository.findScOverview(scId).map(overview -> {
            var products = repository.findProductBreakdown(scId);
            return new ScOverviewResponse(overview, products);
        });
    }

    @Transactional(readOnly = true)
    public List<SetWorklistRow> getSetWorklist(UUID scId, Boolean completeOnly, int page, int size) {
        int safeSize = Math.max(1, Math.min(size, 200));
        int offset = Math.max(0, page) * safeSize;
        return repository.findSetWorklist(scId, completeOnly, safeSize, offset);
    }

    @Transactional(readOnly = true)
    public List<PieceWorklistItem> getPieceWorklist(
            UUID scId,
            UUID scProductId,
            String status,
            String blockedReasonFilter,
            int page,
            int size) {
        int safeSize = Math.max(1, Math.min(size, 200));
        int offset = Math.max(0, page) * safeSize;
        var rows = repository.findPieceWorklist(scId, scProductId, status, safeSize, offset);
        return rows.stream()
                .map(this::toPieceWorklistItem)
                .filter(item -> blockedReasonFilter == null
                        || blockedReasonFilter.isBlank()
                        || blockedReasonFilter.equalsIgnoreCase(item.blockedReason()))
                .toList();
    }

    private PieceWorklistItem toPieceWorklistItem(PieceWorklistRow row) {
        String blockedReason = deriveBlockedReason(row);
        return new PieceWorklistItem(
                row.pieceId(),
                row.serialNumber(),
                row.scProductId(),
                row.productName(),
                row.status(),
                row.replacement(),
                row.totalRequiredOps(),
                row.acceptedTerminalOps(),
                row.openQcExceptions(),
                row.openVendorTrackers(),
                "COMPLETED".equals(row.status()),
                blockedReason
        );
    }

    private static String deriveBlockedReason(PieceWorklistRow row) {
        if ("COMPLETED".equals(row.status())) {
            return "NONE";
        }
        if (INELIGIBLE_STATUSES.contains(row.status())) {
            return "INELIGIBLE_STATUS";
        }
        if (row.totalRequiredOps() == 0) {
            return "NO_REQUIRED_OPERATIONS";
        }
        if (row.acceptedTerminalOps() < row.totalRequiredOps()) {
            return "PENDING_OPERATIONS";
        }
        if (row.openQcExceptions() > 0) {
            return "OPEN_QC_EXCEPTIONS";
        }
        if (row.openVendorTrackers() > 0) {
            return "OPEN_VENDOR_PROCESSING";
        }
        return "AWAITING_EVALUATION";
    }

    public record ScOverviewResponse(
            ScOverviewRow overview,
            List<ProductBreakdownRow> products
    ) {}

    public record PieceWorklistItem(
            UUID pieceId,
            String serialNumber,
            UUID scProductId,
            String productName,
            String status,
            boolean replacement,
            long totalRequiredOps,
            long acceptedTerminalOps,
            long openQcExceptions,
            long openVendorTrackers,
            boolean productionComplete,
            String blockedReason
    ) {}
}
