package com.velan.production.engineering.internal.application;

import com.velan.production.engineering.api.ParameterOptionResponse;
import com.velan.production.engineering.internal.domain.ParameterDataType;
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
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ParameterOptionService {

    private static final String ENTITY_TYPE = "PARAMETER_OPTION";

    private final ParameterRepository parameterRepository;
    private final ParameterOptionRepository optionRepository;
    private final AuditService auditService;

    public ParameterOptionService(
            ParameterRepository parameterRepository,
            ParameterOptionRepository optionRepository,
            AuditService auditService) {
        this.parameterRepository = parameterRepository;
        this.optionRepository = optionRepository;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public List<ParameterOptionResponse> list(UUID parameterId) {
        requireParameter(parameterId);
        return optionRepository.findByParameterId(parameterId).stream()
                .map(ParameterOptionService::toResponse)
                .toList();
    }

    @Transactional
    public ParameterOptionResponse create(UUID parameterId, String rawCode, String rawLabel) {
        ParameterRecord parameter = requireSingleSelectParameter(parameterId);
        String code = MasterDataQuerySupport.normalize(rawCode);
        String label = MasterDataQuerySupport.normalize(rawLabel);
        if (optionRepository.existsByParameterIdAndCodeIgnoreCase(parameter.id(), code)) {
            throw MasterDataErrors.duplicateCode("ParameterOption", code);
        }
        int nextPos = optionRepository.maxPosition(parameter.id()) + 1;
        UUID id = UUID.randomUUID();
        ParameterOptionRecord created;
        try {
            created = optionRepository.insert(id, parameter.id(), code, label, nextPos);
        } catch (DuplicateKeyException ex) {
            throw MasterDataErrors.duplicateCode("ParameterOption", code);
        }
        MasterDataAuditSupport.recordCreate(auditService, ENTITY_TYPE, id, auditState(created));
        return toResponse(created);
    }

    @Transactional
    public ParameterOptionResponse updateLabel(UUID parameterId, UUID optionId, String rawLabel) {
        requireSingleSelectParameter(parameterId);
        ParameterOptionRecord existing = optionRepository.findByIdAndParameterId(optionId, parameterId)
                .orElseThrow(() -> MasterDataErrors.notFound("ParameterOption", optionId));
        String label = MasterDataQuerySupport.normalize(rawLabel);
        ParameterOptionRecord updated = optionRepository.updateLabel(optionId, parameterId, label);
        MasterDataAuditSupport.recordUpdate(auditService, ENTITY_TYPE, optionId, auditState(existing), auditState(updated));
        return toResponse(updated);
    }

    @Transactional
    public ParameterOptionResponse updateStatus(UUID parameterId, UUID optionId, boolean active, String reason) {
        ParameterRecord parameter = requireSingleSelectParameter(parameterId);
        ParameterOptionRecord existing = optionRepository.findByIdAndParameterId(optionId, parameterId)
                .orElseThrow(() -> MasterDataErrors.notFound("ParameterOption", optionId));
        if (existing.active() == active) {
            return toResponse(existing);
        }
        if (!active && optionId.equals(parameter.expectedOptionId())) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Cannot deactivate option that is currently set as the parameter's expectedOptionId");
        }
        ParameterOptionRecord updated = optionRepository.updateActive(optionId, parameterId, active);
        MasterDataAuditSupport.recordStatusChange(
                auditService, ENTITY_TYPE, optionId, auditState(existing), auditState(updated), reason);
        return toResponse(updated);
    }

    @Transactional
    public List<ParameterOptionResponse> reorder(UUID parameterId, List<UUID> orderedOptionIds) {
        requireSingleSelectParameter(parameterId);
        List<ParameterOptionRecord> existing = optionRepository.findByParameterId(parameterId);
        if (existing.isEmpty()) {
            throw MasterDataErrors.businessRule("Parameter has no options to reorder");
        }
        Set<UUID> existingIds = new HashSet<>();
        for (ParameterOptionRecord opt : existing) {
            existingIds.add(opt.id());
        }
        Set<UUID> requestedIds = new HashSet<>(orderedOptionIds);
        if (orderedOptionIds.size() != existingIds.size() || !requestedIds.equals(existingIds)) {
            throw MasterDataErrors.businessRule(
                    "optionIds must contain every option of the parameter exactly once");
        }

        List<UUID> beforeOrder = existing.stream().map(ParameterOptionRecord::id).toList();
        optionRepository.reorder(parameterId, orderedOptionIds);
        MasterDataAuditSupport.recordUpdate(
                auditService,
                "PARAMETER",
                parameterId,
                Map.of("optionOrder", beforeOrder),
                Map.of("optionOrder", orderedOptionIds));

        return optionRepository.findByParameterId(parameterId).stream()
                .map(ParameterOptionService::toResponse)
                .toList();
    }

    private ParameterRecord requireParameter(UUID parameterId) {
        return parameterRepository.findById(parameterId)
                .orElseThrow(() -> MasterDataErrors.notFound("Parameter", parameterId));
    }

    private ParameterRecord requireSingleSelectParameter(UUID parameterId) {
        ParameterRecord parameter = requireParameter(parameterId);
        if (parameter.dataType() != ParameterDataType.SINGLE_SELECT) {
            throw MasterDataErrors.businessRule("Options are only supported for SINGLE_SELECT parameters");
        }
        return parameter;
    }

    private static Map<String, Object> auditState(ParameterOptionRecord record) {
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("parameterId", record.parameterId().toString());
        state.put("code", record.code());
        state.put("label", record.label());
        state.put("position", record.position());
        state.put("active", record.active());
        return state;
    }

    private static ParameterOptionResponse toResponse(ParameterOptionRecord record) {
        return new ParameterOptionResponse(
                record.id(),
                record.parameterId(),
                record.code(),
                record.label(),
                record.position(),
                record.active());
    }
}
