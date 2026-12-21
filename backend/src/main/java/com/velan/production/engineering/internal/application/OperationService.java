package com.velan.production.engineering.internal.application;

import com.velan.production.engineering.api.OperationChecklistResponse;
import com.velan.production.engineering.api.OperationCreateRequest;
import com.velan.production.engineering.api.OperationDetailResponse;
import com.velan.production.engineering.api.OperationEffectiveParameterResponse;
import com.velan.production.engineering.api.OperationMachineResponse;
import com.velan.production.engineering.api.OperationParameterResponse;
import com.velan.production.engineering.api.OperationResponse;
import com.velan.production.engineering.api.OperationTemplateUsageResponse;
import com.velan.production.engineering.api.OperationUpdateRequest;
import com.velan.production.engineering.internal.domain.ChecklistParameterRecord;
import com.velan.production.engineering.internal.domain.ChecklistParameterRepository;
import com.velan.production.engineering.internal.domain.OperationChecklistRecord;
import com.velan.production.engineering.internal.domain.OperationKind;
import com.velan.production.engineering.internal.domain.OperationLinkRepository;
import com.velan.production.engineering.internal.domain.OperationMachineRecord;
import com.velan.production.engineering.internal.domain.OperationParameterRecord;
import com.velan.production.engineering.internal.domain.OperationRecord;
import com.velan.production.engineering.internal.domain.OperationRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.audit.MasterDataAuditSupport;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ErrorCode;
import com.velan.production.shared.error.MasterDataErrors;
import com.velan.production.shared.persistence.MasterDataQuerySupport;
import com.velan.production.shared.persistence.PageQuery;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OperationService {

    public static final UUID GENERAL_FAMILY_ID = UUID.fromString("44444444-4444-4444-8444-444444444401");
    private static final String ENTITY_TYPE = "OPERATION";
    private static final Set<String> ALLOWED_SORT_FIELDS = Set.of("code", "name", "kind", "createdAt", "updatedAt");

    private final OperationRepository repository;
    private final OperationLinkRepository linkRepository;
    private final ChecklistParameterRepository checklistParameterRepository;
    private final AuditService auditService;
    private final Clock utcClock;

    public OperationService(
            OperationRepository repository,
            OperationLinkRepository linkRepository,
            ChecklistParameterRepository checklistParameterRepository,
            AuditService auditService,
            ObjectProvider<Clock> utcClockProvider) {
        this.repository = repository;
        this.linkRepository = linkRepository;
        this.checklistParameterRepository = checklistParameterRepository;
        this.auditService = auditService;
        this.utcClock = utcClockProvider.getIfAvailable(Clock::systemUTC);
    }

    @Transactional(readOnly = true)
    public PageQuery.PageResult<OperationResponse> list(
            Integer page, Integer size, String sort, Boolean active, UUID sectionId, OperationKind kind, String q) {
        return list(page, size, sort, active, sectionId, kind, null, q);
    }

    @Transactional(readOnly = true)
    public PageQuery.PageResult<OperationResponse> list(
            Integer page, Integer size, String sort, Boolean active, UUID sectionId, OperationKind kind, UUID operationFamilyId, String q) {
        PageQuery pageQuery = MasterDataQuerySupport.buildPageQuery(page, size, sort, ALLOWED_SORT_FIELDS);
        PageQuery.PageResult<OperationRecord> result = repository.findPage(pageQuery, active, sectionId, kind, operationFamilyId, q);
        return new PageQuery.PageResult<>(
                result.items().stream().map(OperationService::toResponse).toList(),
                result.page(),
                result.size(),
                result.totalElements(),
                result.totalPages());
    }

    @Transactional(readOnly = true)
    public OperationDetailResponse getById(UUID id) {
        OperationRecord record = repository.findById(id)
                .orElseThrow(() -> MasterDataErrors.notFound("Operation", id));

        List<OperationChecklistRecord> checklists = linkRepository.findChecklists(id);
        List<OperationParameterRecord> directParams = linkRepository.findParameters(id);
        List<OperationMachineRecord> machines = linkRepository.findMachines(id);
        List<OperationTemplateUsageResponse> templates = repository.findUsedByTemplates(id).stream()
                .map(t -> new OperationTemplateUsageResponse(t.id(), t.code(), t.name(), t.active()))
                .toList();

        List<OperationEffectiveParameterResponse> effective = new ArrayList<>();
        for (OperationChecklistRecord cl : checklists) {
            List<ChecklistParameterRecord> clParams = checklistParameterRepository.findByChecklistId(cl.checklistId());
            for (ChecklistParameterRecord cp : clParams) {
                effective.add(new OperationEffectiveParameterResponse(
                        cp.parameterId(),
                        cp.code(),
                        cp.name(),
                        cp.kind(),
                        cp.dataType(),
                        cp.unit(),
                        cp.active(),
                        "CHECKLIST",
                        cl.checklistId(),
                        cl.code()));
            }
        }
        for (OperationParameterRecord dp : directParams) {
            effective.add(new OperationEffectiveParameterResponse(
                    dp.parameterId(),
                    dp.code(),
                    dp.name(),
                    dp.kind(),
                    dp.dataType(),
                    dp.unit(),
                    dp.active(),
                    "DIRECT",
                    null,
                    null));
        }

        return new OperationDetailResponse(
                record.id(),
                record.code(),
                record.name(),
                record.sectionId(),
                record.sectionName(),
                record.kind(),
                record.active(),
                record.usageCount(),
                record.checklistCount(),
                record.directParameterCount(),
                record.effectiveParameterCount(),
                record.machineCount(),
                checklists.stream().map(OperationService::toChecklistResponse).toList(),
                directParams.stream().map(OperationService::toParameterResponse).toList(),
                effective,
                machines.stream().map(OperationService::toMachineResponse).toList(),
                templates,
                record.createdAt(),
                record.updatedAt(),
                record.targetDays(),
                record.operationFamilyId(),
                record.operationFamilyName());
    }

    @Transactional
    public OperationResponse create(OperationCreateRequest request) {
        String code = MasterDataQuerySupport.normalize(request.code());
        String name = MasterDataQuerySupport.normalize(request.name());
        if (repository.existsByCodeIgnoreCase(code)) {
            throw MasterDataErrors.duplicateCode("Operation", code);
        }
        requireActiveSection(request.sectionId());
        UUID familyId = request.operationFamilyId() != null ? request.operationFamilyId() : GENERAL_FAMILY_ID;
        if (request.operationFamilyId() != null) {
            requireActiveOperationFamily(request.operationFamilyId());
        }
        Instant now = Instant.now(utcClock);
        UUID id = UUID.randomUUID();
        OperationRecord created;
        try {
            created = repository.insert(id, code, name, request.sectionId(), request.kind(), familyId, now);
        } catch (DuplicateKeyException ex) {
            throw MasterDataErrors.duplicateCode("Operation", code);
        }
        MasterDataAuditSupport.recordCreate(auditService, ENTITY_TYPE, id, auditState(created));
        return toResponse(created);
    }

    @Transactional
    public OperationResponse update(UUID id, OperationUpdateRequest request) {
        OperationRecord existing = repository.findById(id)
                .orElseThrow(() -> MasterDataErrors.notFound("Operation", id));

        if (existing.kind() != request.kind()) {
            if (existing.usageCount() > 0) {
                throw new ConflictException(
                        ErrorCode.ERR_CONFLICT,
                        "Cannot change operation kind while used by process templates");
            }
            if (request.kind() == OperationKind.VENDOR && existing.machineCount() > 0) {
                throw new ConflictException(
                        ErrorCode.ERR_CONFLICT,
                        "Cannot change operation kind to VENDOR while machines are linked; unlink machines first");
            }
        }

        if (!Objects.equals(existing.sectionId(), request.sectionId())) {
            if (existing.machineCount() > 0) {
                throw new ConflictException(
                        ErrorCode.ERR_CONFLICT,
                        "Cannot change operation section while machines are linked; unlink machines first");
            }
            requireActiveSection(request.sectionId());
        }

        UUID targetFamilyId = request.operationFamilyId() != null
                ? request.operationFamilyId()
                : (existing.operationFamilyId() != null ? existing.operationFamilyId() : GENERAL_FAMILY_ID);
        if (!Objects.equals(existing.operationFamilyId(), targetFamilyId) && request.operationFamilyId() != null) {
            requireActiveOperationFamily(targetFamilyId);
        }

        String name = MasterDataQuerySupport.normalize(request.name());
        Instant now = Instant.now(utcClock);
        OperationRecord updated = repository.update(id, name, request.sectionId(), request.kind(), targetFamilyId, now);
        MasterDataAuditSupport.recordUpdate(auditService, ENTITY_TYPE, id, auditState(existing), auditState(updated));
        return toResponse(updated);
    }

    @Transactional
    public OperationResponse updateStatus(UUID id, boolean active, String reason) {
        OperationRecord existing = repository.findById(id)
                .orElseThrow(() -> MasterDataErrors.notFound("Operation", id));
        if (existing.active() == active) {
            return toResponse(existing);
        }
        if (active) {
            Boolean sectionActive = repository.findSectionActive(existing.sectionId())
                    .orElseThrow(() -> MasterDataErrors.businessRule(
                            "Cannot reactivate operation while its section is missing: " + existing.sectionId()));
            if (!Boolean.TRUE.equals(sectionActive)) {
                throw MasterDataErrors.businessRule(
                        "Cannot reactivate operation while its section is inactive; reactivate the section first");
            }
        }
        Instant now = Instant.now(utcClock);
        OperationRecord updated = repository.updateActive(id, active, now);
        List<OperationTemplateUsageResponse> flaggedActiveTemplates = active
                ? List.of()
                : repository.findUsedByTemplates(id).stream()
                        .filter(t -> t.active())
                        .map(t -> new OperationTemplateUsageResponse(t.id(), t.code(), t.name(), t.active()))
                        .toList();
        MasterDataAuditSupport.recordStatusChange(
                auditService, ENTITY_TYPE, id, auditState(existing), auditState(updated), reason);
        return toResponse(updated, flaggedActiveTemplates);
    }

    private void requireActiveSection(UUID sectionId) {
        Boolean sectionActive = repository.findSectionActive(sectionId)
                .orElseThrow(() -> MasterDataErrors.businessRule("Section not found: " + sectionId));
        if (!Boolean.TRUE.equals(sectionActive)) {
            throw MasterDataErrors.businessRule("Section is inactive: " + sectionId);
        }
    }

    private void requireActiveOperationFamily(UUID operationFamilyId) {
        Boolean familyActive = repository.findOperationFamilyActive(operationFamilyId)
                .orElseThrow(() -> MasterDataErrors.businessRule("Operation family not found: " + operationFamilyId));
        if (!Boolean.TRUE.equals(familyActive)) {
            throw MasterDataErrors.businessRule("Operation family is inactive: " + operationFamilyId);
        }
    }

    static OperationChecklistResponse toChecklistResponse(OperationChecklistRecord record) {
        return new OperationChecklistResponse(
                record.checklistId(),
                record.code(),
                record.name(),
                record.position(),
                record.parameterCount(),
                record.active());
    }

    static OperationParameterResponse toParameterResponse(OperationParameterRecord record) {
        return new OperationParameterResponse(
                record.parameterId(),
                record.code(),
                record.name(),
                record.kind(),
                record.dataType(),
                record.unit(),
                record.position(),
                record.active());
    }

    static OperationMachineResponse toMachineResponse(OperationMachineRecord record) {
        return new OperationMachineResponse(
                record.machineId(),
                record.code(),
                record.name(),
                record.sectionId(),
                record.sectionName(),
                record.active());
    }

    @Transactional
    public OperationResponse updateTargetDays(UUID id, Integer targetDays) {
        validateTargetDays(targetDays);
        OperationRecord before = repository.findById(id)
                .orElseThrow(() -> MasterDataErrors.notFound("Operation", id));
        Instant now = Instant.now(utcClock);
        OperationRecord after = repository.updateTargetDays(id, targetDays, now);
        auditService.record(com.velan.production.shared.audit.AuditEvent.of(
                com.velan.production.shared.audit.AuditAction.UPDATE,
                ENTITY_TYPE,
                id.toString(),
                null,
                Map.of("targetDays", before.targetDays() == null ? "null" : before.targetDays()),
                Map.of("targetDays", after.targetDays() == null ? "null" : after.targetDays()),
                "Operation target_days updated"));
        return toResponse(after);
    }

    @Transactional
    public int bulkUpdateTargetDays(List<UUID> operationIds, Integer targetDays) {
        if (operationIds == null || operationIds.isEmpty()) {
            throw new com.velan.production.shared.error.ValidationException("operationIds must not be empty");
        }
        validateTargetDays(targetDays);
        Instant now = Instant.now(utcClock);
        int updated = repository.bulkUpdateTargetDays(operationIds, targetDays, now);
        auditService.record(com.velan.production.shared.audit.AuditEvent.of(
                com.velan.production.shared.audit.AuditAction.UPDATE,
                ENTITY_TYPE,
                operationIds.get(0).toString(),
                null,
                Map.of("operationCount", operationIds.size()),
                Map.of("updatedCount", updated, "targetDays", targetDays == null ? "null" : targetDays),
                "Bulk operation target_days updated"));
        return updated;
    }

    static void validateTargetDays(Integer targetDays) {
        if (targetDays != null && (targetDays < 1 || targetDays > 365)) {
            throw new com.velan.production.shared.error.ValidationException(
                    "targetDays must be between 1 and 365, or null to clear");
        }
    }

    private static Map<String, Object> auditState(OperationRecord record) {
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("code", record.code());
        state.put("name", record.name());
        state.put("sectionId", record.sectionId().toString());
        state.put("kind", record.kind().name());
        state.put("operationFamilyId", record.operationFamilyId() == null ? null : record.operationFamilyId().toString());
        state.put("active", record.active());
        return state;
    }

    private static OperationResponse toResponse(OperationRecord record) {
        return toResponse(record, List.of());
    }

    private static OperationResponse toResponse(
            OperationRecord record, List<OperationTemplateUsageResponse> flaggedActiveTemplates) {
        return new OperationResponse(
                record.id(),
                record.code(),
                record.name(),
                record.sectionId(),
                record.sectionName(),
                record.kind(),
                record.active(),
                record.usageCount(),
                record.checklistCount(),
                record.directParameterCount(),
                record.effectiveParameterCount(),
                record.machineCount(),
                record.createdAt(),
                record.updatedAt(),
                flaggedActiveTemplates,
                record.targetDays(),
                record.operationFamilyId(),
                record.operationFamilyName());
    }
}
