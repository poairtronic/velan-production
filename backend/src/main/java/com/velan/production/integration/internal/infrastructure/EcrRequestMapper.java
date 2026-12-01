package com.velan.production.integration.internal.infrastructure;

import com.velan.production.integration.api.EcrExceptionPayload;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Pure mapper translating Production {@link EcrExceptionPayload} into the exact
 * JSON body accepted by ECR's {@code POST /api/internal/rm-intake} ({@code RmIntakeDto}),
 * which uses {@code forbidNonWhitelisted: true}.
 */
public final class EcrRequestMapper {

    public static final int MAX_SHORT_FIELD_LENGTH = 255;
    public static final int MAX_TEXT_FIELD_LENGTH = 4000;
    public static final String ADDITIONAL_PROCESS_PREFIX = "[ADDITIONAL PROCESS] ";

    public static final Set<String> WHITELISTED_FIELDS = Set.of(
            "type",
            "scNumber",
            "poNumber",
            "component",
            "quantityAffected",
            "stageOfFailure",
            "errorType",
            "defectDescription",
            "reworkDescription",
            "rejectionDescription",
            "raisedByName");

    private EcrRequestMapper() {
    }

    public static Map<String, Object> toRmIntakeBody(EcrExceptionPayload payload) {
        Objects.requireNonNull(payload, "payload must not be null");

        String disposition = payload.dispositionType().trim().toUpperCase();
        if ("CONTINUE".equals(disposition)) {
            throw new IllegalArgumentException("CONTINUE (concession) dispositions must never be sent to ECR");
        }

        String ecrType;
        boolean isAdditionalProcess = false;
        switch (disposition) {
            case "REJECT_AND_RESTART" -> ecrType = "REJECTION";
            case "RETURN_TO_EARLIER_OPERATION", "RETURN" -> ecrType = "REWORK";
            case "EXTRA_PROCESS", "ADDITIONAL_PROCESS" -> {
                ecrType = "REWORK";
                isAdditionalProcess = true;
            }
            default -> throw new IllegalArgumentException("Unsupported dispositionType for ECR: " + payload.dispositionType());
        }

        String poNumber = requireNonBlank(payload.poNumber(), "poNumber");
        String raisedByName = requireNonBlank(payload.raisedByName(), "raisedByName");

        StringBuilder description = new StringBuilder();
        if (isAdditionalProcess) {
            description.append(ADDITIONAL_PROCESS_PREFIX);
        }
        description.append("Ref ").append(payload.productionRef()).append(": ").append(payload.reason().trim());

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", ecrType);
        body.put("scNumber", truncate(payload.sizeCardNo().trim(), MAX_SHORT_FIELD_LENGTH));
        body.put("poNumber", truncate(poNumber, MAX_SHORT_FIELD_LENGTH));
        body.put("component", truncate(payload.productName().trim(), MAX_SHORT_FIELD_LENGTH));
        body.put("quantityAffected", payload.quantityAffected());
        body.put("defectDescription", truncate(description.toString(), MAX_TEXT_FIELD_LENGTH));
        body.put("raisedByName", truncate(raisedByName, MAX_SHORT_FIELD_LENGTH));

        String stage = hasText(payload.stageOfFailure()) ? payload.stageOfFailure().trim() : payload.operation().trim();
        body.put("stageOfFailure", truncate(stage, MAX_SHORT_FIELD_LENGTH));

        if (hasText(payload.errorType())) {
            body.put("errorType", truncate(payload.errorType().trim(), MAX_SHORT_FIELD_LENGTH));
        }
        if (hasText(payload.reworkDescription())) {
            body.put("reworkDescription", truncate(payload.reworkDescription().trim(), MAX_TEXT_FIELD_LENGTH));
        }
        if (hasText(payload.rejectionDescription())) {
            body.put("rejectionDescription", truncate(payload.rejectionDescription().trim(), MAX_TEXT_FIELD_LENGTH));
        }

        return Collections.unmodifiableMap(body);
    }

    private static String requireNonBlank(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank when mapping to ECR");
        }
        return value.trim();
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    static String truncate(String value, int maxLength) {
        if (value.length() <= maxLength) {
            return value;
        }
        if (maxLength <= 3) {
            return value.substring(0, maxLength);
        }
        return value.substring(0, maxLength - 3) + "...";
    }
}
