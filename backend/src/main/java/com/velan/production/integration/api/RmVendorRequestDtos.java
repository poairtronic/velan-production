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
            String notes,
            String qcMode,
            String setHalf) {

        public CreateVendorDcRequestPayload(
                UUID requestId,
                String vendorId,
                String rmScId,
                String scNumber,
                String poNumber,
                String productName,
                String operationName,
                BigDecimal quantity,
                String verificationMode,
                String notes,
                String qcMode) {
            this(requestId, vendorId, rmScId, scNumber, poNumber, productName, operationName,
                    quantity, verificationMode, notes, qcMode, null);
        }

        public CreateVendorDcRequestPayload(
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
            this(requestId, vendorId, rmScId, scNumber, poNumber, productName, operationName,
                    quantity, verificationMode, notes, null, null);
        }
    }

    public record RmVerdictRecord(
            BigDecimal passedQty,
            BigDecimal rejectedQty,
            String remarks,
            String recordedAt) {
    }

    public record RmReworkCycleRemote(
            String reworkRef,
            String parentReworkRef,
            String rmReworkItemId,
            String status,
            BigDecimal quantity,
            String reworkDcId,
            String reworkDcNumber,
            String reworkVendorId,
            String reworkVendorName,
            String dispatchedAt,
            BigDecimal totalReturnedQty,
            BigDecimal qcPendingQty,
            BigDecimal qcPassedQty,
            BigDecimal qcRejectedQty) {
    }

    public record RemoteDcLine(
            String dcId,
            String dcNumber,
            String dcItemId,
            String vendorId,
            String vendorName,
            BigDecimal quantity,
            String dcStatus,
            BigDecimal returnedQty,
            BigDecimal qcPendingQty,
            BigDecimal qcPassedQty,
            BigDecimal qcRejectedQty,
            String setHalf,
            Boolean dcLineClosed,
            BigDecimal actualReceivedQty,
            Boolean adminClosed,
            BigDecimal adminClosedQty,
            String adminClosedAt,
            String adminClosedBy,
            String adminCloseReason) {

        public RemoteDcLine(
                String dcId,
                String dcNumber,
                String dcItemId,
                String vendorId,
                String vendorName,
                BigDecimal quantity,
                String dcStatus,
                BigDecimal returnedQty,
                BigDecimal qcPendingQty,
                BigDecimal qcPassedQty,
                BigDecimal qcRejectedQty,
                String setHalf,
                Boolean dcLineClosed) {
            this(dcId, dcNumber, dcItemId, vendorId, vendorName, quantity, dcStatus,
                    returnedQty, qcPendingQty, qcPassedQty, qcRejectedQty, setHalf, dcLineClosed,
                    null, null, null, null, null, null);
        }

        public RemoteDcLine(
                String dcId,
                String dcNumber,
                String dcItemId,
                String vendorId,
                String vendorName,
                BigDecimal quantity,
                String dcStatus,
                BigDecimal returnedQty,
                BigDecimal qcPendingQty,
                BigDecimal qcPassedQty,
                BigDecimal qcRejectedQty,
                String setHalf) {
            this(dcId, dcNumber, dcItemId, vendorId, vendorName, quantity, dcStatus,
                    returnedQty, qcPendingQty, qcPassedQty, qcRejectedQty, setHalf, null,
                    null, null, null, null, null, null);
        }

        public RemoteDcLine(
                String dcId,
                String dcNumber,
                String dcItemId,
                String vendorId,
                String vendorName,
                BigDecimal quantity,
                String dcStatus,
                BigDecimal returnedQty,
                BigDecimal qcPendingQty,
                BigDecimal qcPassedQty,
                BigDecimal qcRejectedQty) {
            this(dcId, dcNumber, dcItemId, vendorId, vendorName, quantity, dcStatus,
                    returnedQty, qcPendingQty, qcPassedQty, qcRejectedQty, null, null,
                    null, null, null, null, null, null);
        }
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
            BigDecimal actualReceivedQty,
            String qcMode,
            Boolean dcLineClosed,
            RmVerdictRecord rmVerdictRecord,
            java.util.List<RmReworkCycleRemote> reworkCycles,
            BigDecimal pendingQty,
            java.util.List<RemoteDcLine> dcLines) {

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
                String cancelledAt,
                BigDecimal totalReturnedQty,
                BigDecimal qcPendingQty,
                BigDecimal qcPassedQty,
                BigDecimal qcRejectedQty,
                BigDecimal actualReceivedQty,
                String qcMode,
                Boolean dcLineClosed,
                RmVerdictRecord rmVerdictRecord,
                java.util.List<RmReworkCycleRemote> reworkCycles) {
            this(requestId, status, verificationMode, vendorId, vendorName, rmScId, scNumber, poNumber,
                    productName, operationName, quantity, notes, dcId, dcNumber, dcItemId, dcStatus,
                    createdAt, dcRaisedAt, cancelledAt, totalReturnedQty, qcPendingQty, qcPassedQty,
                    qcRejectedQty, actualReceivedQty, qcMode, dcLineClosed, rmVerdictRecord, reworkCycles,
                    null, null);
        }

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
                String cancelledAt,
                BigDecimal totalReturnedQty,
                BigDecimal qcPendingQty,
                BigDecimal qcPassedQty,
                BigDecimal qcRejectedQty,
                BigDecimal actualReceivedQty) {
            this(requestId, status, verificationMode, vendorId, vendorName, rmScId, scNumber, poNumber,
                    productName, operationName, quantity, notes, dcId, dcNumber, dcItemId, dcStatus,
                    createdAt, dcRaisedAt, cancelledAt, totalReturnedQty, qcPendingQty, qcPassedQty,
                    qcRejectedQty, actualReceivedQty, null, null, null, null);
        }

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
                    createdAt, dcRaisedAt, cancelledAt, null, null, null, null, null, null, null, null, null);
        }
    }

    public record VendorQcVerdictPayload(
            UUID verdictId,
            UUID requestId,
            int passedQty,
            int rejectedQty,
            String remarks,
            String qcMode,
            Boolean isFinal,
            UUID reworkRef,
            UUID parentReworkRef,
            String dcItemId,
            String action,
            Integer quantity,
            String rmVendorId) {

        public VendorQcVerdictPayload(
                UUID verdictId,
                UUID requestId,
                int passedQty,
                int rejectedQty,
                String remarks,
                String qcMode,
                Boolean isFinal,
                UUID reworkRef,
                UUID parentReworkRef,
                String dcItemId) {
            this(verdictId, requestId, passedQty, rejectedQty, remarks, qcMode, isFinal, reworkRef, parentReworkRef, dcItemId, null, null, null);
        }

        public VendorQcVerdictPayload(
                UUID verdictId,
                UUID requestId,
                int passedQty,
                int rejectedQty,
                String remarks,
                String qcMode,
                Boolean isFinal,
                UUID reworkRef,
                UUID parentReworkRef) {
            this(verdictId, requestId, passedQty, rejectedQty, remarks, qcMode, isFinal, reworkRef, parentReworkRef, null, null, null, null);
        }

        public VendorQcVerdictPayload(
                UUID verdictId,
                UUID requestId,
                int passedQty,
                int rejectedQty,
                String remarks) {
            this(verdictId, requestId, passedQty, rejectedQty, remarks, null, null, null, null, null, null, null, null);
        }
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
