package com.velan.production.order.internal.application;

import com.velan.production.integration.api.RmMappingIssue;
import com.velan.production.integration.api.RmScContractDtos.RmScContractPayload;
import com.velan.production.integration.api.RmScInboxPort;
import com.velan.production.integration.api.RmScInboxPort.RmIntakeConfig;
import com.velan.production.integration.api.RmScInboxPort.RmPendingScEvent;
import com.velan.production.integration.api.RmScInboxPort.RmScMappingResult;
import com.velan.production.integration.api.RmScInboxPort.RmScSyncCursorState;
import com.velan.production.integration.api.domain.RmScStatus;
import com.velan.production.order.internal.application.RmIntakeRepository.RmIntakeAttentionInsert;
import com.velan.production.order.internal.application.RmIntakeRepository.RmScRegistryEntry;
import com.velan.production.order.internal.application.RmIntakeRepository.RmScRegistryUpsert;
import com.velan.production.order.internal.application.RmIntakeRetryPolicy.RetryDecision;
import com.velan.production.order.internal.application.RmIntakeValidator.ExpandedLine;
import com.velan.production.order.internal.application.RmIntakeValidator.ValidationFlag;
import com.velan.production.order.internal.application.RmIntakeValidator.ValidationResult;
import com.velan.production.order.internal.application.RmProductResolver.PreflightCheckResult;
import com.velan.production.order.internal.application.RmProductResolver.RmIntakeFlaggedException;
import com.velan.production.order.internal.domain.CycleMode;
import com.velan.production.order.internal.domain.IntakeConstraints;
import com.velan.production.order.internal.domain.PostBaselineAction;
import com.velan.production.order.internal.domain.PurchaseOrder;
import com.velan.production.order.internal.domain.PurchaseOrderStatus;
import com.velan.production.order.internal.domain.RmAttentionFingerprint;
import com.velan.production.order.internal.domain.RmAttentionReasonCode;
import com.velan.production.order.internal.domain.RmAttentionSeverity;
import com.velan.production.order.internal.domain.RevisionOutcome;
import com.velan.production.order.internal.domain.SingleScOutcome;
import com.velan.production.order.internal.domain.SizeCardHeader;
import com.velan.production.order.internal.domain.SizeCardProduct;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditDiff;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Processes batches of {@code PENDING} RM Size Card inbox events into {@code rm_sc_registry},
 * {@code rm_intake_attention}, {@code purchase_orders}, {@code sc_headers}, and {@code sc_products}.
 */
@Service
public class RmScIntakeService {

    private static final Logger log = LoggerFactory.getLogger(RmScIntakeService.class);
    static final String AUTO_RESOLVE_NOTE = "auto-resolved: Size Card imported";

    public record IntakeBatchReport(
            CycleMode cycleMode,
            int loadedEvents,
            int baselineRegistered,
            int createdSizeCards,
            int registryOnlyUpdated,
            int flaggedEvents,
            int failedRetriesScheduled,
            int failedTerminally,
            boolean stoppedByTimeBudget) {
    }

    private final RmScInboxPort inboxPort;
    private final RmIntakeRepository intakeRepository;
    private final OrderRepository orderRepository;
    private final RmIntakeValidator validator;
    private final RmProductResolver productResolver;
    private final RmScRevisionService revisionService;
    private final AuditService auditService;
    private final TransactionTemplate transactionTemplate;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public RmScIntakeService(
            RmScInboxPort inboxPort,
            RmIntakeRepository intakeRepository,
            OrderRepository orderRepository,
            RmIntakeValidator validator,
            RmProductResolver productResolver,
            AuditService auditService,
            ObjectProvider<TransactionTemplate> txTemplateProvider,
            ObjectProvider<ObjectMapper> objectMapperProvider,
            ObjectProvider<Clock> clockProvider) {
        this(inboxPort, intakeRepository, orderRepository, validator, productResolver, null,
                auditService, txTemplateProvider, objectMapperProvider, clockProvider);
    }

    @Autowired
    public RmScIntakeService(
            RmScInboxPort inboxPort,
            RmIntakeRepository intakeRepository,
            OrderRepository orderRepository,
            RmIntakeValidator validator,
            RmProductResolver productResolver,
            ObjectProvider<RmScRevisionService> revisionServiceProvider,
            AuditService auditService,
            ObjectProvider<TransactionTemplate> txTemplateProvider,
            ObjectProvider<ObjectMapper> objectMapperProvider,
            ObjectProvider<Clock> clockProvider) {
        this.inboxPort = Objects.requireNonNull(inboxPort, "inboxPort must not be null");
        this.intakeRepository = Objects.requireNonNull(intakeRepository, "intakeRepository must not be null");
        this.orderRepository = Objects.requireNonNull(orderRepository, "orderRepository must not be null");
        this.validator = Objects.requireNonNull(validator, "validator must not be null");
        this.productResolver = Objects.requireNonNull(productResolver, "productResolver must not be null");
        this.revisionService = revisionServiceProvider != null ? revisionServiceProvider.getIfAvailable() : null;
        this.auditService = Objects.requireNonNull(auditService, "auditService must not be null");
        this.transactionTemplate = txTemplateProvider != null ? txTemplateProvider.getIfAvailable() : null;
        this.objectMapper = objectMapperProvider != null
                ? objectMapperProvider.getIfAvailable(() -> JsonMapper.builder().build())
                : JsonMapper.builder().build();
        this.clock = clockProvider != null ? clockProvider.getIfAvailable(Clock::systemUTC) : Clock.systemUTC();
    }

    public IntakeBatchReport processOneBatch() {
        RmIntakeConfig config = inboxPort.getIntakeConfig();
        Instant cycleStart = clock.instant();

        RmScSyncCursorState cursorState = inboxPort.getSizeCardCursorState().orElse(null);
        CycleMode cycleMode = RmScIntakePlanner.decideCycleMode(cursorState);
        if (cycleMode == CycleMode.AWAIT_FULL_POLL) {
            return new IntakeBatchReport(cycleMode, 0, 0, 0, 0, 0, 0, 0, false);
        }

        List<RmPendingScEvent> pending = inboxPort.loadPendingSizeCardEvents(config.batchSize());
        if (pending.isEmpty()) {
            if (cycleMode == CycleMode.BASELINE) {
                executeInTx(() -> {
                    if (!inboxPort.hasMorePendingSizeCardEvents()) {
                        inboxPort.markBaselineCompletedIfPending(clock.instant());
                    }
                    return null;
                });
            }
            return new IntakeBatchReport(cycleMode, 0, 0, 0, 0, 0, 0, 0, false);
        }

        List<MappedEvent> mappedEvents = new ArrayList<>(pending.size());
        List<RmIntakeAttentionInsert> mappingAttention = new ArrayList<>();
        List<UUID> mappingIssueEventIds = new ArrayList<>();
        Instant now = clock.instant();

        for (RmPendingScEvent event : pending) {
            RmScMappingResult mapped = inboxPort.mapPendingSizeCardEvent(event, config.contractVersion());
            if (mapped.payload().isPresent() && mapped.issues().isEmpty()) {
                mappedEvents.add(new MappedEvent(event, mapped.payload().get()));
            } else {
                mappingIssueEventIds.add(event.id());
                for (RmMappingIssue issue : mapped.issues()) {
                    mappingAttention.add(toAttentionFromMappingIssue(issue, event.payloadHash(), now));
                }
            }
        }

        if (!mappingIssueEventIds.isEmpty()) {
            executeInTx(() -> {
                if (!mappingAttention.isEmpty()) {
                    intakeRepository.insertAttentionBatchIgnoreConflicts(mappingAttention);
                }
                inboxPort.markEventsConsumedBatch(mappingIssueEventIds, clock.instant());
                return null;
            });
        }

        if (cycleMode == CycleMode.BASELINE) {
            int baselineCount = executeBaselineBatch(mappedEvents);
            return new IntakeBatchReport(
                    cycleMode,
                    pending.size(),
                    baselineCount,
                    0,
                    0,
                    mappingIssueEventIds.size(),
                    0,
                    0,
                    false);
        }

        return executePostBaselineBatch(
                config,
                cycleStart,
                pending.size(),
                mappingIssueEventIds.size(),
                mappedEvents);
    }

    private int executeBaselineBatch(List<MappedEvent> mappedEvents) {
        return executeInTx(() -> {
            Instant now = clock.instant();
            if (!mappedEvents.isEmpty()) {
                List<RmScRegistryUpsert> upserts = new ArrayList<>(mappedEvents.size());
                List<UUID> eventIds = new ArrayList<>(mappedEvents.size());
                for (MappedEvent me : mappedEvents) {
                    RmScContractPayload p = me.payload();
                    RmScStatus status = RmScStatus.parseOrNull(p.status());
                    boolean isBaseline = status != null && RmScIntakePlanner.isBaselineEligible(status);
                    upserts.add(new RmScRegistryUpsert(
                            p.rmScId(),
                            p.scNumber(),
                            p.poNumber(),
                            p.status(),
                            p.version(),
                            p.updatedAt(),
                            isBaseline,
                            null,
                            me.event().payloadHash(),
                            now));
                    eventIds.add(me.event().id());
                }
                intakeRepository.upsertRegistryBatch(upserts);
                inboxPort.markEventsConsumedBatch(eventIds, now);
            }
            boolean hasMore = inboxPort.hasMorePendingSizeCardEvents();
            if (RmScIntakePlanner.shouldStampBaselineCompleted(hasMore)) {
                inboxPort.markBaselineCompletedIfPending(now);
            }
            return mappedEvents.size();
        });
    }

    private IntakeBatchReport executePostBaselineBatch(
            RmIntakeConfig config,
            Instant cycleStart,
            int totalLoaded,
            int mappingFlaggedCount,
            List<MappedEvent> mappedEvents) {
        if (mappedEvents.isEmpty()) {
            return new IntakeBatchReport(
                    CycleMode.POST_BASELINE, totalLoaded, 0, 0, 0, mappingFlaggedCount, 0, 0, false);
        }

        Set<String> rmScIds = new LinkedHashSet<>();
        for (MappedEvent me : mappedEvents) {
            rmScIds.add(me.payload().rmScId());
        }
        Map<String, RmScRegistryEntry> registryById = new LinkedHashMap<>(
                intakeRepository.findRegistryByRmScIds(rmScIds));
        Map<String, UUID> importedHeaderIdsByRmScId = new LinkedHashMap<>(
                orderRepository.findSizeCardIdsByRmScRefs(rmScIds));

        List<RmScRegistryUpsert> registryOnlyUpserts = new ArrayList<>();
        List<UUID> registryOnlyEventIds = new ArrayList<>();
        List<MappedEvent> autoCreateCandidates = new ArrayList<>();
        List<ImportedRevisionCandidate> revisionCandidates = new ArrayList<>();
        Instant now = clock.instant();

        for (MappedEvent me : mappedEvents) {
            RmScContractPayload p = me.payload();
            RmScStatus status = RmScStatus.parseOrNull(p.status());
            if (status == null) {
                autoCreateCandidates.add(me);
                continue;
            }
            RmScRegistryEntry existingReg = registryById.get(p.rmScId());
            UUID importedScId = existingReg != null && existingReg.importedScId() != null
                    ? existingReg.importedScId()
                    : importedHeaderIdsByRmScId.get(p.rmScId());
            boolean isBaselineEntry = existingReg != null && existingReg.isBaseline();

            PostBaselineAction action = RmScIntakePlanner.decidePostBaselineAction(
                    status, isBaselineEntry, importedScId);
            if (action == PostBaselineAction.AUTO_CREATE) {
                autoCreateCandidates.add(me);
            } else if (action == PostBaselineAction.ALREADY_IMPORTED_REGISTRY_ONLY && revisionService != null) {
                revisionCandidates.add(new ImportedRevisionCandidate(me, importedScId));
            } else {
                registryOnlyUpserts.add(new RmScRegistryUpsert(
                        p.rmScId(),
                        p.scNumber(),
                        p.poNumber(),
                        p.status(),
                        p.version(),
                        p.updatedAt(),
                        isBaselineEntry,
                        importedScId,
                        me.event().payloadHash(),
                        now));
                registryOnlyEventIds.add(me.event().id());
            }
        }

        if (!registryOnlyEventIds.isEmpty()) {
            executeInTx(() -> {
                intakeRepository.upsertRegistryBatch(registryOnlyUpserts);
                inboxPort.markEventsConsumedBatch(registryOnlyEventIds, clock.instant());
                return null;
            });
        }

        int createdCount = 0;
        int flaggedCount = mappingFlaggedCount;
        int registryUpdatedCount = registryOnlyEventIds.size();
        int retriesScheduled = 0;
        int failedTerminally = 0;
        boolean stoppedByBudget = false;
        Duration timeBudget = config.timeBudget();

        for (ImportedRevisionCandidate revCandidate : revisionCandidates) {
            if (timeBudget != null && Duration.between(cycleStart, clock.instant()).compareTo(timeBudget) >= 0) {
                stoppedByBudget = true;
                break;
            }
            SingleScOutcome revOutcome = processSingleRevision(revCandidate, config.maxRetries());
            switch (revOutcome) {
                case CREATED, ALREADY_IMPORTED -> registryUpdatedCount++;
                case FLAGGED -> flaggedCount++;
                case RETRY_SCHEDULED -> retriesScheduled++;
                case FAILED_TERMINAL -> failedTerminally++;
            }
        }

        for (MappedEvent candidate : autoCreateCandidates) {
            if (stoppedByBudget
                    || (timeBudget != null && Duration.between(cycleStart, clock.instant()).compareTo(timeBudget) >= 0)) {
                stoppedByBudget = true;
                break;
            }
            SingleScOutcome outcome = processSingleAutoCreate(candidate, importedHeaderIdsByRmScId, config.maxRetries());
            switch (outcome) {
                case CREATED -> createdCount++;
                case ALREADY_IMPORTED -> registryUpdatedCount++;
                case FLAGGED -> flaggedCount++;
                case RETRY_SCHEDULED -> retriesScheduled++;
                case FAILED_TERMINAL -> failedTerminally++;
            }
        }

        return new IntakeBatchReport(
                CycleMode.POST_BASELINE,
                totalLoaded,
                0,
                createdCount,
                registryUpdatedCount,
                flaggedCount,
                retriesScheduled,
                failedTerminally,
                stoppedByBudget);
    }

    private SingleScOutcome processSingleRevision(
            ImportedRevisionCandidate candidate,
            int maxRetries) {
        RmPendingScEvent event = candidate.event().event();
        RmScContractPayload payload = candidate.event().payload();
        try {
            RevisionOutcome outcome = revisionService.applyRevision(
                    event, payload, candidate.importedScId());
            return switch (outcome) {
                case PROPOSED -> SingleScOutcome.FLAGGED;
                case PARTIAL_APPLIED, APPLIED, HEADER_ONLY, NO_OP -> SingleScOutcome.ALREADY_IMPORTED;
            };
        } catch (Exception ex) {
            log.error("Unexpected RM SC revision failure for rmScId={} scNumber={}: {}",
                    payload.rmScId(), payload.scNumber(), ex.getMessage(), ex);
            return recordUnexpectedFailure(event, payload, maxRetries, ex);
        }
    }

    private SingleScOutcome processSingleAutoCreate(
            MappedEvent candidate,
            Map<String, UUID> knownImportedIds,
            int maxRetries) {
        RmPendingScEvent event = candidate.event();
        RmScContractPayload payload = candidate.payload();
        try {
            SingleScResult result = executeInTx(() -> createSingleScInTx(
                    event,
                    payload,
                    knownImportedIds,
                    false,
                    AuditService.SYSTEM_ACTOR_ID,
                    "SYSTEM",
                    "Auto-created from RM SC intake",
                    AUTO_RESOLVE_NOTE,
                    false));
            if (result.createdScId() != null) {
                knownImportedIds.put(payload.rmScId(), result.createdScId());
            }
            return result.outcome();
        } catch (RmIntakeFlaggedException flaggedEx) {
            executeInTx(() -> {
                Instant now = clock.instant();
                persistFlagsAndConsume(event, payload, flaggedEx.flags(), false, false, now);
                return null;
            });
            return SingleScOutcome.FLAGGED;
        } catch (Exception ex) {
            log.error("Unexpected RM SC intake failure for rmScId={} scNumber={}: {}",
                    payload.rmScId(), payload.scNumber(), ex.getMessage(), ex);
            return recordUnexpectedFailure(event, payload, maxRetries, ex);
        }
    }

    private SingleScOutcome recordUnexpectedFailure(
            RmPendingScEvent event,
            RmScContractPayload payload,
            int maxRetries,
            Exception ex) {
        RetryDecision decision = RmIntakeRetryPolicy.onUnexpectedFailure(event.retryCount(), maxRetries);
        try {
            executeInTx(() -> {
                Instant now = clock.instant();
                String errMsg = safeErrorMessage(ex);
                RmIntakeAttentionInsert failureAttention = buildAttentionInsert(
                        RmAttentionReasonCode.INTAKE_FAILED,
                        RmAttentionSeverity.ERROR,
                        payload.rmScId(),
                        null,
                        null,
                        payload.scNumber(),
                        Map.of(
                                "message", errMsg,
                                "retryCount", decision.newRetryCount(),
                                "terminal", decision.markFailed()),
                        event.payloadHash(),
                        now);
                intakeRepository.insertAttentionBatchIgnoreConflicts(List.of(failureAttention));
                inboxPort.recordRetryOrFail(
                        event.id(), decision.newRetryCount(), decision.markFailed(), errMsg, now);
                return null;
            });
        } catch (Exception recordEx) {
            log.error("Failed recording RM intake retry state for event {}: {}",
                    event.id(), recordEx.getMessage(), recordEx);
        }
        return decision.markFailed() ? SingleScOutcome.FAILED_TERMINAL : SingleScOutcome.RETRY_SCHEDULED;
    }

    UUID createSingleScForOnDemandInCurrentTx(
            RmPendingScEvent event,
            RmScContractPayload payload,
            boolean preserveBaselineFlag,
            UUID actorId,
            String actorRole) {
        SingleScResult result = createSingleScInTx(
                event,
                payload,
                Map.of(),
                preserveBaselineFlag,
                actorId,
                actorRole,
                "Imported on-demand from RM by " + actorRole,
                "auto-resolved: Size Card imported on-demand",
                true);
        return result.createdScId();
    }

    void persistFlagsForOnDemand(
            RmPendingScEvent event,
            RmScContractPayload payload,
            List<ValidationFlag> flags,
            boolean preserveBaselineFlag) {
        executeInTx(() -> {
            persistFlagsAndConsume(event, payload, flags, preserveBaselineFlag, true, clock.instant());
            return null;
        });
    }

    void persistMappingIssuesForOnDemand(RmPendingScEvent event, List<RmMappingIssue> issues) {
        executeInTx(() -> {
            Instant now = clock.instant();
            if (issues != null && !issues.isEmpty()) {
                List<RmIntakeAttentionInsert> attentionInserts = new ArrayList<>(issues.size());
                for (RmMappingIssue issue : issues) {
                    attentionInserts.add(toAttentionFromMappingIssue(issue, event.payloadHash(), now));
                }
                intakeRepository.insertAttentionBatchIgnoreConflicts(attentionInserts);
            }
            inboxPort.markPendingSizeCardEventsConsumed(event.externalId(), now);
            return null;
        });
    }

    private SingleScResult createSingleScInTx(
            RmPendingScEvent event,
            RmScContractPayload payload,
            Map<String, UUID> knownImportedIds,
            boolean preserveBaselineFlag,
            UUID actorId,
            String actorRole,
            String auditNote,
            String autoResolveNote,
            boolean onDemand) {
        Instant now = clock.instant();

        // Double check inside TX in case a duplicate event or concurrent worker imported it
        UUID alreadyImported = knownImportedIds.get(payload.rmScId());
        if (alreadyImported == null) {
            alreadyImported = orderRepository.findSizeCardIdByRmScRef(payload.rmScId()).orElse(null);
        }
        if (alreadyImported != null) {
            if (onDemand) {
                throw new com.velan.production.shared.error.ConflictException(
                        com.velan.production.shared.error.ErrorCode.ERR_CONFLICT,
                        "Size Card has already been imported from RM: " + payload.rmScId());
            }
            intakeRepository.upsertRegistryBatch(List.of(new RmScRegistryUpsert(
                    payload.rmScId(),
                    payload.scNumber(),
                    payload.poNumber(),
                    payload.status(),
                    payload.version(),
                    payload.updatedAt(),
                    preserveBaselineFlag,
                    alreadyImported,
                    event.payloadHash(),
                    now)));
            inboxPort.markEventsConsumedBatch(List.of(event.id()), now);
            return new SingleScResult(SingleScOutcome.ALREADY_IMPORTED, alreadyImported);
        }

        // 1. Pure domain validation (Q1, Q2, Q3, Q10, Q11, Q13)
        ValidationResult validation = validator.validate(payload);
        if (!validation.accepted()) {
            if (onDemand) {
                throw new RmIntakeFlaggedException(validation.flags());
            }
            persistFlagsAndConsume(event, payload, validation.flags(), preserveBaselineFlag, false, now);
            return new SingleScResult(SingleScOutcome.FLAGGED, null);
        }

        String rmScId = payload.rmScId().trim();
        String scNumber = payload.scNumber().trim();
        String poNumber = payload.poNumber().trim();
        String rmPoId = trimToNull(payload.rmPoId());

        // 2. DB preflight checks BEFORE mutating PO / Products / SC
        List<ValidationFlag> dbFlags = new ArrayList<>();
        if (orderRepository.existsSizeCardByNumberNormalized(scNumber)) {
            dbFlags.add(new ValidationFlag(
                    RmAttentionReasonCode.SC_NUMBER_CLASH,
                    rmScId,
                    null,
                    scNumber,
                    "Size Card number already exists in Production: " + scNumber));
        }

        PurchaseOrder existingPo = orderRepository.lockPurchaseOrderByNumberForUpdate(poNumber).orElse(null);
        if (existingPo != null) {
            checkPoConstraints(existingPo, rmScId, scNumber, rmPoId, dbFlags);
        }

        PreflightCheckResult productCheck = productResolver.checkExistingProducts(
                rmScId, scNumber, validation.expandedLines());
        if (productCheck.hasFlags()) {
            dbFlags.addAll(productCheck.flags());
        }

        if (!dbFlags.isEmpty()) {
            if (onDemand) {
                throw new RmIntakeFlaggedException(dbFlags);
            }
            persistFlagsAndConsume(event, payload, dbFlags, preserveBaselineFlag, false, now);
            return new SingleScResult(SingleScOutcome.FLAGGED, null);
        }

        // 3. Create or attach Purchase Order (safe against concurrent PO creation via V024 unique index + lock)
        PurchaseOrder effectivePo = existingPo;
        if (effectivePo == null) {
            PurchaseOrder candidatePo = PurchaseOrder.createFromRm(
                    UUID.randomUUID(), poNumber, rmPoId, actorId, now);
            boolean inserted = orderRepository.insertPurchaseOrderIgnoreConflict(candidatePo);
            if (inserted) {
                effectivePo = candidatePo;
                AuditDiff.DiffResult poDiff = AuditDiff.of(
                        null,
                        Map.of(
                                "poNumber", effectivePo.poNumber(),
                                "source", effectivePo.source().name(),
                                "status", effectivePo.status().name()));
                auditService.record(
                        AuditEvent.of(
                                AuditAction.CREATE,
                                "purchase_order",
                                effectivePo.id().toString(),
                                null,
                                poDiff.oldValue(),
                                poDiff.newValue(),
                                auditNote),
                        actorId,
                        actorRole);
            } else {
                effectivePo = orderRepository.lockPurchaseOrderByNumberForUpdate(poNumber)
                        .orElseThrow(() -> new IllegalStateException("PO vanished after conflict: " + poNumber));
                List<ValidationFlag> racePoFlags = new ArrayList<>();
                checkPoConstraints(effectivePo, rmScId, scNumber, rmPoId, racePoFlags);
                if (!racePoFlags.isEmpty()) {
                    throw new RmIntakeFlaggedException(racePoFlags);
                }
            }
        }

        if (effectivePo.rmPoRef() == null && rmPoId != null) {
            int updatedPo = orderRepository.backfillPurchaseOrderRmRef(effectivePo.id(), rmPoId, now);
            if (updatedPo > 0) {
                AuditDiff.DiffResult poRefDiff = AuditDiff.of(
                        Map.of("rmPoRef", ""),
                        Map.of("rmPoRef", rmPoId));
                auditService.record(
                        AuditEvent.of(
                                AuditAction.UPDATE,
                                "purchase_order",
                                effectivePo.id().toString(),
                                null,
                                poRefDiff.oldValue(),
                                poRefDiff.newValue(),
                                "Backfilled rm_po_ref from RM SC intake"),
                        actorId,
                        actorRole);
            }
        }

        // 4. Resolve / auto-create missing products with is_extension
        UUID scId = UUID.randomUUID();
        Map<String, UUID> productIdsByNorm = productResolver.resolveAndCreateMissing(
                rmScId, scNumber, scId, validation.expandedLines(), productCheck.existingByNormalizedName(), now);

        // 5. Insert Size Card Header (DRAFT_INTAKE, source = RM, V026 metadata)
        SizeCardHeader sc = SizeCardHeader.createFromRm(
                scId, scNumber, effectivePo.id(), rmScId, actorId, now);
        try {
            orderRepository.insertRmSizeCard(sc, event.payloadHash(), payload.revisionNumber(), payload.status());
        } catch (DuplicateKeyException dupEx) {
            UUID racedScId = orderRepository.findSizeCardIdByRmScRef(rmScId).orElse(null);
            if (racedScId != null) {
                if (onDemand) {
                    throw new com.velan.production.shared.error.ConflictException(
                            com.velan.production.shared.error.ErrorCode.ERR_CONFLICT,
                            "Size Card has already been imported from RM: " + rmScId);
                }
                throw new IllegalStateException("Concurrent import of rmScId=" + rmScId, dupEx);
            }
            throw new RmIntakeFlaggedException(List.of(new ValidationFlag(
                    RmAttentionReasonCode.SC_NUMBER_CLASH,
                    rmScId,
                    null,
                    scNumber,
                    "Size Card number clash during concurrent insert: " + scNumber)));
        }

        AuditDiff.DiffResult scDiff = AuditDiff.of(
                null,
                Map.of(
                        "scNumber", sc.scNumber(),
                        "poId", effectivePo.id().toString(),
                        "source", sc.source().name(),
                        "status", sc.status().name(),
                        "rmScRef", rmScId));
        auditService.record(
                AuditEvent.of(
                        AuditAction.CREATE,
                        "size_card",
                        sc.id().toString(),
                        sc.id(),
                        scDiff.oldValue(),
                        scDiff.newValue(),
                        auditNote),
                actorId,
                actorRole);

        // 6. Batch-insert sc_products (with rm_item_id + set_half) and record audits
        List<OrderRepository.RmSizeCardProductInsert> productInserts =
                new ArrayList<>(validation.expandedLines().size());
        for (ExpandedLine line : validation.expandedLines()) {
            UUID productId = productIdsByNorm.get(line.normalizedName());
            SizeCardProduct scProduct = new SizeCardProduct(
                    UUID.randomUUID(),
                    sc.id(),
                    productId,
                    line.quantity(),
                    0L,
                    now,
                    now);
            productInserts.add(new OrderRepository.RmSizeCardProductInsert(
                    scProduct, line.rmItemId(), line.setHalf()));
        }
        orderRepository.insertRmSizeCardProductsBatch(productInserts);

        for (OrderRepository.RmSizeCardProductInsert inserted : productInserts) {
            Map<String, Object> newVals = new LinkedHashMap<>();
            newVals.put("productId", inserted.product().productId().toString());
            newVals.put("quantity", inserted.product().quantity());
            newVals.put("rmItemId", inserted.rmItemId());
            if (inserted.setHalf() != null) {
                newVals.put("setHalf", inserted.setHalf().name());
            }
            AuditDiff.DiffResult itemDiff = AuditDiff.of(null, newVals);
            auditService.record(
                    AuditEvent.of(
                            AuditAction.CREATE,
                            "size_card_product",
                            inserted.product().id().toString(),
                            sc.id(),
                            itemDiff.oldValue(),
                            itemDiff.newValue(),
                            auditNote),
                    actorId,
                    actorRole);
        }

        // 7. Update rm_sc_registry, auto-resolve OPEN attention items (Q9), and mark inbox event CONSUMED
        intakeRepository.upsertRegistryBatch(List.of(new RmScRegistryUpsert(
                rmScId,
                scNumber,
                poNumber,
                payload.status(),
                payload.version(),
                payload.updatedAt(),
                preserveBaselineFlag,
                sc.id(),
                event.payloadHash(),
                now)));
        intakeRepository.autoResolveOpenAttentionForRmSc(
                rmScId, sc.id(), actorId, now, autoResolveNote);
        if (onDemand) {
            inboxPort.markPendingSizeCardEventsConsumed(rmScId, now);
        } else {
            inboxPort.markEventsConsumedBatch(List.of(event.id()), now);
        }

        return new SingleScResult(SingleScOutcome.CREATED, sc.id());
    }

    private void checkPoConstraints(
            PurchaseOrder po,
            String rmScId,
            String scNumber,
            String incomingRmPoId,
            List<ValidationFlag> flagsOut) {
        if (po.status() != PurchaseOrderStatus.ACTIVE) {
            flagsOut.add(new ValidationFlag(
                    RmAttentionReasonCode.PO_CANCELLED,
                    rmScId,
                    null,
                    scNumber,
                    "Purchase Order '" + po.poNumber() + "' is CANCELLED"));
            return;
        }
        if (po.rmPoRef() != null && incomingRmPoId != null && !po.rmPoRef().equals(incomingRmPoId)) {
            flagsOut.add(new ValidationFlag(
                    RmAttentionReasonCode.PO_RM_REF_MISMATCH,
                    rmScId,
                    null,
                    scNumber,
                    "Purchase Order '" + po.poNumber() + "' rm_po_ref (" + po.rmPoRef()
                            + ") differs from incoming rmPoId (" + incomingRmPoId + ")"));
        }
        long activeScCount = orderRepository.countNonCancelledSizeCardsByPoId(po.id());
        if (activeScCount >= IntakeConstraints.MAX_SIZE_CARDS_PER_PO) {
            flagsOut.add(new ValidationFlag(
                    RmAttentionReasonCode.PO_SC_CAP_EXCEEDED,
                    rmScId,
                    null,
                    scNumber,
                    "Purchase Order '" + po.poNumber() + "' reached max "
                            + IntakeConstraints.MAX_SIZE_CARDS_PER_PO + " non-cancelled Size Cards"));
        }
    }

    private void persistFlagsAndConsume(
            RmPendingScEvent event,
            RmScContractPayload payload,
            List<ValidationFlag> flags,
            boolean preserveBaselineFlag,
            boolean consumeAllPendingForRmSc,
            Instant now) {
        if (flags != null && !flags.isEmpty()) {
            List<RmIntakeAttentionInsert> attentionInserts = new ArrayList<>(flags.size());
            for (ValidationFlag flag : flags) {
                attentionInserts.add(buildAttentionInsert(
                        flag.reasonCode(),
                        RmAttentionSeverity.ERROR,
                        flag.rmScId(),
                        null,
                        flag.rmItemId(),
                        flag.scNumber(),
                        Map.of(
                                "message", flag.detail() != null ? flag.detail() : flag.reasonCode().name(),
                                "poNumber", payload.poNumber() != null ? payload.poNumber() : ""),
                        flag.detail(),
                        now));
            }
            intakeRepository.insertAttentionBatchIgnoreConflicts(attentionInserts);
        }
        if (payload.rmScId() != null && !payload.rmScId().isBlank()
                && payload.scNumber() != null && !payload.scNumber().isBlank()
                && payload.poNumber() != null && !payload.poNumber().isBlank()
                && payload.status() != null && !payload.status().isBlank()) {
            intakeRepository.upsertRegistryBatch(List.of(new RmScRegistryUpsert(
                    payload.rmScId(),
                    payload.scNumber(),
                    payload.poNumber(),
                    payload.status(),
                    payload.version(),
                    payload.updatedAt(),
                    preserveBaselineFlag,
                    null,
                    event.payloadHash(),
                    now)));
        }
        if (consumeAllPendingForRmSc) {
            inboxPort.markPendingSizeCardEventsConsumed(event.externalId(), now);
        } else {
            inboxPort.markEventsConsumedBatch(List.of(event.id()), now);
        }
    }

    private RmIntakeAttentionInsert toAttentionFromMappingIssue(
            RmMappingIssue issue,
            String eventPayloadHash,
            Instant now) {
        RmAttentionReasonCode reasonCode = RmScIntakePlanner.mapIssueCode(issue);
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("message", issue.detail());
        if (issue.poNumber() != null) {
            detail.put("poNumber", issue.poNumber());
        }
        if (issue.rawReference() != null) {
            detail.put("rawRef", issue.rawReference());
        }
        String detailKey = issue.rmScId() != null ? issue.detail() : eventPayloadHash + ":" + issue.detail();
        return buildAttentionInsert(
                reasonCode,
                RmAttentionSeverity.ERROR,
                issue.rmScId(),
                null,
                issue.rmItemId(),
                issue.scNumber(),
                detail,
                detailKey,
                now);
    }

    private RmIntakeAttentionInsert buildAttentionInsert(
            RmAttentionReasonCode reasonCode,
            RmAttentionSeverity severity,
            String rmScId,
            UUID scId,
            String rmItemId,
            String scNumber,
            Map<String, Object> detailMap,
            String detailKey,
            Instant now) {
        String detailJson = objectMapper.writeValueAsString(detailMap == null ? Map.of() : detailMap);
        String fingerprint = RmAttentionFingerprint.compute(reasonCode, rmScId, rmItemId, scNumber, detailKey);
        return new RmIntakeAttentionInsert(
                UUID.randomUUID(),
                reasonCode,
                severity,
                rmScId,
                scId,
                rmItemId,
                scNumber,
                detailJson,
                fingerprint,
                now);
    }

    private <T> T executeInTx(Supplier<T> action) {
        if (transactionTemplate == null) {
            return action.get();
        }
        return transactionTemplate.execute(status -> action.get());
    }

    private static String safeErrorMessage(Exception ex) {
        String msg = ex.getMessage();
        if (msg == null || msg.isBlank()) {
            return ex.getClass().getSimpleName();
        }
        return msg.length() <= 500 ? msg : msg.substring(0, 500);
    }

    private static String trimToNull(String s) {
        if (s == null) {
            return null;
        }
        String trimmed = s.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private record MappedEvent(RmPendingScEvent event, RmScContractPayload payload) {
    }

    private record ImportedRevisionCandidate(MappedEvent event, UUID importedScId) {
    }

    private record SingleScResult(SingleScOutcome outcome, UUID createdScId) {
    }
}
