package com.velan.production.iam.internal.application;

import com.velan.production.iam.api.SectionResponse;
import com.velan.production.iam.internal.domain.SectionRecord;
import com.velan.production.iam.internal.domain.SectionRepository;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditDiff;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.cache.CacheInvalidator;
import com.velan.production.shared.cache.CacheNames;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ErrorCode;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.error.ValidationException;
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
public class SectionService {

    private static final String ENTITY_TYPE = "SECTION";
    private static final Set<String> ALLOWED_SORT_FIELDS = Set.of("code", "name", "createdAt", "updatedAt");

    private final SectionRepository repository;
    private final AuditService auditService;
    private final CacheInvalidator cacheInvalidator;
    private final Clock utcClock;

    public SectionService(
            SectionRepository repository,
            AuditService auditService,
            CacheInvalidator cacheInvalidator,
            ObjectProvider<Clock> utcClockProvider) {
        this.repository = repository;
        this.auditService = auditService;
        this.cacheInvalidator = cacheInvalidator;
        this.utcClock = utcClockProvider.getIfAvailable(Clock::systemUTC);
    }

    @Transactional(readOnly = true)
    public PageQuery.PageResult<SectionResponse> list(Integer page, Integer size, String sort, Boolean active, String q) {
        PageQuery pageQuery = buildPageQuery(page, size, sort);
        PageQuery.PageResult<SectionRecord> result = repository.findPage(pageQuery, active, q);
        return new PageQuery.PageResult<>(
                result.items().stream().map(SectionService::toResponse).toList(),
                result.page(),
                result.size(),
                result.totalElements(),
                result.totalPages());
    }

    @Transactional(readOnly = true)
    public SectionResponse getById(UUID id) {
        SectionRecord record = repository.findById(id)
                .orElseThrow(() -> new NotFoundException("Section not found"));
        return toResponse(record);
    }

    @Transactional
    public SectionResponse create(String rawCode, String rawName) {
        String code = normalize(rawCode);
        String name = normalize(rawName);
        if (repository.existsByCode(code, null)) {
            throw new ConflictException(ErrorCode.ERR_CONFLICT, "Section code already exists");
        }
        Instant now = Instant.now(utcClock);
        UUID id = UUID.randomUUID();
        SectionRecord created;
        try {
            created = repository.insert(id, code, name, now);
        } catch (DuplicateKeyException ex) {
            throw new ConflictException(ErrorCode.ERR_CONFLICT, "Section code already exists");
        }
        cacheInvalidator.evictAfterCommit(CacheNames.SECTIONS, id);
        AuditDiff.DiffResult diff = AuditDiff.of(null, auditState(created));
        auditService.record(AuditEvent.of(
                AuditAction.CREATE,
                ENTITY_TYPE,
                id.toString(),
                null,
                diff.oldValue(),
                diff.newValue(),
                null));
        return toResponse(created);
    }

    @Transactional
    public SectionResponse update(UUID id, String rawCode, String rawName) {
        SectionRecord existing = repository.findById(id)
                .orElseThrow(() -> new NotFoundException("Section not found"));
        String code = normalize(rawCode);
        String name = normalize(rawName);
        if (repository.existsByCode(code, id)) {
            throw new ConflictException(ErrorCode.ERR_CONFLICT, "Section code already exists");
        }
        Instant now = Instant.now(utcClock);
        SectionRecord updated;
        try {
            updated = repository.update(id, code, name, now);
        } catch (DuplicateKeyException ex) {
            throw new ConflictException(ErrorCode.ERR_CONFLICT, "Section code already exists");
        }
        cacheInvalidator.evictAfterCommit(CacheNames.SECTIONS, id);
        AuditDiff.DiffResult diff = AuditDiff.of(auditState(existing), auditState(updated));
        if (!diff.newValue().isEmpty()) {
            auditService.record(AuditEvent.of(
                    AuditAction.UPDATE,
                    ENTITY_TYPE,
                    id.toString(),
                    null,
                    diff.oldValue(),
                    diff.newValue(),
                    null));
        }
        return toResponse(updated);
    }

    @Transactional
    public SectionResponse updateStatus(UUID id, boolean active, String reason) {
        SectionRecord existing = repository.findById(id)
                .orElseThrow(() -> new NotFoundException("Section not found"));
        if (existing.active() == active) {
            return toResponse(existing);
        }
        if (!active) {
            SectionRepository.SectionBlockingCounts counts = repository.countBlockingReferences(id);
            if (counts.hasBlockers()) {
                throw new ConflictException(
                        ErrorCode.ERR_CONFLICT,
                        "Cannot deactivate section: "
                                + counts.activeUsers() + " active user(s), "
                                + counts.activeOperations() + " active operation(s), "
                                + counts.activeMachines() + " active machine(s)");
            }
        }
        Instant now = Instant.now(utcClock);
        SectionRecord updated = repository.updateActive(id, active, now);
        cacheInvalidator.evictAfterCommit(CacheNames.SECTIONS, id);
        AuditDiff.DiffResult diff = AuditDiff.of(auditState(existing), auditState(updated));
        auditService.record(AuditEvent.of(
                AuditAction.STATUS_CHANGE,
                ENTITY_TYPE,
                id.toString(),
                null,
                diff.oldValue(),
                diff.newValue(),
                reason));
        return toResponse(updated);
    }

    private static PageQuery buildPageQuery(Integer page, Integer size, String sort) {
        try {
            PageQuery pq = PageQuery.of(page, size, sort);
            pq.validateSort(ALLOWED_SORT_FIELDS);
            return pq;
        } catch (IllegalArgumentException ex) {
            throw new ValidationException(ex.getMessage());
        }
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim();
    }

    private static Map<String, Object> auditState(SectionRecord record) {
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("code", record.code());
        state.put("name", record.name());
        state.put("active", record.active());
        return state;
    }

    private static SectionResponse toResponse(SectionRecord record) {
        return new SectionResponse(
                record.id(),
                record.code(),
                record.name(),
                record.active(),
                record.createdAt(),
                record.updatedAt());
    }
}
