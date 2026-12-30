package com.velan.production.vendor.api;

import com.velan.production.integration.api.RmDcDto;
import com.velan.production.integration.api.RmVendorDto;
import java.util.List;

public final class RmReadDtos {

    private RmReadDtos() {
    }

    public record RmVendorsResponse(
            boolean available,
            String state,
            String message,
            int totalCount,
            List<RmVendorDto> items) {

        public RmVendorsResponse {
            items = items == null ? List.of() : List.copyOf(items);
        }
    }

    public record RmDcsResponse(
            boolean available,
            String state,
            String message,
            int totalCount,
            List<RmDcDto> items) {

        public RmDcsResponse {
            items = items == null ? List.of() : List.copyOf(items);
        }
    }

    public record MatchingRequestCandidate(
            java.util.UUID markId,
            java.util.UUID requestId,
            String operationName,
            String vendorName,
            int pendingQty) {
    }

    public record EnrichedRmDcLine(
            String lineId,
            String dcItemId,
            String requestId,
            String scId,
            String scNumber,
            String productName,
            int qtySent,
            int qtyReceived,
            int actualReceivedQty,
            int qcPassedQty,
            int qcRejectedQty,
            boolean unlinkedProductionProduct,
            List<MatchingRequestCandidate> matchingRequests,
            String setHalf) {

        public EnrichedRmDcLine {
            matchingRequests = matchingRequests == null ? List.of() : List.copyOf(matchingRequests);
        }

        public EnrichedRmDcLine(
                String lineId,
                String dcItemId,
                String requestId,
                String scId,
                String scNumber,
                String productName,
                int qtySent,
                int qtyReceived,
                int actualReceivedQty,
                int qcPassedQty,
                int qcRejectedQty,
                boolean unlinkedProductionProduct,
                List<MatchingRequestCandidate> matchingRequests) {
            this(lineId, dcItemId, requestId, scId, scNumber, productName, qtySent, qtyReceived,
                    actualReceivedQty, qcPassedQty, qcRejectedQty, unlinkedProductionProduct, matchingRequests, null);
        }
    }

    public record EnrichedRmDc(
            String id,
            String dcNumber,
            String type,
            java.time.Instant date,
            String status,
            String vendorId,
            String vendorName,
            String processName,
            List<EnrichedRmDcLine> items) {

        public EnrichedRmDc {
            items = items == null ? List.of() : List.copyOf(items);
        }
    }

    public record EnrichedRmDcsResponse(
            boolean available,
            String state,
            String message,
            int totalCount,
            List<EnrichedRmDc> items) {

        public EnrichedRmDcsResponse {
            items = items == null ? List.of() : List.copyOf(items);
        }
    }
}
