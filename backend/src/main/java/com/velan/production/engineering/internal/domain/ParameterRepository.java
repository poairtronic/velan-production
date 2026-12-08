package com.velan.production.engineering.internal.domain;

import com.velan.production.shared.persistence.PageQuery;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface ParameterRepository {

    PageQuery.PageResult<ParameterRecord> findPage(
            PageQuery pageQuery,
            Boolean active,
            ParameterKind kind,
            ParameterDataType dataType,
            String q);

    Optional<ParameterRecord> findById(UUID id);

    boolean existsByCodeIgnoreCase(String code);

    ParameterRecord insert(
            UUID id,
            String code,
            String name,
            ParameterKind kind,
            ParameterDataType dataType,
            String unit,
            BigDecimal expectedNumeric,
            Boolean expectedBool,
            UUID expectedOptionId,
            boolean isOptional,
            Instant now);

    default ParameterRecord insert(
            UUID id,
            String code,
            String name,
            ParameterKind kind,
            ParameterDataType dataType,
            String unit,
            BigDecimal expectedNumeric,
            Boolean expectedBool,
            UUID expectedOptionId,
            Instant now) {
        return insert(id, code, name, kind, dataType, unit, expectedNumeric, expectedBool, expectedOptionId, false, now);
    }

    ParameterRecord update(
            UUID id,
            String name,
            ParameterKind kind,
            ParameterDataType dataType,
            String unit,
            BigDecimal expectedNumeric,
            Boolean expectedBool,
            UUID expectedOptionId,
            boolean isOptional,
            Instant now);

    default ParameterRecord update(
            UUID id,
            String name,
            ParameterKind kind,
            ParameterDataType dataType,
            String unit,
            BigDecimal expectedNumeric,
            Boolean expectedBool,
            UUID expectedOptionId,
            Instant now) {
        return update(id, name, kind, dataType, unit, expectedNumeric, expectedBool, expectedOptionId, false, now);
    }

    ParameterRecord updateActive(UUID id, boolean active, Instant now);
}
