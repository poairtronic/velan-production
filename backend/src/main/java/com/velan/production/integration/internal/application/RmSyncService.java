package com.velan.production.integration.internal.application;

import com.velan.production.integration.api.IntegrationResult;
import com.velan.production.integration.api.RmScPollCompletedEvent;
import com.velan.production.integration.api.RmVendorDcPollCompletedEvent;
import com.velan.production.integration.api.domain.RmConnectorMode;
import com.velan.production.integration.internal.domain.RmEntityType;
import com.velan.production.integration.internal.domain.RmMappedItem;
import com.velan.production.integration.internal.domain.RmSyncCursorRepository;
import com.velan.production.integration.internal.domain.RmSyncHistoryRepository;
import com.velan.production.integration.internal.domain.RmSyncOutcome;
import com.velan.production.integration.internal.domain.RmSyncRun;
import com.velan.production.integration.internal.domain.RmSyncStatus;
import com.velan.production.integration.internal.domain.RmSyncTriggerType;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.SimpleLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

/**
 * Orchestrates RM polling across all four entity types with ShedLock + local lock protection,
 * executing HTTP fetches strictly outside database transactions.
 */
@Service
public class RmSyncService {

    private static final Logger log = LoggerFactory.getLogger(RmSyncService.class);
    static final String LOCK_NAME = "rmSyncPoll";
    private static final Duration LOCK_AT_MOST_FOR = Duration.ofMinutes(10);

    public record RmSyncExecutionResult(
            RmSyncOutcome outcome,
            Map<RmEntityType, RmSyncStatus> entityStatuses,
            String message,
            List<RmScPollCompletedEvent.AutoImportFailure> autoImportFailures) {

        public RmSyncExecutionResult {
            autoImportFailures = autoImportFailures == null ? List.of() : List.copyOf(autoImportFailures);
        }

        public RmSyncExecutionResult(
                RmSyncOutcome outcome,
                Map<RmEntityType, RmSyncStatus> entityStatuses,
                String message) {
            this(outcome, entityStatuses, message, List.of());
        }
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate jdbcTemplate;

    @org.springframework.beans.factory.annotation.Value("${app.integration.rm.poll-legacy-entities:false}")
    private boolean pollLegacyEntities;

    private final RmLiveFetchPort liveFetchPort;
    private final RmInboxService inboxService;
    private final RmSyncCursorRepository cursorRepository;
    private final RmSyncHistoryRepository historyRepository;
    private final LockProvider lockProvider;
    private final Clock clock;
    private final ApplicationEventPublisher eventPublisher;
    private final ReentrantLock localLock = new ReentrantLock();

    public RmSyncService(
            RmLiveFetchPort liveFetchPort,
            RmInboxService inboxService,
            RmSyncCursorRepository cursorRepository,
            RmSyncHistoryRepository historyRepository,
            ObjectProvider<LockProvider> lockProvider,
            ObjectProvider<Clock> clockProvider) {
        this(liveFetchPort, inboxService, cursorRepository, historyRepository, lockProvider, clockProvider, null);
    }

    @Autowired
    public RmSyncService(
            RmLiveFetchPort liveFetchPort,
            RmInboxService inboxService,
            RmSyncCursorRepository cursorRepository,
            RmSyncHistoryRepository historyRepository,
            ObjectProvider<LockProvider> lockProvider,
            ObjectProvider<Clock> clockProvider,
            ObjectProvider<ApplicationEventPublisher> eventPublisherProvider) {
        this.liveFetchPort = Objects.requireNonNull(liveFetchPort, "liveFetchPort must not be null");
        this.inboxService = Objects.requireNonNull(inboxService, "inboxService must not be null");
        this.cursorRepository = Objects.requireNonNull(cursorRepository, "cursorRepository must not be null");
        this.historyRepository = Objects.requireNonNull(historyRepository, "historyRepository must not be null");
        this.lockProvider = lockProvider.getIfAvailable(() -> cfg -> Optional.of(() -> {}));
        this.clock = clockProvider.getIfAvailable(Clock::systemUTC);
        this.eventPublisher = eventPublisherProvider != null ? eventPublisherProvider.getIfAvailable() : null;
    }

    public RmSyncExecutionResult runSync(RmSyncTriggerType triggerType, UUID triggeredByUserId) {
        return runSync(triggerType, triggeredByUserId, EnumSet.allOf(RmEntityType.class));
    }

    public RmSyncExecutionResult runSync(
            RmSyncTriggerType triggerType,
            UUID triggeredByUserId,
            Set<RmEntityType> entityFilter) {
        Objects.requireNonNull(triggerType, "triggerType must not be null");
        Set<RmEntityType> targets = (entityFilter == null || entityFilter.isEmpty())
                ? EnumSet.allOf(RmEntityType.class)
                : EnumSet.copyOf(entityFilter);
        if (liveFetchPort.effectiveMode() != RmConnectorMode.LIVE) {
            return new RmSyncExecutionResult(
                    RmSyncOutcome.SKIPPED_NOT_LIVE,
                    Map.of(),
                    "RM sync skipped because mode is " + liveFetchPort.effectiveMode());
        }

        if (!localLock.tryLock()) {
            return new RmSyncExecutionResult(
                    RmSyncOutcome.ALREADY_RUNNING,
                    Map.of(),
                    "RM sync is already running");
        }

        Optional<SimpleLock> distributedLock = Optional.empty();
        EntitySyncOutcome scOutcome = null;
        EntitySyncOutcome vendorDcOutcome = null;
        Map<RmEntityType, RmSyncStatus> statuses = new EnumMap<>(RmEntityType.class);
        List<RmScPollCompletedEvent.AutoImportFailure> autoImportFailures = new java.util.concurrent.CopyOnWriteArrayList<>();
        try {
            distributedLock = lockProvider.lock(
                    new LockConfiguration(clock.instant(), LOCK_NAME, LOCK_AT_MOST_FOR, Duration.ZERO));
            if (distributedLock.isEmpty()) {
                return new RmSyncExecutionResult(
                        RmSyncOutcome.ALREADY_RUNNING,
                        Map.of(),
                        "RM sync is already running on another instance");
            }

            for (RmEntityType entityType : targets) {
                if (!pollLegacyEntities
                        && (entityType == RmEntityType.VENDOR_DC || entityType == RmEntityType.ECR_ISSUE)) {
                    log.debug("Skipping {} sync because app.integration.rm.poll-legacy-entities=false", entityType);
                    continue;
                }
                EntitySyncOutcome outcome = syncEntity(entityType, triggerType, triggeredByUserId);
                statuses.put(entityType, outcome.status());
                if (entityType == RmEntityType.SC) {
                    scOutcome = outcome;
                } else if (entityType == RmEntityType.VENDOR_DC) {
                    vendorDcOutcome = outcome;
                }
            }
        } finally {
            distributedLock.ifPresent(lock -> lock.unlock());
            localLock.unlock();
        }
        if (scOutcome != null && !scOutcome.skippedItems().isEmpty()) {
            autoImportFailures.addAll(scOutcome.skippedItems());
        }
        if (scOutcome != null && scOutcome.status() == RmSyncStatus.SUCCESS && eventPublisher != null) {
            eventPublisher.publishEvent(new RmScPollCompletedEvent(
                    scOutcome.startedAt(),
                    scOutcome.finishedAt(),
                    scOutcome.fullSnapshot(),
                    scOutcome.seenRmScIds(),
                    List.of(),
                    autoImportFailures));
        }
        if (vendorDcOutcome != null && vendorDcOutcome.status() == RmSyncStatus.SUCCESS && eventPublisher != null) {
            eventPublisher.publishEvent(new RmVendorDcPollCompletedEvent(
                    vendorDcOutcome.startedAt(),
                    vendorDcOutcome.finishedAt()));
        }
        if (!autoImportFailures.isEmpty()) {
            String summary = autoImportFailures.stream()
                    .map(f -> (f.scNumber() != null ? f.scNumber() : f.rmScId()) + ": " + f.reason())
                    .collect(java.util.stream.Collectors.joining("; "));
            return new RmSyncExecutionResult(
                    RmSyncOutcome.PARTIAL_FAILURE,
                    Map.copyOf(statuses),
                    "RM sync completed with auto-import failure(s): " + summary,
                    autoImportFailures);
        }
        return new RmSyncExecutionResult(RmSyncOutcome.COMPLETED, Map.copyOf(statuses), "RM sync completed");
    }

    private EntitySyncOutcome syncEntity(
            RmEntityType entityType,
            RmSyncTriggerType triggerType,
            UUID triggeredByUserId) {
        Instant startedAt = clock.instant();
        Instant cursorBefore = cursorRepository.findByEntityType(entityType)
                .map(c -> c.lastCursor())
                .orElse(null);

        RmSyncRun run = RmSyncRun.start(
                UUID.randomUUID(),
                "RM_POLL_" + entityType.name(),
                startedAt,
                cursorBefore,
                triggerType,
                triggeredByUserId,
                null);
        historyRepository.insertStarted(run);

        int readCount = 0;
        int writtenCount = 0;
        List<String> seenRmScIds = List.of();
        List<RmScPollCompletedEvent.AutoImportFailure> skippedItems = List.of();
        boolean fullSnapshot = false;
        try {
            switch (entityType) {
                case SC -> {
                    IntegrationResult<RmLiveFetchPort.RmSizeCardSnapshot> res =
                            liveFetchPort.fetchSizeCardsSnapshot();
                    if (!res.isAvailable()) {
                        return new EntitySyncOutcome(failRun(run, startedAt, 0, 0, res.message()), startedAt, clock.instant(), List.of(), false, List.of());
                    }
                    RmLiveFetchPort.RmSizeCardSnapshot snapshot = res.data();
                    readCount = snapshot.items().size();
                    seenRmScIds = snapshot.seenRmScIds();
                    skippedItems = snapshot.skippedItems();
                    fullSnapshot = snapshot.fullSnapshot();
                    writtenCount = inboxService.upsertSizeCardsBatch(snapshot.items());
                }
                case MATERIAL_ISSUE -> {
                    IntegrationResult<List<RmMappedItem<com.velan.production.integration.api.MaterialIssueNotice>>> res =
                            liveFetchPort.fetchMaterialIssues();
                    if (!res.isAvailable()) {
                        return new EntitySyncOutcome(failRun(run, startedAt, 0, 0, res.message()), startedAt, clock.instant(), List.of(), false, List.of());
                    }
                    readCount = res.data().size();
                    writtenCount = inboxService.upsertMaterialIssuesBatch(res.data());
                    syncMaterialQuantitiesToProducts(res.data());
                }
                case VENDOR_DC -> {
                    IntegrationResult<List<RmMappedItem<com.velan.production.integration.api.VendorReturnNotice>>> res =
                            liveFetchPort.fetchVendorReturns();
                    if (!res.isAvailable()) {
                        return new EntitySyncOutcome(failRun(run, startedAt, 0, 0, res.message()), startedAt, clock.instant(), List.of(), false, List.of());
                    }
                    readCount = res.data().size();
                    writtenCount = inboxService.upsertVendorDcsBatch(res.data());
                }
                case ECR_ISSUE -> {
                    IntegrationResult<List<RmMappedItem<com.velan.production.integration.api.EcrReplacementIssueNotice>>> res =
                            liveFetchPort.fetchEcrIssues();
                    if (!res.isAvailable()) {
                        return new EntitySyncOutcome(failRun(run, startedAt, 0, 0, res.message()), startedAt, clock.instant(), List.of(), false, List.of());
                    }
                    readCount = res.data().size();
                    writtenCount = inboxService.upsertEcrIssuesBatch(res.data());
                }
            }

            Instant finishedAt = clock.instant();
            long durationMs = Math.max(0L, Duration.between(startedAt, finishedAt).toMillis());
            cursorRepository.upsertSuccess(entityType, startedAt, finishedAt, fullSnapshot);
            historyRepository.updateFinished(
                    run.completeSuccess(finishedAt, readCount, writtenCount, startedAt, durationMs));
            return new EntitySyncOutcome(RmSyncStatus.SUCCESS, startedAt, finishedAt, seenRmScIds, fullSnapshot, skippedItems);
        } catch (Exception ex) {
            log.error("RM sync failed for {}: {}", entityType, ex.getMessage());
            return new EntitySyncOutcome(failRun(run, startedAt, readCount, writtenCount, ex.getMessage()), startedAt, clock.instant(), List.of(), false, List.of());
        }
    }

    private record EntitySyncOutcome(
            RmSyncStatus status,
            Instant startedAt,
            Instant finishedAt,
            List<String> seenRmScIds,
            boolean fullSnapshot,
            List<RmScPollCompletedEvent.AutoImportFailure> skippedItems) {
    }

    private void syncMaterialQuantitiesToProducts(
            List<RmMappedItem<com.velan.production.integration.api.MaterialIssueNotice>> items) {
        if (jdbcTemplate == null || items == null || items.isEmpty()) {
            return;
        }
        Set<String> affectedRmScIds = new java.util.LinkedHashSet<>();
        for (RmMappedItem<com.velan.production.integration.api.MaterialIssueNotice> mapped : items) {
            com.velan.production.integration.api.MaterialIssueNotice m = mapped.dto();
            if (m.rmScId() == null || m.rmScId().isBlank() || m.rmItemId() == null || m.rmItemId().isBlank()) {
                continue;
            }
            try {
                boolean hasReq = m.requestedQty() != null && m.requestedQty().signum() > 0;
                boolean hasIssued = m.totalIssuedQty() != null && m.totalIssuedQty().signum() > 0;
                String status;
                if (hasReq && hasIssued && m.totalIssuedQty().compareTo(m.requestedQty()) >= 0) {
                    status = "ISSUED";
                } else if (hasIssued) {
                    status = "PARTIALLY_ISSUED";
                } else {
                    status = "NOT_ISSUED";
                }
                org.springframework.jdbc.core.namedparam.MapSqlParameterSource params =
                        new org.springframework.jdbc.core.namedparam.MapSqlParameterSource()
                                .addValue("rmScId", m.rmScId())
                                .addValue("rmItemId", m.rmItemId())
                                .addValue("issuedQty", m.totalIssuedQty())
                                .addValue("requestedQty", hasReq ? m.requestedQty() : null)
                                .addValue("status", status);
                int updated = jdbcTemplate.update("""
                        UPDATE sc_products sp
                        SET rm_issued_qty = :issuedQty,
                            rm_requested_qty = :requestedQty,
                            updated_at = NOW()
                        FROM sc_headers sh
                        WHERE sp.sc_id = sh.id
                          AND sh.rm_sc_ref = :rmScId
                          AND sp.rm_item_id = :rmItemId
                        """, params);
                jdbcTemplate.update("""
                        INSERT INTO sc_product_material (
                            id, sc_product_id, sc_id, status, source,
                            issued_qty, requested_qty, issued_at, last_checked_at,
                            version, created_at, updated_at
                        )
                        SELECT gen_random_uuid(), sp.id, sp.sc_id, :status, 'RM',
                               :issuedQty, :requestedQty,
                               CASE WHEN :status = 'ISSUED' THEN NOW() ELSE NULL END,
                               NOW(), 0, NOW(), NOW()
                        FROM sc_products sp
                        JOIN sc_headers sh ON sh.id = sp.sc_id
                        WHERE sh.rm_sc_ref = :rmScId
                          AND sp.rm_item_id = :rmItemId
                        ON CONFLICT (sc_product_id) DO UPDATE
                        SET status = EXCLUDED.status,
                            source = 'RM',
                            issued_qty = EXCLUDED.issued_qty,
                            requested_qty = EXCLUDED.requested_qty,
                            issued_at = CASE
                                WHEN EXCLUDED.status = 'ISSUED' THEN COALESCE(sc_product_material.issued_at, NOW())
                                ELSE NULL
                            END,
                            last_checked_at = NOW(),
                            version = sc_product_material.version + 1,
                            updated_at = NOW()
                        WHERE NOT (sc_product_material.source = 'MANUAL' AND sc_product_material.status = 'ISSUED')
                        """, params);
                if (updated > 0) {
                    affectedRmScIds.add(m.rmScId());
                }
            } catch (Exception ex) {
                log.warn("Failed to sync RM issued qty for rmScId={} rmItemId={}: {}",
                        m.rmScId(), m.rmItemId(), ex.getMessage());
            }
        }
        if (!affectedRmScIds.isEmpty() && eventPublisher != null) {
            eventPublisher.publishEvent(
                    new com.velan.production.integration.api.RmMaterialQuantitiesSyncedEvent(affectedRmScIds));
        }
    }

    private RmSyncStatus failRun(
            RmSyncRun run,
            Instant startedAt,
            int readCount,
            int writtenCount,
            String errorMessage) {
        Instant finishedAt = clock.instant();
        long durationMs = Math.max(0L, Duration.between(startedAt, finishedAt).toMillis());
        String safeMsg = (errorMessage == null || errorMessage.isBlank()) ? "RM sync failed" : errorMessage;
        historyRepository.updateFinished(
                run.completeFailed(finishedAt, readCount, writtenCount, safeMsg, durationMs));
        return RmSyncStatus.FAILED;
    }
}
