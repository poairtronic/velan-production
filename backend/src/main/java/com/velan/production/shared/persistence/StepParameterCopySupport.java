package com.velan.production.shared.persistence;

import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ValidationException;
import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Shared Q29-12 / Q29-17 parameter validation and set-based snapshot copy helper used by
 * Phase 29 (EXTRA_PROCESS) and Phase 33 (Operation ADD).
 */
public final class StepParameterCopySupport {

    public record MasterParamSpec(UUID id, String kind) {
    }

    public record DynamicLimitSpec(
            UUID parameterId,
            BigDecimal minValue,
            BigDecimal maxValue,
            BigDecimal targetValue
    ) {
    }

    private StepParameterCopySupport() {
    }

    public static void validateDynamicLimits(
            List<MasterParamSpec> params,
            List<DynamicLimitSpec> limits) {
        List<DynamicLimitSpec> safeLimits = limits == null ? List.of() : limits;
        Map<UUID, MasterParamSpec> byId = new HashMap<>();
        for (MasterParamSpec p : params) {
            byId.put(p.id(), p);
        }
        Map<UUID, DynamicLimitSpec> limitsByParam = new HashMap<>();
        for (DynamicLimitSpec limit : safeLimits) {
            MasterParamSpec param = byId.get(limit.parameterId());
            if (param == null) {
                throw new ValidationException("Limit provided for unknown parameter " + limit.parameterId());
            }
            if (!"DYNAMIC".equals(param.kind())) {
                throw new ValidationException("Dynamic limits cannot be provided for STATIC parameter " + param.id());
            }
            validateLimitValues(limit);
            limitsByParam.put(limit.parameterId(), limit);
        }
        for (MasterParamSpec p : params) {
            if ("DYNAMIC".equals(p.kind()) && !limitsByParam.containsKey(p.id())) {
                throw new ValidationException("Missing dynamic limits for parameter " + p.id());
            }
        }
    }

    private static void validateLimitValues(DynamicLimitSpec limit) {
        BigDecimal min = limit.minValue();
        BigDecimal max = limit.maxValue();
        BigDecimal target = limit.targetValue();
        if (target == null) {
            throw new BusinessRuleException("Dynamic parameter " + limit.parameterId() + " requires targetValue");
        }
        if (min != null && max != null && min.compareTo(max) > 0) {
            throw new BusinessRuleException("minValue must be <= maxValue for parameter " + limit.parameterId());
        }
        if (min != null && target.compareTo(min) < 0) {
            throw new BusinessRuleException("targetValue must be >= minValue for parameter " + limit.parameterId());
        }
        if (max != null && target.compareTo(max) > 0) {
            throw new BusinessRuleException("targetValue must be <= maxValue for parameter " + limit.parameterId());
        }
    }

    public static void copyStepParametersAndDynamicValues(
            JdbcTemplate jdbc,
            List<Map<String, Object>> opParams,
            UUID[] stepIds,
            UUID[] scIds,
            UUID[] scProductIds,
            List<DynamicLimitSpec> dynLimits,
            UUID actorId,
            Instant executedAt) {
        if (opParams == null || opParams.isEmpty() || stepIds.length == 0) {
            return;
        }
        StringBuilder paramValues = new StringBuilder();
        List<Object> paramArgs = new ArrayList<>(opParams.size() * 13);
        for (int i = 0; i < opParams.size(); i++) {
            Map<String, Object> row = opParams.get(i);
            if (i > 0) {
                paramValues.append(", ");
            }
            paramValues.append("(?::uuid, ?, ?, ?, ?, ?, ?::jsonb, ?::numeric, ?::boolean, ?, ?, ?::integer, ?::boolean)");
            paramArgs.add(row.get("source_parameter_id"));
            paramArgs.add(row.get("code"));
            paramArgs.add(row.get("name"));
            paramArgs.add(row.get("kind"));
            paramArgs.add(row.get("data_type"));
            paramArgs.add(row.get("unit"));
            paramArgs.add(row.get("options_json"));
            paramArgs.add(row.get("expected_numeric"));
            paramArgs.add(row.get("expected_bool"));
            paramArgs.add(row.get("expected_option_code"));
            paramArgs.add(row.get("expected_option_label"));
            paramArgs.add(((Number) row.get("param_order")).intValue());
            paramArgs.add(Boolean.TRUE.equals(row.get("is_optional")));
        }
        String paramInsertSql = """
                INSERT INTO sc_product_step_parameters (
                    id, sc_id, sc_product_id, snapshot_step_id, source_parameter_id,
                    code, name, kind, data_type, unit, options_json,
                    expected_numeric, expected_bool, expected_option_code, expected_option_label,
                    param_order, is_optional
                )
                SELECT gen_random_uuid(), es.sc_id, es.sc_product_id, es.extra_step_id, p.source_parameter_id,
                       p.code, p.name, p.kind, p.data_type, p.unit, p.options_json,
                       p.expected_numeric, p.expected_bool, p.expected_option_code, p.expected_option_label,
                       p.param_order, p.is_optional
                FROM unnest(?::uuid[], ?::uuid[], ?::uuid[]) AS es(extra_step_id, sc_id, sc_product_id)
                CROSS JOIN (VALUES %s) AS p(
                    source_parameter_id, code, name, kind, data_type, unit, options_json,
                    expected_numeric, expected_bool, expected_option_code, expected_option_label,
                    param_order, is_optional
                )
                """.formatted(paramValues);
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(paramInsertSql);
            ps.setArray(1, con.createArrayOf("uuid", stepIds));
            ps.setArray(2, con.createArrayOf("uuid", scIds));
            ps.setArray(3, con.createArrayOf("uuid", scProductIds));
            for (int i = 0; i < paramArgs.size(); i++) {
                ps.setObject(4 + i, paramArgs.get(i));
            }
            return ps;
        });

        if (dynLimits != null && !dynLimits.isEmpty()) {
            StringBuilder dynValues = new StringBuilder();
            List<Object> dynArgs = new ArrayList<>(dynLimits.size() * 4);
            for (int i = 0; i < dynLimits.size(); i++) {
                DynamicLimitSpec lim = dynLimits.get(i);
                if (i > 0) {
                    dynValues.append(", ");
                }
                dynValues.append("(?::uuid, ?::numeric, ?::numeric, ?::numeric)");
                dynArgs.add(lim.parameterId());
                dynArgs.add(lim.minValue());
                dynArgs.add(lim.maxValue());
                dynArgs.add(lim.targetValue());
            }
            Timestamp executedTs = Timestamp.from(executedAt);
            String dynInsertSql = """
                    INSERT INTO sc_product_dynamic_values (
                        id, sc_id, sc_product_id, snapshot_step_id, step_parameter_id,
                        min_value, max_value, target_value, updated_by, updated_at
                    )
                    SELECT gen_random_uuid(), sp.sc_id, sp.sc_product_id, sp.snapshot_step_id, sp.id,
                           d.min_value, d.max_value, d.target_value, ?, ?
                    FROM sc_product_step_parameters sp
                    JOIN (VALUES %s) AS d(source_parameter_id, min_value, max_value, target_value)
                      ON d.source_parameter_id = sp.source_parameter_id
                    WHERE sp.snapshot_step_id = ANY(?)
                    """.formatted(dynValues);
            jdbc.update(con -> {
                PreparedStatement ps = con.prepareStatement(dynInsertSql);
                ps.setObject(1, actorId);
                ps.setTimestamp(2, executedTs);
                int idx = 3;
                for (Object arg : dynArgs) {
                    ps.setObject(idx++, arg);
                }
                ps.setArray(idx, con.createArrayOf("uuid", stepIds));
                return ps;
            });
        }
    }
}
