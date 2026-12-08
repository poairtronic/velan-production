package com.velan.production.engineering.internal.application;

import com.velan.production.engineering.api.ParameterCreateRequest;
import com.velan.production.engineering.api.ParameterResponse;
import com.velan.production.engineering.api.ParameterUpdateRequest;
import com.velan.production.engineering.internal.domain.ParameterDataType;
import com.velan.production.engineering.internal.domain.ParameterKind;
import com.velan.production.engineering.internal.domain.ParameterOptionRecord;
import com.velan.production.engineering.internal.domain.ParameterOptionRepository;
import com.velan.production.engineering.internal.domain.ParameterRecord;
import com.velan.production.engineering.internal.domain.ParameterRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.audit.MasterDataAuditSupport;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ErrorCode;
import com.velan.production.shared.error.MasterDataErrors;
import com.velan.production.shared.persistence.MasterDataQuerySupport;
import com.velan.production.shared.persistence.PageQuery;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ParameterService {

    private static final String ENTITY_TYPE = "PARAMETER";
    private static final Set<String> ALLOWED_SORT_FIELDS = Set.of("code", "name", "kind", "dataType", "createdAt", "updatedAt");

    private final ParameterRepository repository;
    private final ParameterOptionRepository optionRepository;
    private final UnitValidationService unitValidationService;
    private final AuditService auditService;
    private final Clock utcClock;

    public ParameterService(
            ParameterRepository repository,
            ParameterOptionRepository optionRepository,
            UnitValidationService unitValidationService,
            AuditService auditService,
            ObjectProvider<Clock> utcClockProvider) {
        this.repository = repository;
        this.optionRepository = optionRepository;
        this.unitValidationService = unitValidationService;
        this.auditService = auditService;
        this.utcClock = utcClockProvider.getIfAvailable(Clock::systemUTC);
    }

    @Transactional(readOnly = true)
    public PageQuery.PageResult<ParameterResponse> list(
            Integer page,
            Integer size,
            String sort,
            Boolean active,
            ParameterKind kind,
            ParameterDataType dataType,
            String q) {
        PageQuery pageQuery = MasterDataQuerySupport.buildPageQuery(page, size, sort, ALLOWED_SORT_FIELDS);
        PageQuery.PageResult<ParameterRecord> result = repository.findPage(pageQuery, active, kind, dataType, q);
        return new PageQuery.PageResult<>(
                result.items().stream().map(ParameterService::toResponse).toList(),
                result.page(),
                result.size(),
                result.totalElements(),
                result.totalPages());
    }

    @Transactional(readOnly = true)
    public ParameterResponse getById(UUID id) {
        ParameterRecord record = repository.findById(id)
                .orElseThrow(() -> MasterDataErrors.notFound("Parameter", id));
        return toResponse(record);
    }

    @Transactional
    public ParameterResponse create(ParameterCreateRequest request) {
        String code = MasterDataQuerySupport.normalize(request.code());
        String name = MasterDataQuerySupport.normalize(request.name());
        if (repository.existsByCodeIgnoreCase(code)) {
            throw MasterDataErrors.duplicateCode("Parameter", code);
        }
        boolean isOptional = Boolean.TRUE.equals(request.isOptional());
        String validatedUnit = validateFields(
                null,
                null,
                request.kind(),
                request.dataType(),
                request.unit(),
                request.expectedNumeric(),
                request.expectedBool(),
                request.expectedOptionId(),
                isOptional);

        Instant now = Instant.now(utcClock);
        UUID id = UUID.randomUUID();
        ParameterRecord created;
        try {
            created = repository.insert(
                    id, code, name, request.kind(), request.dataType(), validatedUnit,
                    request.expectedNumeric(), request.expectedBool(), request.expectedOptionId(), isOptional, now);
        } catch (DuplicateKeyException ex) {
            throw MasterDataErrors.duplicateCode("Parameter", code);
        }
        MasterDataAuditSupport.recordCreate(auditService, ENTITY_TYPE, id, auditState(created));
        return toResponse(created);
    }

    @Transactional
    public ParameterResponse update(UUID id, ParameterUpdateRequest request) {
        ParameterRecord existing = repository.findById(id)
                .orElseThrow(() -> MasterDataErrors.notFound("Parameter", id));

        boolean kindOrTypeChanged = existing.kind() != request.kind() || existing.dataType() != request.dataType();
        if (kindOrTypeChanged && existing.usageCount() > 0) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Cannot change kind or dataType while parameter is in use");
        }

        boolean isOptional = Boolean.TRUE.equals(request.isOptional());
        String validatedUnit = validateFields(
                id,
                existing.unit(),
                request.kind(),
                request.dataType(),
                request.unit(),
                request.expectedNumeric(),
                request.expectedBool(),
                request.expectedOptionId(),
                isOptional);

        if (existing.dataType() == ParameterDataType.SINGLE_SELECT
                && request.dataType() != ParameterDataType.SINGLE_SELECT) {
            optionRepository.deactivateAllByParameterId(id);
        }

        String name = MasterDataQuerySupport.normalize(request.name());
        Instant now = Instant.now(utcClock);
        ParameterRecord updated = repository.update(
                id, name, request.kind(), request.dataType(), validatedUnit,
                request.expectedNumeric(), request.expectedBool(), request.expectedOptionId(), isOptional, now);

        MasterDataAuditSupport.recordUpdate(auditService, ENTITY_TYPE, id, auditState(existing), auditState(updated));
        return toResponse(updated);
    }

    @Transactional
    public ParameterResponse updateStatus(UUID id, boolean active, String reason) {
        ParameterRecord existing = repository.findById(id)
                .orElseThrow(() -> MasterDataErrors.notFound("Parameter", id));
        if (existing.active() == active) {
            return toResponse(existing);
        }
        Instant now = Instant.now(utcClock);
        ParameterRecord updated = repository.updateActive(id, active, now);
        MasterDataAuditSupport.recordStatusChange(
                auditService, ENTITY_TYPE, id, auditState(existing), auditState(updated), reason);
        return toResponse(updated);
    }

    private String validateFields(
            UUID existingParameterId,
            String existingUnit,
            ParameterKind kind,
            ParameterDataType dataType,
            String rawUnit,
            BigDecimal expectedNumeric,
            Boolean expectedBool,
            UUID expectedOptionId,
            boolean isOptional) {
        if (isOptional && dataType != ParameterDataType.TEXT) {
            throw MasterDataErrors.businessRule("isOptional is only allowed for TEXT parameters");
        }
        String normalizedUnit = MasterDataQuerySupport.normalize(rawUnit);
        String requestedUnit = normalizedUnit.isEmpty() ? null : normalizedUnit;
        String validatedUnit = null;
        if (dataType == ParameterDataType.NUMERIC) {
            boolean unitUnchanged = existingParameterId != null && Objects.equals(existingUnit, requestedUnit);
            validatedUnit = unitUnchanged
                    ? requestedUnit
                    : unitValidationService.validateOptionalActiveUnitCode(normalizedUnit);
        } else if (requestedUnit != null) {
            throw MasterDataErrors.businessRule("Unit is only allowed for NUMERIC parameters");
        }

        if (kind == ParameterKind.DYNAMIC) {
            if (expectedNumeric != null || expectedBool != null || expectedOptionId != null) {
                throw MasterDataErrors.businessRule("DYNAMIC parameters cannot have expected values");
            }
            return validatedUnit;
        }

        switch (dataType) {
            case NUMERIC -> {
                if (expectedNumeric == null) {
                    throw MasterDataErrors.businessRule("STATIC NUMERIC parameters require expectedNumeric");
                }
                if (expectedBool != null || expectedOptionId != null) {
                    throw MasterDataErrors.businessRule("STATIC NUMERIC parameters only allow expectedNumeric");
                }
            }
            case YES_NO -> {
                if (expectedNumeric != null || expectedOptionId != null) {
                    throw MasterDataErrors.businessRule("STATIC YES_NO parameters only allow expectedBool");
                }
            }
            case SINGLE_SELECT -> {
                if (expectedNumeric != null || expectedBool != null) {
                    throw MasterDataErrors.businessRule("STATIC SINGLE_SELECT parameters only allow expectedOptionId");
                }
                if (expectedOptionId != null) {
                    if (existingParameterId == null) {
                        throw MasterDataErrors.businessRule(
                                "expectedOptionId cannot be set on parameter creation; add options first");
                    }
                    ParameterOptionRecord option = optionRepository
                            .findByIdAndParameterId(expectedOptionId, existingParameterId)
                            .orElseThrow(() -> MasterDataErrors.businessRule(
                                    "expectedOptionId does not belong to this parameter: " + expectedOptionId));
                    if (!option.active()) {
                        throw MasterDataErrors.businessRule("expectedOptionId must reference an active option");
                    }
                }
            }
            case TEXT, SIGNATURE, IMAGE -> {
                if (expectedNumeric != null || expectedBool != null || expectedOptionId != null) {
                    throw MasterDataErrors.businessRule(
                            dataType + " parameters cannot have expected values");
                }
            }
        }
        return validatedUnit;
    }

    private static Map<String, Object> auditState(ParameterRecord record) {
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("code", record.code());
        state.put("name", record.name());
        state.put("kind", record.kind().name());
        state.put("dataType", record.dataType().name());
        state.put("unit", record.unit());
        state.put("expectedNumeric", record.expectedNumeric());
        state.put("expectedBool", record.expectedBool());
        state.put("expectedOptionId", record.expectedOptionId());
        state.put("isOptional", record.isOptional());
        state.put("active", record.active());
        return state;
    }

    private static ParameterResponse toResponse(ParameterRecord record) {
        return new ParameterResponse(
                record.id(),
                record.code(),
                record.name(),
                record.kind(),
                record.dataType(),
                record.unit(),
                record.expectedNumeric(),
                record.expectedBool(),
                record.expectedOptionId(),
                record.active(),
                record.usageCount(),
                record.createdAt(),
                record.updatedAt(),
                record.isOptional());
    }
}
