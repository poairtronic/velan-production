package com.velan.production.integration.internal.domain;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record ExceptionPayloadSourceRow(
        UUID exceptionId,
        UUID scId,
        String scStatus,
        String status,
        Instant executedAt,
        String disposition,
        String scNumber,
        String poNumber,
        String productName,
        String pieceSerial,
        String failedOperationName,
        String targetOrExtraOperationName,
        String raisedByName,
        String exceptionType,
        String dispositionReason,
        List<FailedParameterRow> failedParameters) {

    public ExceptionPayloadSourceRow(
            UUID exceptionId,
            UUID scId,
            String status,
            Instant executedAt,
            String disposition,
            String scNumber,
            String poNumber,
            String productName,
            String pieceSerial,
            String failedOperationName,
            String targetOrExtraOperationName,
            String raisedByName,
            String exceptionType,
            String dispositionReason,
            List<FailedParameterRow> failedParameters) {
        this(
                exceptionId,
                scId,
                "ACTIVE",
                status,
                executedAt,
                disposition,
                scNumber,
                poNumber,
                productName,
                pieceSerial,
                failedOperationName,
                targetOrExtraOperationName,
                raisedByName,
                exceptionType,
                dispositionReason,
                failedParameters);
    }

    public ExceptionPayloadSourceRow(
            UUID exceptionId,
            String status,
            Instant executedAt,
            String disposition,
            String scNumber,
            String poNumber,
            String productName,
            String pieceSerial,
            String failedOperationName,
            String targetOrExtraOperationName,
            String raisedByName,
            String exceptionType,
            String dispositionReason,
            List<FailedParameterRow> failedParameters) {
        this(
                exceptionId,
                null,
                "ACTIVE",
                status,
                executedAt,
                disposition,
                scNumber,
                poNumber,
                productName,
                pieceSerial,
                failedOperationName,
                targetOrExtraOperationName,
                raisedByName,
                exceptionType,
                dispositionReason,
                failedParameters);
    }

    public ExceptionPayloadSourceRow(
            UUID exceptionId,
            String status,
            String disposition,
            String scNumber,
            String poNumber,
            String productName,
            String pieceSerial,
            String failedOperationName,
            String targetOrExtraOperationName,
            String raisedByName,
            String exceptionType,
            String dispositionReason,
            List<FailedParameterRow> failedParameters) {
        this(
                exceptionId,
                null,
                "ACTIVE",
                status,
                "EXECUTED".equals(status) ? Instant.EPOCH : null,
                disposition,
                scNumber,
                poNumber,
                productName,
                pieceSerial,
                failedOperationName,
                targetOrExtraOperationName,
                raisedByName,
                exceptionType,
                dispositionReason,
                failedParameters);
    }
}
