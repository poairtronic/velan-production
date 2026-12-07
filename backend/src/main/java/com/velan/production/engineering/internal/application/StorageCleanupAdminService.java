package com.velan.production.engineering.internal.application;

import com.velan.production.engineering.api.StorageCleanupDeadLetterResponse;
import com.velan.production.engineering.api.StorageCleanupStatusResponse;
import com.velan.production.engineering.internal.domain.StorageDeleteOutboxStore;
import com.velan.production.engineering.internal.domain.StorageDeleteOutboxStore.StorageDeleteOutboxEvent;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.persistence.PageQuery;
import com.velan.production.shared.storage.StorageProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class StorageCleanupAdminService {

    private static final int DEFAULT_PAGE_SIZE = 20;
    private static final int MAX_PAGE_SIZE = 100;
    private static final int MIN_REASON_LENGTH = 11;

    private final StorageDeleteOutboxStore store;
    private final StorageCleanupProperties cleanupProperties;
    private final StorageProperties storageProperties;
    private final Consumer<AuditEvent> auditRecorder;
    private final Clock clock;

    @Autowired
    public StorageCleanupAdminService(
            StorageDeleteOutboxStore store,
            StorageCleanupProperties cleanupProperties,
            StorageProperties storageProperties,
            AuditService auditService,
            ObjectProvider<Clock> clockProvider) {
        this(
                store,
                cleanupProperties,
                storageProperties,
                auditService::record,
                clockProvider != null ? clockProvider.getIfAvailable(Clock::systemUTC) : Clock.systemUTC());
    }

    StorageCleanupAdminService(
            StorageDeleteOutboxStore store,
            StorageCleanupProperties cleanupProperties,
            StorageProperties storageProperties,
            Consumer<AuditEvent> auditRecorder,
            Clock clock) {
        this.store = Objects.requireNonNull(store, "store must not be null");
        this.cleanupProperties = Objects.requireNonNull(cleanupProperties, "cleanupProperties must not be null");
        this.storageProperties = Objects.requireNonNull(storageProperties, "storageProperties must not be null");
        this.auditRecorder = Objects.requireNonNull(auditRecorder, "auditRecorder must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Transactional(readOnly = true)
    public StorageCleanupStatusResponse getStatus() {
        Map<String, Long> counts = store.countByStatus();
        Instant now = Instant.now(clock);
        Long oldestAgeSeconds = store.findOldestPendingCreatedAt()
                .map(createdAt -> Math.max(0L, Duration.between(createdAt, now).getSeconds()))
                .orElse(null);
        return new StorageCleanupStatusResponse(
                cleanupProperties.enabled(),
                storageProperties.type(),
                counts,
                oldestAgeSeconds);
    }

    @Transactional(readOnly = true)
    public PageQuery.PageResult<StorageCleanupDeadLetterResponse> listDeadLetters(Integer page, Integer size) {
        int safePage = page != null && page >= 0 ? page : 0;
        int safeSize = size != null && size >= 1 ? Math.min(size, MAX_PAGE_SIZE) : DEFAULT_PAGE_SIZE;
        int offset = safePage * safeSize;

        long total = store.countDeadLetters();
        List<StorageCleanupDeadLetterResponse> items = total == 0
                ? List.of()
                : store.listDeadLetters(offset, safeSize).stream()
                        .map(StorageCleanupAdminService::toDeadLetterResponse)
                        .toList();
        int totalPages = total == 0 ? 0 : (int) ((total + safeSize - 1) / safeSize);
        return new PageQuery.PageResult<>(items, safePage, safeSize, total, totalPages);
    }

    @Transactional
    public StorageCleanupDeadLetterResponse retryDeadLetter(UUID id, String reason) {
        if (reason == null || reason.trim().length() < MIN_REASON_LENGTH) {
            throw new ValidationException("Retry reason must be longer than 10 characters");
        }
        String trimmedReason = reason.trim();

        StorageDeleteOutboxEvent current = store.findById(id)
                .orElseThrow(() -> new NotFoundException("Storage cleanup outbox event not found: " + id));
        if (!"DEAD_LETTER".equals(current.status())) {
            throw new ConflictException(
                    "Only DEAD_LETTER storage cleanup events can be retried (current status: " + current.status() + ")");
        }

        Instant now = Instant.now(clock);
        store.resetDeadLetterForRetry(id, now);

        Map<String, Object> oldVal = new LinkedHashMap<>();
        oldVal.put("status", current.status());
        oldVal.put("attempts", current.attempts());
        oldVal.put("lastError", current.lastError() == null ? "" : current.lastError());

        Map<String, Object> newVal = new LinkedHashMap<>();
        newVal.put("status", "PENDING");
        newVal.put("attempts", 0);

        auditRecorder.accept(AuditEvent.of(
                AuditAction.STATUS_CHANGE,
                "OUTBOX_EVENT",
                id.toString(),
                current.scId(),
                oldVal,
                newVal,
                trimmedReason));

        return new StorageCleanupDeadLetterResponse(
                current.id(),
                current.aggregateId(),
                "PENDING",
                0,
                null,
                current.createdAt(),
                current.scId());
    }

    private static StorageCleanupDeadLetterResponse toDeadLetterResponse(StorageDeleteOutboxEvent e) {
        return new StorageCleanupDeadLetterResponse(
                e.id(),
                e.aggregateId(),
                e.status(),
                e.attempts(),
                e.lastError(),
                e.createdAt(),
                e.scId());
    }
}
