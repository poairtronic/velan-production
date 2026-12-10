package com.velan.production.integration.internal.application;

import com.velan.production.integration.api.EcrExceptionPayload;
import com.velan.production.integration.internal.infrastructure.EcrRequestMapper;
import com.velan.production.integration.internal.infrastructure.JdbcEcrExceptionPayloadQuery.ExceptionPayloadSourceRow;
import com.velan.production.integration.internal.infrastructure.JdbcEcrExceptionPayloadQuery.FailedParameterRow;
import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Pure builder converting {@link ExceptionPayloadSourceRow} into {@link EcrExceptionPayload}
 * per Q31-8, Q31-9, and Q31-12 without database access.
 */
@Component
public class EcrExceptionPayloadBuilder {

    public static final int MAX_FAILED_PARAMS = 5;

    public enum BuildStatus {
        BUILT,
        SKIPPED_MISSING_PO,
        SKIPPED_NOT_EXECUTED,
        SKIPPED_SC_CANCELLED,
        SKIPPED_NOT_ECR_TYPE
    }

    public sealed interface BuildOutcome
            permits BuildOutcome.Built, BuildOutcome.SkippedMissingPo, BuildOutcome.SkippedNotExecuted,
            BuildOutcome.SkippedScCancelled, BuildOutcome.SkippedNotEcrType {

        UUID exceptionId();

        BuildStatus status();

        record Built(UUID exceptionId, EcrExceptionPayload payload) implements BuildOutcome {
            @Override
            public BuildStatus status() {
                return BuildStatus.BUILT;
            }
        }

        record SkippedMissingPo(UUID exceptionId, String scNumber) implements BuildOutcome {
            @Override
            public BuildStatus status() {
                return BuildStatus.SKIPPED_MISSING_PO;
            }
        }

        record SkippedNotExecuted(UUID exceptionId, String actualStatus) implements BuildOutcome {
            @Override
            public BuildStatus status() {
                return BuildStatus.SKIPPED_NOT_EXECUTED;
            }
        }

        record SkippedScCancelled(UUID exceptionId, String scNumber) implements BuildOutcome {
            @Override
            public BuildStatus status() {
                return BuildStatus.SKIPPED_SC_CANCELLED;
            }
        }

        record SkippedNotEcrType(UUID exceptionId, String disposition) implements BuildOutcome {
            @Override
            public BuildStatus status() {
                return BuildStatus.SKIPPED_NOT_ECR_TYPE;
            }
        }
    }

    public BuildOutcome build(ExceptionPayloadSourceRow row) {
        Objects.requireNonNull(row, "row must not be null");

        if (!isSendable(row)) {
            return new BuildOutcome.SkippedNotExecuted(row.exceptionId(), row.status());
        }

        String disposition = row.disposition() == null ? "" : row.disposition().trim().toUpperCase();
        if ("CONTINUE".equals(disposition)) {
            return new BuildOutcome.SkippedNotEcrType(row.exceptionId(), disposition);
        }

        if ("CANCELLED".equals(row.scStatus())) {
            return new BuildOutcome.SkippedScCancelled(row.exceptionId(), row.scNumber());
        }

        if (row.poNumber() == null || row.poNumber().isBlank()) {
            return new BuildOutcome.SkippedMissingPo(row.exceptionId(), row.scNumber());
        }
        String reworkDescription = null;
        String rejectionDescription = null;
        boolean isExtraProcess = false;

        switch (disposition) {
            case "REJECT_AND_RESTART" -> rejectionDescription = blankToNull(row.dispositionReason());
            case "RETURN_TO_EARLIER_OPERATION" ->
                    reworkDescription = formatReworkDescription(row.dispositionReason(), row.targetOrExtraOperationName());
            case "EXTRA_PROCESS" -> {
                isExtraProcess = true;
                reworkDescription = formatReworkDescription(row.dispositionReason(), row.targetOrExtraOperationName());
            }
            default -> throw new IllegalArgumentException(
                    "Unsupported disposition for ECR payload: " + row.disposition());
        }

        String reasonBody = buildReasonBody(row, isExtraProcess);

        EcrExceptionPayload payload = new EcrExceptionPayload(
                row.exceptionId(),
                row.scNumber(),
                row.poNumber().trim(),
                row.productName(),
                row.pieceSerial(),
                row.failedOperationName(),
                row.exceptionType(),
                disposition,
                reasonBody,
                1,
                row.raisedByName(),
                row.failedOperationName(),
                row.exceptionType(),
                reworkDescription,
                rejectionDescription);

        return new BuildOutcome.Built(row.exceptionId(), payload);
    }

    /**
     * An exception is sendable once it has been executed ({@code executed_at != null}) and is
     * in {@code EXECUTED} or {@code RESOLVED}. {@link BuildStatus#SKIPPED_NOT_EXECUTED} means
     * never executed.
     */
    public static boolean isSendable(ExceptionPayloadSourceRow row) {
        return row.executedAt() != null
                && ("EXECUTED".equals(row.status()) || "RESOLVED".equals(row.status()));
    }

    private static String buildReasonBody(ExceptionPayloadSourceRow row, boolean isExtraProcess) {
        String header = "SC " + safe(row.scNumber())
                + " | " + safe(row.productName())
                + " | Piece " + safe(row.pieceSerial())
                + " | Op " + safe(row.failedOperationName());

        List<FailedParameterRow> params = row.failedParameters() == null ? List.of() : row.failedParameters();
        if (params.isEmpty()) {
            return header;
        }

        StringBuilder failedPart = new StringBuilder(" | Failed: ");
        int limit = Math.min(MAX_FAILED_PARAMS, params.size());
        for (int i = 0; i < limit; i++) {
            if (i > 0) {
                failedPart.append(", ");
            }
            FailedParameterRow p = params.get(i);
            failedPart.append(safe(p.parameterName())).append(' ').append(safe(p.valueText()));
            String bounds = formatBounds(p.minValue(), p.maxValue(), p.targetValue());
            if (!bounds.isEmpty()) {
                failedPart.append(" (").append(bounds).append(')');
            }
        }
        if (params.size() > MAX_FAILED_PARAMS) {
            failedPart.append(" +").append(params.size() - MAX_FAILED_PARAMS).append(" more");
        }

        int mapperOverhead = (isExtraProcess ? EcrRequestMapper.ADDITIONAL_PROCESS_PREFIX.length() : 0)
                + ("Ref " + row.exceptionId() + ": ").length();
        int maxReasonLength = EcrRequestMapper.MAX_TEXT_FIELD_LENGTH - mapperOverhead;
        int remainingForFailed = Math.max(0, maxReasonLength - header.length());

        if (failedPart.length() <= remainingForFailed) {
            return header + failedPart;
        }
        if (remainingForFailed <= 3) {
            return header.length() <= maxReasonLength ? header : header.substring(0, maxReasonLength);
        }
        return header + failedPart.substring(0, remainingForFailed - 3) + "...";
    }

    private static String formatBounds(BigDecimal min, BigDecimal max, BigDecimal target) {
        if (min != null && max != null) {
            return strip(min) + "–" + strip(max);
        }
        if (target != null) {
            return "target " + strip(target);
        }
        return "";
    }

    private static String strip(BigDecimal val) {
        return val.stripTrailingZeros().toPlainString();
    }

    private static String formatReworkDescription(String reason, String operationName) {
        String r = blankToNull(reason);
        String op = blankToNull(operationName);
        if (r != null && op != null) {
            return r + " (Operation: " + op + ")";
        }
        return r != null ? r : op;
    }

    private static String blankToNull(String value) {
        return (value == null || value.isBlank()) ? null : value.trim();
    }

    private static String safe(String value) {
        return value == null ? "" : value.trim();
    }
}
