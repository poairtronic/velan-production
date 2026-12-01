package com.velan.production.integration.api;

import java.util.Objects;
import java.util.UUID;

/**
 * Exception payload sent to ECR via the outbox dispatcher.
 */
public record EcrExceptionPayload(
        UUID productionRef,
        String sizeCardNo,
        String poNumber,
        String productName,
        String pieceSerial,
        String operation,
        String exceptionType,
        String dispositionType,
        String reason,
        int quantityAffected,
        String raisedByName,
        String stageOfFailure,
        String errorType,
        String reworkDescription,
        String rejectionDescription) {

    public EcrExceptionPayload {
        Objects.requireNonNull(productionRef, "productionRef must not be null");
        if (sizeCardNo == null || sizeCardNo.isBlank()) {
            throw new IllegalArgumentException("sizeCardNo must not be blank");
        }
        if (productName == null || productName.isBlank()) {
            throw new IllegalArgumentException("productName must not be blank");
        }
        if (pieceSerial == null || pieceSerial.isBlank()) {
            throw new IllegalArgumentException("pieceSerial must not be blank");
        }
        if (operation == null || operation.isBlank()) {
            throw new IllegalArgumentException("operation must not be blank");
        }
        if (exceptionType == null || exceptionType.isBlank()) {
            throw new IllegalArgumentException("exceptionType must not be blank");
        }
        if (dispositionType == null || dispositionType.isBlank()) {
            throw new IllegalArgumentException("dispositionType must not be blank");
        }
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("reason must not be blank");
        }
        if (quantityAffected < 1) {
            throw new IllegalArgumentException("quantityAffected must be >= 1");
        }
    }

    /**
     * Backward-compatible constructor for existing callers and tests.
     */
    public EcrExceptionPayload(
            UUID productionRef,
            String sizeCardNo,
            String productName,
            String pieceSerial,
            String operation,
            String exceptionType,
            String dispositionType,
            String reason) {
        this(
                productionRef,
                sizeCardNo,
                null,
                productName,
                pieceSerial,
                operation,
                exceptionType,
                dispositionType,
                reason,
                1,
                null,
                null,
                null,
                null,
                null);
    }
}
