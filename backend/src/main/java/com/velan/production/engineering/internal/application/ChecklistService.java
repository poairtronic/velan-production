package com.velan.production.engineering.internal.application;

import com.velan.production.engineering.api.ChecklistCreateRequest;
import com.velan.production.engineering.api.ChecklistDetailResponse;
import com.velan.production.engineering.api.ChecklistParameterResponse;
import com.velan.production.engineering.api.ChecklistResponse;
import com.velan.production.engineering.api.ChecklistUpdateRequest;
import com.velan.production.engineering.internal.domain.ChecklistParameterRecord;
import com.velan.production.engineering.internal.domain.ChecklistParameterRepository;
import com.velan.production.engineering.internal.domain.ChecklistRecord;
import com.velan.production.engineering.internal.domain.ChecklistRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.audit.MasterDataAuditSupport;
import com.velan.production.shared.error.MasterDataErrors;
import com.velan.production.shared.persistence.MasterDataQuerySupport;
import com.velan.production.shared.persistence.PageQuery;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ChecklistService {

    private static final String ENTITY_TYPE = "CHECKLIST";
    private static final Set<String> ALLOWED_SORT_FIELDS = Set.of("code", "name", "createdAt", "updatedAt");

    private final ChecklistRepository repository;
    private final ChecklistParameterRepository parameterLinkRepository;
    private final AuditService auditService;
    private final Clock utcClock;

    public ChecklistService(
            ChecklistRepository repository,
            ChecklistParameterRepository parameterLinkRepository,
            AuditService auditService,
            ObjectProvider<Clock> utcClockProvider) {
        this.repository = repository;
        this.parameterLinkRepository = parameterLinkRepository;
        this.auditService = auditService;
        this.utcClock = utcClockProvider.getIfAvailable(Clock::systemUTC);
    }

    @Transactional(readOnly = true)
    public PageQuery.PageResult<ChecklistResponse> list(Integer page, Integer size, String sort, Boolean active, String q) {
        PageQuery pageQuery = MasterDataQuerySupport.buildPageQuery(page, size, sort, ALLOWED_SORT_FIELDS);
        PageQuery.PageResult<ChecklistRecord> result = repository.findPage(pageQuery, active, q);
        return new PageQuery.PageResult<>(
                result.items().stream().map(ChecklistService::toResponse).toList(),
                result.page(),
                result.size(),
                result.totalElements(),
                result.totalPages());
    }

    @Transactional(readOnly = true)
    public ChecklistDetailResponse getById(UUID id) {
        ChecklistRecord record = repository.findById(id)
                .orElseThrow(() -> MasterDataErrors.notFound("Checklist", id));
        List<ChecklistParameterResponse> parameters = parameterLinkRepository.findByChecklistId(id).stream()
                .map(ChecklistService::toParameterResponse)
                .toList();
        return new ChecklistDetailResponse(
                record.id(),
                record.code(),
                record.name(),
                record.description(),
                record.active(),
                record.usageCount(),
                record.parameterCount(),
                parameters,
                record.createdAt(),
                record.updatedAt());
    }

    @Transactional
    public ChecklistResponse create(ChecklistCreateRequest request) {
        String code = MasterDataQuerySupport.normalize(request.code());
        String name = MasterDataQuerySupport.normalize(request.name());
        String description = normalizeOptional(request.description());
        if (repository.existsByCodeIgnoreCase(code)) {
            throw MasterDataErrors.duplicateCode("Checklist", code);
        }
        Instant now = Instant.now(utcClock);
        UUID id = UUID.randomUUID();
        ChecklistRecord created;
        try {
            created = repository.insert(id, code, name, description, now);
        } catch (DuplicateKeyException ex) {
            throw MasterDataErrors.duplicateCode("Checklist", code);
        }
        MasterDataAuditSupport.recordCreate(auditService, ENTITY_TYPE, id, auditState(created));
        return toResponse(created);
    }

    @Transactional
    public ChecklistResponse update(UUID id, ChecklistUpdateRequest request) {
        ChecklistRecord existing = repository.findById(id)
                .orElseThrow(() -> MasterDataErrors.notFound("Checklist", id));
        String name = MasterDataQuerySupport.normalize(request.name());
        String description = normalizeOptional(request.description());
        Instant now = Instant.now(utcClock);
        ChecklistRecord updated = repository.update(id, name, description, now);
        MasterDataAuditSupport.recordUpdate(auditService, ENTITY_TYPE, id, auditState(existing), auditState(updated));
        return toResponse(updated);
    }

    @Transactional
    public ChecklistResponse updateStatus(UUID id, boolean active, String reason) {
        ChecklistRecord existing = repository.findById(id)
                .orElseThrow(() -> MasterDataErrors.notFound("Checklist", id));
        if (existing.active() == active) {
            return toResponse(existing);
        }
        Instant now = Instant.now(utcClock);
        ChecklistRecord updated = repository.updateActive(id, active, now);
        MasterDataAuditSupport.recordStatusChange(
                auditService, ENTITY_TYPE, id, auditState(existing), auditState(updated), reason);
        return toResponse(updated);
    }

    static ChecklistParameterResponse toParameterResponse(ChecklistParameterRecord record) {
        return new ChecklistParameterResponse(
                record.parameterId(),
                record.code(),
                record.name(),
                record.kind(),
                record.dataType(),
                record.unit(),
                record.position(),
                record.active());
    }

    private static String normalizeOptional(String value) {
        String trimmed = MasterDataQuerySupport.normalize(value);
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static Map<String, Object> auditState(ChecklistRecord record) {
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("code", record.code());
        state.put("name", record.name());
        state.put("description", record.description());
        state.put("active", record.active());
        return state;
    }

    private static ChecklistResponse toResponse(ChecklistRecord record) {
        return new ChecklistResponse(
                record.id(),
                record.code(),
                record.name(),
                record.description(),
                record.active(),
                record.usageCount(),
                record.parameterCount(),
                record.createdAt(),
                record.updatedAt());
    }
}
