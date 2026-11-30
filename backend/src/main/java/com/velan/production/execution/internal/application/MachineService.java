package com.velan.production.execution.internal.application;

import com.velan.production.execution.api.MachineCreateRequest;
import com.velan.production.execution.api.MachineResponse;
import com.velan.production.execution.api.MachineUpdateRequest;
import com.velan.production.execution.internal.domain.MachineRecord;
import com.velan.production.execution.internal.domain.MachineRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.audit.MasterDataAuditSupport;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ErrorCode;
import com.velan.production.shared.error.MasterDataErrors;
import com.velan.production.shared.persistence.MasterDataQuerySupport;
import com.velan.production.shared.persistence.PageQuery;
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
public class MachineService {

    private static final String ENTITY_TYPE = "MACHINE";
    private static final Set<String> ALLOWED_SORT_FIELDS = Set.of("code", "name", "createdAt", "updatedAt");

    private final MachineRepository repository;
    private final AuditService auditService;
    private final Clock utcClock;

    public MachineService(
            MachineRepository repository,
            AuditService auditService,
            ObjectProvider<Clock> utcClockProvider) {
        this.repository = repository;
        this.auditService = auditService;
        this.utcClock = utcClockProvider.getIfAvailable(Clock::systemUTC);
    }

    @Transactional(readOnly = true)
    public PageQuery.PageResult<MachineResponse> list(
            Integer page, Integer size, String sort, Boolean active, UUID sectionId, String q) {
        PageQuery pageQuery = MasterDataQuerySupport.buildPageQuery(page, size, sort, ALLOWED_SORT_FIELDS);
        PageQuery.PageResult<MachineRecord> result = repository.findPage(pageQuery, active, sectionId, q);
        return new PageQuery.PageResult<>(
                result.items().stream().map(MachineService::toResponse).toList(),
                result.page(),
                result.size(),
                result.totalElements(),
                result.totalPages());
    }

    @Transactional(readOnly = true)
    public MachineResponse getById(UUID id) {
        MachineRecord record = repository.findById(id)
                .orElseThrow(() -> MasterDataErrors.notFound("Machine", id));
        return toResponse(record);
    }

    @Transactional
    public MachineResponse create(MachineCreateRequest request) {
        String code = MasterDataQuerySupport.normalize(request.code());
        String name = MasterDataQuerySupport.normalize(request.name());
        if (repository.existsByCodeIgnoreCase(code)) {
            throw MasterDataErrors.duplicateCode("Machine", code);
        }
        requireActiveSection(request.sectionId());
        Instant now = Instant.now(utcClock);
        UUID id = UUID.randomUUID();
        MachineRecord created;
        try {
            created = repository.insert(id, code, name, request.sectionId(), now);
        } catch (DuplicateKeyException ex) {
            throw MasterDataErrors.duplicateCode("Machine", code);
        }
        MasterDataAuditSupport.recordCreate(auditService, ENTITY_TYPE, id, auditState(created));
        return toResponse(created);
    }

    @Transactional
    public MachineResponse update(UUID id, MachineUpdateRequest request) {
        MachineRecord existing = repository.findById(id)
                .orElseThrow(() -> MasterDataErrors.notFound("Machine", id));
        if (!Objects.equals(existing.sectionId(), request.sectionId())) {
            if (existing.usageCount() > 0) {
                throw new ConflictException(
                        ErrorCode.ERR_CONFLICT,
                        "Cannot change machine section while linked to operations; unlink it from operations first");
            }
            requireActiveSection(request.sectionId());
        }
        String name = MasterDataQuerySupport.normalize(request.name());
        Instant now = Instant.now(utcClock);
        MachineRecord updated = repository.update(id, name, request.sectionId(), now);
        MasterDataAuditSupport.recordUpdate(auditService, ENTITY_TYPE, id, auditState(existing), auditState(updated));
        return toResponse(updated);
    }

    @Transactional
    public MachineResponse updateStatus(UUID id, boolean active, String reason) {
        MachineRecord existing = repository.findById(id)
                .orElseThrow(() -> MasterDataErrors.notFound("Machine", id));
        if (existing.active() == active) {
            return toResponse(existing);
        }
        if (active) {
            Boolean sectionActive = repository.findSectionActive(existing.sectionId())
                    .orElseThrow(() -> MasterDataErrors.businessRule(
                            "Cannot reactivate machine while its section is missing: " + existing.sectionId()));
            if (!Boolean.TRUE.equals(sectionActive)) {
                throw MasterDataErrors.businessRule(
                        "Cannot reactivate machine while its section is inactive; reactivate the section first");
            }
        }
        Instant now = Instant.now(utcClock);
        MachineRecord updated = repository.updateActive(id, active, now);
        MasterDataAuditSupport.recordStatusChange(
                auditService, ENTITY_TYPE, id, auditState(existing), auditState(updated), reason);
        return toResponse(updated);
    }

    private void requireActiveSection(UUID sectionId) {
        Boolean sectionActive = repository.findSectionActive(sectionId)
                .orElseThrow(() -> MasterDataErrors.businessRule("Section not found: " + sectionId));
        if (!Boolean.TRUE.equals(sectionActive)) {
            throw MasterDataErrors.businessRule("Section is inactive: " + sectionId);
        }
    }

    private static Map<String, Object> auditState(MachineRecord record) {
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("code", record.code());
        state.put("name", record.name());
        state.put("sectionId", record.sectionId() != null ? record.sectionId().toString() : null);
        state.put("active", record.active());
        return state;
    }

    private static MachineResponse toResponse(MachineRecord record) {
        return new MachineResponse(
                record.id(),
                record.code(),
                record.name(),
                record.sectionId(),
                record.sectionName(),
                record.active(),
                record.usageCount(),
                record.createdAt(),
                record.updatedAt());
    }
}
