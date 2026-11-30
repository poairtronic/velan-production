package com.velan.production.vendor.internal.application;

import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.audit.MasterDataAuditSupport;
import com.velan.production.shared.error.MasterDataErrors;
import com.velan.production.shared.persistence.MasterDataQuerySupport;
import com.velan.production.shared.persistence.PageQuery;
import com.velan.production.vendor.api.VendorCreateRequest;
import com.velan.production.vendor.api.VendorResponse;
import com.velan.production.vendor.api.VendorUpdateRequest;
import com.velan.production.vendor.internal.domain.VendorRecord;
import com.velan.production.vendor.internal.domain.VendorRepository;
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
public class VendorService {

    private static final String ENTITY_TYPE = "VENDOR";
    private static final Set<String> ALLOWED_SORT_FIELDS = Set.of("code", "name", "createdAt", "updatedAt");

    private final VendorRepository repository;
    private final AuditService auditService;
    private final Clock utcClock;

    public VendorService(
            VendorRepository repository,
            AuditService auditService,
            ObjectProvider<Clock> utcClockProvider) {
        this.repository = repository;
        this.auditService = auditService;
        this.utcClock = utcClockProvider.getIfAvailable(Clock::systemUTC);
    }

    @Transactional(readOnly = true)
    public PageQuery.PageResult<VendorResponse> list(Integer page, Integer size, String sort, Boolean active, String q) {
        PageQuery pageQuery = MasterDataQuerySupport.buildPageQuery(page, size, sort, ALLOWED_SORT_FIELDS);
        PageQuery.PageResult<VendorRecord> result = repository.findPage(pageQuery, active, q);
        return new PageQuery.PageResult<>(
                result.items().stream().map(VendorService::toResponse).toList(),
                result.page(),
                result.size(),
                result.totalElements(),
                result.totalPages());
    }

    @Transactional(readOnly = true)
    public VendorResponse getById(UUID id) {
        VendorRecord record = repository.findById(id)
                .orElseThrow(() -> MasterDataErrors.notFound("Vendor", id));
        return toResponse(record);
    }

    @Transactional
    public VendorResponse create(VendorCreateRequest request) {
        String code = MasterDataQuerySupport.normalize(request.code());
        String name = MasterDataQuerySupport.normalize(request.name());
        if (repository.existsByCodeIgnoreCase(code)) {
            throw MasterDataErrors.duplicateCode("Vendor", code);
        }
        Instant now = Instant.now(utcClock);
        UUID id = UUID.randomUUID();
        VendorRecord created;
        try {
            created = repository.insert(id, code, name, now);
        } catch (DuplicateKeyException ex) {
            throw MasterDataErrors.duplicateCode("Vendor", code);
        }
        MasterDataAuditSupport.recordCreate(auditService, ENTITY_TYPE, id, auditState(created));
        return toResponse(created);
    }

    @Transactional
    public VendorResponse updateName(UUID id, VendorUpdateRequest request) {
        VendorRecord existing = repository.findById(id)
                .orElseThrow(() -> MasterDataErrors.notFound("Vendor", id));
        String name = MasterDataQuerySupport.normalize(request.name());
        Instant now = Instant.now(utcClock);
        VendorRecord updated = repository.updateName(id, name, now);
        MasterDataAuditSupport.recordUpdate(auditService, ENTITY_TYPE, id, auditState(existing), auditState(updated));
        return toResponse(updated);
    }

    @Transactional
    public VendorResponse updateStatus(UUID id, boolean active, String reason) {
        VendorRecord existing = repository.findById(id)
                .orElseThrow(() -> MasterDataErrors.notFound("Vendor", id));
        if (existing.active() == active) {
            return toResponse(existing);
        }
        Instant now = Instant.now(utcClock);
        VendorRecord updated = repository.updateActive(id, active, now);
        MasterDataAuditSupport.recordStatusChange(
                auditService, ENTITY_TYPE, id, auditState(existing), auditState(updated), reason);
        return toResponse(updated);
    }

    private static Map<String, Object> auditState(VendorRecord record) {
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("code", record.code());
        state.put("name", record.name());
        state.put("active", record.active());
        return state;
    }

    private static VendorResponse toResponse(VendorRecord record) {
        return new VendorResponse(
                record.id(),
                record.code(),
                record.name(),
                record.active(),
                record.usageCount(),
                record.createdAt(),
                record.updatedAt());
    }
}
