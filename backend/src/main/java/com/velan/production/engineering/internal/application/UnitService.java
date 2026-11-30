package com.velan.production.engineering.internal.application;

import com.velan.production.engineering.api.UnitResponse;
import com.velan.production.engineering.internal.domain.UnitRecord;
import com.velan.production.engineering.internal.domain.UnitRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.audit.MasterDataAuditSupport;
import com.velan.production.shared.error.MasterDataErrors;
import com.velan.production.shared.persistence.MasterDataQuerySupport;
import com.velan.production.shared.persistence.PageQuery;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UnitService {

    private static final String ENTITY_TYPE = "UNIT";
    private static final Set<String> ALLOWED_SORT_FIELDS = Set.of("code", "name", "createdAt", "updatedAt");

    private final UnitRepository repository;
    private final AuditService auditService;
    private final Clock utcClock;

    public UnitService(
            UnitRepository repository,
            AuditService auditService,
            ObjectProvider<Clock> utcClockProvider) {
        this.repository = repository;
        this.auditService = auditService;
        this.utcClock = utcClockProvider.getIfAvailable(Clock::systemUTC);
    }

    @Transactional(readOnly = true)
    public PageQuery.PageResult<UnitResponse> list(Integer page, Integer size, String sort, Boolean active, String q) {
        PageQuery pageQuery = MasterDataQuerySupport.buildPageQuery(page, size, sort, ALLOWED_SORT_FIELDS);
        PageQuery.PageResult<UnitRecord> result = repository.findPage(pageQuery, active, q);
        return new PageQuery.PageResult<>(
                result.items().stream().map(UnitService::toResponse).toList(),
                result.page(),
                result.size(),
                result.totalElements(),
                result.totalPages());
    }

    @Transactional(readOnly = true)
    public UnitResponse getById(UUID id) {
        UnitRecord record = repository.findById(id)
                .orElseThrow(() -> MasterDataErrors.notFound("Unit", id));
        return toResponse(record);
    }

    @Transactional
    public UnitResponse create(String rawCode, String rawName) {
        String code = MasterDataQuerySupport.normalize(rawCode);
        String name = MasterDataQuerySupport.normalize(rawName);
        if (repository.existsByCode(code)) {
            throw MasterDataErrors.duplicateCode("Unit", code);
        }
        Instant now = Instant.now(utcClock);
        UUID id = UUID.randomUUID();
        UnitRecord created;
        try {
            created = repository.insert(id, code, name, now);
        } catch (DuplicateKeyException ex) {
            throw MasterDataErrors.duplicateCode("Unit", code);
        }
        MasterDataAuditSupport.recordCreate(auditService, ENTITY_TYPE, id, auditState(created));
        return toResponse(created);
    }

    @Transactional
    public UnitResponse updateName(UUID id, String rawName) {
        UnitRecord existing = repository.findById(id)
                .orElseThrow(() -> MasterDataErrors.notFound("Unit", id));
        String name = MasterDataQuerySupport.normalize(rawName);
        Instant now = Instant.now(utcClock);
        UnitRecord updated = repository.updateName(id, name, now);
        MasterDataAuditSupport.recordUpdate(auditService, ENTITY_TYPE, id, auditState(existing), auditState(updated));
        return toResponse(updated);
    }

    @Transactional
    public UnitResponse updateStatus(UUID id, boolean active, String reason) {
        UnitRecord existing = repository.findById(id)
                .orElseThrow(() -> MasterDataErrors.notFound("Unit", id));
        if (existing.active() == active) {
            return toResponse(existing);
        }
        Instant now = Instant.now(utcClock);
        UnitRecord updated = repository.updateActive(id, active, now);
        MasterDataAuditSupport.recordStatusChange(
                auditService,
                ENTITY_TYPE,
                id,
                auditState(existing),
                auditState(updated),
                reason);
        return toResponse(updated);
    }

    private static Map<String, Object> auditState(UnitRecord record) {
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("code", record.code());
        state.put("name", record.name());
        state.put("active", record.active());
        return state;
    }

    private static UnitResponse toResponse(UnitRecord record) {
        return new UnitResponse(
                record.id(),
                record.code(),
                record.name(),
                record.active(),
                record.usageCount(),
                record.createdAt(),
                record.updatedAt());
    }
}
