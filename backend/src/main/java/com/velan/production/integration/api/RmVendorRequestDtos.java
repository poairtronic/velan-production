package com.velan.production.integration.api;

import java.math.BigDecimal;
import java.util.UUID;

public final class RmVendorRequestDtos {

    private RmVendorRequestDtos() {
    }

    public record CreateVendorDcRequestPayload(
            UUID requestId,
            String vendorId,
            String rmScId,
            String scNumber,
            String poNumber,
            String productName,
            String operationName,
            BigDecimal quantity,
            String verificationMode,
            String notes) {
    }

    public record VendorDcRequestRemoteResponse(
            UUID requestId,
            String status,
            String verificationMode,
            String vendorId,
            String vendorName,
            String rmScId,
            String scNumber,
            String poNumber,
            String productName,
            String operationName,
            BigDecimal quantity,
            String notes,
            String dcId,
            String dcNumber,
            String dcItemId,
            String dcStatus,
            String createdAt,
            String dcRaisedAt,
            String cancelledAt,
            BigDecimal totalReturnedQty,
            BigDecimal qcPendingQty,
            BigDecimal qcPassedQty,
            BigDecimal qcRejectedQty,
            BigDecimal actualReceivedQty) {

        public VendorDcRequestRemoteResponse(
                UUID requestId,
                String status,
                String verificationMode,
                String vendorId,
                String vendorName,
                String rmScId,
                String scNumber,
                String poNumber,
                String productName,
                String operationName,
                BigDecimal quantity,
                String notes,
                String dcId,
                String dcNumber,
                String dcItemId,
                String dcStatus,
                String createdAt,
                String dcRaisedAt,
                String cancelledAt) {
            this(requestId, status, verificationMode, vendorId, vendorName, rmScId, scNumber, poNumber,
                    productName, operationName, quantity, notes, dcId, dcNumber, dcItemId, dcStatus,
                    createdAt, dcRaisedAt, cancelledAt, null, null, null, null, null);
        }
    }

    public record VendorQcVerdictPayload(
            UUID verdictId,
            UUID requestId,
            int passedQty,
            int rejectedQty,
            String remarks) {
    }

    public record VendorQcVerdictRemoteResponse(
            UUID verdictId,
            UUID requestId,
            BigDecimal qcPassedQty,
            BigDecimal qcRejectedQty,
            BigDecimal qcPendingQty,
            String dcStatus) {
    }

    public enum RemoteCallOutcome {
        OK,
        NOT_FOUND_REQUEST,
        FEATURE_DISABLED,
        CONFLICT,
        FAILED
    }

    public record RemoteCallResult<T>(
            RemoteCallOutcome outcome,
            Integer httpStatus,
            String errorCode,
            String message,
            T data) {

        public boolean isOk() {
            return outcome == RemoteCallOutcome.OK;
        }

        public static <T> RemoteCallResult<T> ok(T data, Integer httpStatus) {
            return new RemoteCallResult<>(RemoteCallOutcome.OK, httpStatus, null, null, data);
        }

        public static <T> RemoteCallResult<T> notFoundRequest(Integer httpStatus, String message) {
            return new RemoteCallResult<>(RemoteCallOutcome.NOT_FOUND_REQUEST, httpStatus, "REQUEST_NOT_FOUND", message, null);
        }

        public static <T> RemoteCallResult<T> featureDisabled(Integer httpStatus, String message) {
            return new RemoteCallResult<>(RemoteCallOutcome.FEATURE_DISABLED, httpStatus, "FEATURE_DISABLED", message, null);
        }

        public static <T> RemoteCallResult<T> conflict(Integer httpStatus, String errorCode, String message) {
            return new RemoteCallResult<>(RemoteCallOutcome.CONFLICT, httpStatus, errorCode, message, null);
        }

        public static <T> RemoteCallResult<T> failed(Integer httpStatus, String errorCode, String message) {
            return new RemoteCallResult<>(RemoteCallOutcome.FAILED, httpStatus, errorCode, message, null);
        }
    }
}
