package com.velan.production.order.internal.application;

import com.velan.production.order.api.ProductTolerancesResponse;
import com.velan.production.order.api.ToleranceParameterResponse;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Pure DTO mapping and step-grouping helpers for Phase 21.2 tolerance read endpoints.
 */
public final class TolerancesReadMapper {

    public static final String KIND_STATIC = "STATIC";
    public static final String KIND_DYNAMIC = "DYNAMIC";

    private static final JsonMapper JSON_MAPPER = JsonMapper.builder().build();

    private TolerancesReadMapper() {
    }

    public static ToleranceParameterResponse toParameterResponse(OrderRepository.ToleranceParameterRow row) {
        JsonNode options = parseOptions(row.optionsJson());
        boolean isDynamic = KIND_DYNAMIC.equals(row.kind());
        if (isDynamic) {
            boolean missing = !row.hasDynamicValue();
            return new ToleranceParameterResponse(
                    row.parameterId(),
                    row.code(),
                    row.name(),
                    row.dataType(),
                    row.unit(),
                    row.kind(),
                    row.paramOrder(),
                    options,
                    null,
                    null,
                    null,
                    null,
                    null,
                    missing ? null : row.minValue(),
                    missing ? null : row.targetValue(),
                    missing ? null : row.maxValue(),
                    missing,
                    row.isOptional());
        }
        BigDecimal staticNumeric = row.expectedNumeric();
        String staticText = null;
        if (staticNumeric == null) {
            if (row.expectedBool() != null) {
                staticText = row.expectedBool().toString();
            } else if (row.expectedOptionCode() != null) {
                staticText = row.expectedOptionCode();
            }
        }
        return new ToleranceParameterResponse(
                row.parameterId(),
                row.code(),
                row.name(),
                row.dataType(),
                row.unit(),
                row.kind(),
                row.paramOrder(),
                options,
                staticNumeric,
                staticText,
                row.expectedBool(),
                row.expectedOptionCode(),
                row.expectedOptionLabel(),
                null,
                null,
                null,
                false,
                row.isOptional());
    }

    private static JsonNode parseOptions(String optionsJson) {
        if (optionsJson == null || optionsJson.isBlank()) {
            return null;
        }
        return JSON_MAPPER.readTree(optionsJson);
    }

    public static ProductTolerancesResponse toProductTolerancesResponse(
            OrderRepository.ToleranceProductHeaderRow header,
            List<OrderRepository.ToleranceStepRow> steps,
            List<OrderRepository.ToleranceParameterRow> parameterRows) {
        Map<UUID, List<ToleranceParameterResponse>> paramsByStep = new LinkedHashMap<>();
        int missingDynamicCount = 0;
        for (OrderRepository.ToleranceParameterRow row : parameterRows) {
            ToleranceParameterResponse mapped = toParameterResponse(row);
            if (mapped.missing()) {
                missingDynamicCount++;
            }
            paramsByStep.computeIfAbsent(row.snapshotStepId(), k -> new ArrayList<>()).add(mapped);
        }

        List<ProductTolerancesResponse.StepTolerances> stepDtos = new ArrayList<>(steps.size());
        for (OrderRepository.ToleranceStepRow step : steps) {
            List<ToleranceParameterResponse> params = List.copyOf(
                    paramsByStep.getOrDefault(step.snapshotStepId(), List.of()));
            stepDtos.add(new ProductTolerancesResponse.StepTolerances(
                    step.stepOrder(),
                    step.nodeType(),
                    step.operationCode(),
                    step.operationName(),
                    params));
        }

        return new ProductTolerancesResponse(
                header.scProductId(),
                header.productName(),
                header.quantity(),
                header.designStatus(),
                missingDynamicCount,
                List.copyOf(stepDtos));
    }

    public static List<ToleranceParameterResponse> toParameterResponses(
            List<OrderRepository.ToleranceParameterRow> rows) {
        List<ToleranceParameterResponse> result = new ArrayList<>(rows.size());
        for (OrderRepository.ToleranceParameterRow row : rows) {
            result.add(toParameterResponse(row));
        }
        return List.copyOf(result);
    }
}
