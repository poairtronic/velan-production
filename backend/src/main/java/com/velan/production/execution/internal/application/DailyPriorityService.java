package com.velan.production.execution.internal.application;

import com.velan.production.execution.api.AddDailyPriorityRequest;
import com.velan.production.execution.api.CopyDailyPriorityRequest;
import com.velan.production.execution.api.CopyDailyPriorityResponse;
import com.velan.production.execution.api.DailyPriorityCandidateResponse;
import com.velan.production.execution.api.DailyPriorityEntryResponse;
import com.velan.production.execution.api.DailyPriorityListResponse;
import com.velan.production.execution.api.RemoveDailyPriorityRequest;
import com.velan.production.execution.api.ReorderDailyPriorityRequest;
import com.velan.production.execution.internal.domain.DailyPriorityEntry;
import com.velan.production.execution.internal.domain.DailyPriorityStatus;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ErrorCode;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.idempotency.IdempotencyService;
import com.velan.production.shared.security.AuthenticatedUser;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

@Service
public class DailyPriorityService {

    private static final int RANK_SHIFT_PADDING = 1000;

    private final DailyPriorityRepository repository;
    private final IdempotencyService idempotencyService;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Autowired
    public DailyPriorityService(
            DailyPriorityRepository repository,
            ObjectProvider<IdempotencyService> idempotencyServiceProvider,
            AuditService auditService,
            ObjectProvider<ObjectMapper> objectMapperProvider,
            ObjectProvider<Clock> clockProvider) {
        this(
                repository,
                idempotencyServiceProvider != null ? idempotencyServiceProvider.getIfAvailable() : null,
                auditService,
                objectMapperProvider != null
                        ? objectMapperProvider.getIfAvailable(() -> JsonMapper.builder().build())
                        : JsonMapper.builder().build(),
                clockProvider != null ? clockProvider.getIfAvailable(Clock::systemUTC) : Clock.systemUTC());
    }

    public DailyPriorityService(
            DailyPriorityRepository repository,
            IdempotencyService idempotencyService,
            AuditService auditService,
            ObjectMapper objectMapper,
            Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.idempotencyService = idempotencyService;
        this.auditService = Objects.requireNonNull(auditService, "auditService must not be null");
        this.objectMapper = objectMapper != null ? objectMapper : JsonMapper.builder().build();
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    @Transactional
    public DailyPriorityEntryResponse addEntry(AddDailyPriorityRequest req, AuthenticatedUser actor) {
        Objects.requireNonNull(req, "request must not be null");
        Objects.requireNonNull(actor, "actor must not be null");

        validateAddInputs(req);

        DailyPriorityRepository.ProductStepEligibility step = repository
                .findProductStepEligibility(req.scProductId(), req.snapshotStepId())
                .orElseThrow(() -> new NotFoundException("Product template step not found"));

        String blockedReason = evaluateEligibilityBlockReason(step);
        if (blockedReason != null) {
            throw new BusinessRuleException(blockedReason);
        }
        if (req.targetQuantity() != null && req.targetQuantity() > step.productQuantity()) {
            throw new BusinessRuleException("targetQuantity cannot exceed product quantity (" + step.productQuantity() + ")");
        }

        DailyPriorityRepository.OperatorEligibility operator = repository
                .findOperatorEligibility(req.operatorId(), step.sectionId())
                .orElseThrow(() -> new NotFoundException("Operator not found"));

        if (!operator.active()) {
            throw new BusinessRuleException("Operator user is inactive");
        }
        if (!operator.hasOperatorRole()) {
            throw new BusinessRuleException("Target user does not hold the OPERATOR role");
        }
        if (!operator.assignedToSection()) {
            throw new BusinessRuleException("Operator is not assigned to the operation's section");
        }

        List<DailyPriorityEntry> existing = repository.lockActiveByDateAndOperator(
                req.priorityDate(), req.operatorId());
        for (DailyPriorityEntry e : existing) {
            if (e.scProductId().equals(req.scProductId())
                    && e.snapshotStepId().equals(req.snapshotStepId())) {
                throw new ConflictException(
                        ErrorCode.ERR_CONFLICT,
                        "ACTIVE daily priority entry already exists for this date, operator, and product-line operation");
            }
        }

        int maxRank = existing.stream().mapToInt(DailyPriorityEntry::priorityRank).max().orElse(0);
        Instant now = Instant.now(clock);
        int assignedRank;
        if (req.priorityRank() == null) {
            assignedRank = maxRank + 1;
        } else {
            assignedRank = req.priorityRank();
            if (assignedRank <= maxRank) {
                int offset = Math.max(maxRank, existing.size()) + RANK_SHIFT_PADDING;
                repository.shiftActiveRanksFrom(
                        req.priorityDate(), req.operatorId(), assignedRank, offset, actor.userId(), now);
            }
        }

        String normalizedNote = req.pmNote() == null || req.pmNote().isBlank() ? null : req.pmNote().trim();
        DailyPriorityEntry created = repository.create(new DailyPriorityEntry(
                UUID.randomUUID(),
                step.scId(),
                step.scProductId(),
                step.snapshotStepId(),
                step.operationId(),
                req.operatorId(),
                req.priorityDate(),
                assignedRank,
                req.targetQuantity(),
                normalizedNote,
                DailyPriorityStatus.ACTIVE,
                null,
                null,
                null,
                null,
                null,
                actor.userId(),
                null,
                0L,
                now,
                now));

        auditService.record(
                new AuditEvent(
                        AuditAction.CREATE,
                        "DAILY_PRIORITY_ENTRY",
                        created.id().toString(),
                        step.scId(),
                        null,
                        Map.of(
                                "priorityDate", created.priorityDate().toString(),
                                "operatorId", created.operatorId().toString(),
                                "scProductId", created.scProductId().toString(),
                                "snapshotStepId", created.snapshotStepId().toString(),
                                "priorityRank", created.priorityRank()),
                        null),
                actor.userId(),
                primaryRole(actor));

        return toResponse(
                created,
                step.scNumber(),
                step.productName(),
                step.productQuantity(),
                step.stepOrder(),
                step.operationCode(),
                step.operationName(),
                step.sectionId(),
                operator.name());
    }

    @Transactional
    public DailyPriorityListResponse reorder(ReorderDailyPriorityRequest req, AuthenticatedUser actor) {
        Objects.requireNonNull(req, "request must not be null");
        Objects.requireNonNull(actor, "actor must not be null");

        List<UUID> orderedIds = new ArrayList<>(req.items().size());
        Set<UUID> seen = new HashSet<>();
        Map<UUID, Long> requestedVersions = new HashMap<>();
        for (ReorderDailyPriorityRequest.ReorderItem item : req.items()) {
            if (!seen.add(item.id())) {
                throw new ValidationException("Duplicate entry id in reorder list: " + item.id());
            }
            orderedIds.add(item.id());
            requestedVersions.put(item.id(), item.version());
        }

        List<DailyPriorityEntry> existing = repository.lockActiveByDateAndOperator(
                req.priorityDate(), req.operatorId());
        if (existing.size() != orderedIds.size()) {
            throw new BusinessRuleException(
                    "Reorder list must contain all ACTIVE entries for this date and operator");
        }

        Map<UUID, DailyPriorityEntry> byId = new LinkedHashMap<>();
        int maxExistingRank = 0;
        for (DailyPriorityEntry e : existing) {
            byId.put(e.id(), e);
            if (e.priorityRank() > maxExistingRank) {
                maxExistingRank = e.priorityRank();
            }
        }
        if (!byId.keySet().equals(seen)) {
            throw new BusinessRuleException(
                    "Reorder list IDs do not match ACTIVE entries for this date and operator");
        }

        for (UUID id : orderedIds) {
            long expectedVersion = requestedVersions.get(id);
            long actualVersion = byId.get(id).version();
            if (expectedVersion != actualVersion) {
                throw new ConflictException(
                        ErrorCode.ERR_CONFLICT,
                        "Stale version for entry " + id + ": expected " + actualVersion + ", got " + expectedVersion);
            }
        }

        Instant now = Instant.now(clock);
        int offset = Math.max(maxExistingRank, orderedIds.size()) + RANK_SHIFT_PADDING;
        repository.rewriteActiveRanksTwoStep(
                req.priorityDate(), req.operatorId(), orderedIds, offset, actor.userId(), now);

        List<String> oldOrder = existing.stream().map(e -> e.id().toString()).toList();
        List<String> newOrder = orderedIds.stream().map(UUID::toString).toList();
        auditService.record(
                new AuditEvent(
                        AuditAction.UPDATE,
                        "DAILY_PRIORITY_LIST",
                        req.operatorId() + ":" + req.priorityDate(),
                        null,
                        Map.of("orderedIds", oldOrder),
                        Map.of("orderedIds", newOrder),
                        null),
                actor.userId(),
                primaryRole(actor));

        List<DailyPriorityEntryResponse> updated = repository.findEnrichedByDate(
                        req.priorityDate(), req.operatorId())
                .stream()
                .filter(r -> r.entry().status() == DailyPriorityStatus.ACTIVE)
                .map(DailyPriorityService::toResponse)
                .toList();
        return new DailyPriorityListResponse(req.priorityDate(), req.operatorId(), updated);
    }

    @Transactional
    public DailyPriorityEntryResponse remove(UUID entryId, RemoveDailyPriorityRequest req, AuthenticatedUser actor) {
        Objects.requireNonNull(entryId, "entryId must not be null");
        Objects.requireNonNull(req, "request must not be null");
        Objects.requireNonNull(actor, "actor must not be null");

        if (req.reason() == null || req.reason().trim().length() < DailyPriorityEntry.MIN_REMOVAL_REASON_TRIMMED_LENGTH) {
            throw new ValidationException("reason must be longer than 10 non-whitespace characters");
        }

        DailyPriorityEntry entry = repository.findById(entryId)
                .orElseThrow(() -> new NotFoundException("Daily priority entry not found: " + entryId));

        if (entry.status() != DailyPriorityStatus.ACTIVE) {
            throw new ConflictException(ErrorCode.ERR_CONFLICT, "Daily priority entry is not ACTIVE");
        }
        if (entry.version() != req.version()) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Stale version for entry " + entryId + ": expected " + entry.version() + ", got " + req.version());
        }

        long startedCount = repository.countStartedPieceOperations(entry.scProductId(), entry.snapshotStepId());
        if (startedCount > 0) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "OPERATION_ALREADY_STARTED: Cannot remove daily priority entry once the operation has started");
        }

        Instant now = Instant.now(clock);
        String trimmedReason = req.reason().trim();
        boolean closed = repository.close(
                entryId, DailyPriorityStatus.REMOVED, trimmedReason, actor.userId(), req.version(), now);
        if (!closed) {
            throw new ConflictException(ErrorCode.ERR_CONFLICT, "Concurrent modification while removing entry");
        }

        auditService.record(
                new AuditEvent(
                        AuditAction.DELETE,
                        "DAILY_PRIORITY_ENTRY",
                        entryId.toString(),
                        entry.scId(),
                        Map.of("status", DailyPriorityStatus.ACTIVE.name(), "priorityRank", entry.priorityRank()),
                        Map.of("status", DailyPriorityStatus.REMOVED.name()),
                        trimmedReason),
                actor.userId(),
                primaryRole(actor));

        return repository.findEnrichedByDate(entry.priorityDate(), entry.operatorId())
                .stream()
                .filter(r -> r.entry().id().equals(entryId))
                .findFirst()
                .map(DailyPriorityService::toResponse)
                .orElseThrow(() -> new NotFoundException("Removed entry not found: " + entryId));
    }

    @Transactional
    public CopyDailyPriorityResponse copy(CopyDailyPriorityRequest req, String idempotencyKey, AuthenticatedUser actor) {
        Objects.requireNonNull(req, "request must not be null");
        Objects.requireNonNull(actor, "actor must not be null");

        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new ValidationException(ErrorCode.ERR_IDEMPOTENCY, "Idempotency-Key header is required", List.of());
        }
        if (req.sourceDate().equals(req.targetDate())) {
            throw new ValidationException("sourceDate and targetDate must be different");
        }

        String scopedKey = "daily-priority-copy:" + idempotencyKey.trim();
        String requestHash = sha256(req.sourceDate() + "|" + req.targetDate()
                + "|" + req.sourceOperatorId() + "|" + req.targetOperatorId());

        Optional<String> existingJson = beginIdempotency(scopedKey, requestHash);
        if (existingJson.isPresent()) {
            return fromJson(existingJson.get(), CopyDailyPriorityResponse.class);
        }

        List<DailyPriorityEntry> sources = repository.findActiveByDate(req.sourceDate(), req.sourceOperatorId());
        Map<UUID, List<DailyPriorityEntry>> targetLockedByOperator = new HashMap<>();
        Map<UUID, Integer> nextRankByOperator = new HashMap<>();
        Map<String, Optional<DailyPriorityRepository.ProductStepEligibility>> stepCache = new HashMap<>();
        Map<String, Optional<DailyPriorityRepository.OperatorEligibility>> operatorCache = new HashMap<>();
        List<DailyPriorityEntry> toCreate = new ArrayList<>();
        List<DailyPriorityEntryResponse> createdResponses = new ArrayList<>();
        List<CopyDailyPriorityResponse.SkippedCopyItem> skipped = new ArrayList<>();
        Instant now = Instant.now(clock);

        for (DailyPriorityEntry src : sources) {
            UUID targetOperatorId = req.targetOperatorId() != null ? req.targetOperatorId() : src.operatorId();

            String stepKey = src.scProductId() + ":" + src.snapshotStepId();
            Optional<DailyPriorityRepository.ProductStepEligibility> stepOpt = stepCache.computeIfAbsent(
                    stepKey, k -> repository.findProductStepEligibility(src.scProductId(), src.snapshotStepId()));
            if (stepOpt.isEmpty()) {
                skipped.add(new CopyDailyPriorityResponse.SkippedCopyItem(
                        src.id(), src.scProductId(), src.snapshotStepId(), targetOperatorId, "STEP_NOT_FOUND"));
                continue;
            }
            DailyPriorityRepository.ProductStepEligibility step = stepOpt.get();
            String blockReason = evaluateEligibilityBlockReason(step);
            if (blockReason != null) {
                skipped.add(new CopyDailyPriorityResponse.SkippedCopyItem(
                        src.id(), src.scProductId(), src.snapshotStepId(), targetOperatorId, blockReason));
                continue;
            }

            String opKey = targetOperatorId + ":" + step.sectionId();
            Optional<DailyPriorityRepository.OperatorEligibility> opOpt = operatorCache.computeIfAbsent(
                    opKey, k -> repository.findOperatorEligibility(targetOperatorId, step.sectionId()));
            if (opOpt.isEmpty() || !opOpt.get().active() || !opOpt.get().hasOperatorRole() || !opOpt.get().assignedToSection()) {
                skipped.add(new CopyDailyPriorityResponse.SkippedCopyItem(
                        src.id(), src.scProductId(), src.snapshotStepId(), targetOperatorId, "OPERATOR_INELIGIBLE"));
                continue;
            }

            List<DailyPriorityEntry> targetExisting = targetLockedByOperator.computeIfAbsent(
                    targetOperatorId,
                    opId -> repository.lockActiveByDateAndOperator(req.targetDate(), opId));

            boolean duplicate = targetExisting.stream()
                    .anyMatch(e -> e.scProductId().equals(src.scProductId())
                            && e.snapshotStepId().equals(src.snapshotStepId()));
            if (duplicate) {
                skipped.add(new CopyDailyPriorityResponse.SkippedCopyItem(
                        src.id(), src.scProductId(), src.snapshotStepId(), targetOperatorId, "ALREADY_PRIORITIZED"));
                continue;
            }

            int nextRank = nextRankByOperator.computeIfAbsent(
                    targetOperatorId,
                    opId -> targetExisting.stream().mapToInt(DailyPriorityEntry::priorityRank).max().orElse(0)) + 1;
            nextRankByOperator.put(targetOperatorId, nextRank);

            DailyPriorityEntry created = new DailyPriorityEntry(
                    UUID.randomUUID(),
                    step.scId(),
                    step.scProductId(),
                    step.snapshotStepId(),
                    step.operationId(),
                    targetOperatorId,
                    req.targetDate(),
                    nextRank,
                    src.targetQuantity(),
                    src.pmNote(),
                    DailyPriorityStatus.ACTIVE,
                    null,
                    null,
                    null,
                    null,
                    null,
                    actor.userId(),
                    null,
                    0L,
                    now,
                    now);
            toCreate.add(created);
            targetExisting.add(created);

            createdResponses.add(toResponse(
                    created,
                    step.scNumber(),
                    step.productName(),
                    step.productQuantity(),
                    step.stepOrder(),
                    step.operationCode(),
                    step.operationName(),
                    step.sectionId(),
                    opOpt.get().name()));
        }
        repository.createBatch(toCreate);

        auditService.record(
                new AuditEvent(
                        AuditAction.CREATE,
                        "DAILY_PRIORITY_COPY",
                        req.sourceDate() + "->" + req.targetDate(),
                        null,
                        null,
                        Map.of(
                                "sourceDate", req.sourceDate().toString(),
                                "targetDate", req.targetDate().toString(),
                                "copiedCount", createdResponses.size(),
                                "skippedCount", skipped.size()),
                        null),
                actor.userId(),
                primaryRole(actor));

        CopyDailyPriorityResponse response = new CopyDailyPriorityResponse(
                req.sourceDate(),
                req.targetDate(),
                createdResponses.size(),
                createdResponses,
                skipped);
        completeIdempotency(scopedKey, response);
        return response;
    }

    @Transactional(readOnly = true)
    public DailyPriorityListResponse list(
            LocalDate priorityDate,
            UUID requestedOperatorId,
            AuthenticatedUser actor,
            boolean canManage) {
        Objects.requireNonNull(priorityDate, "priorityDate must not be null");
        Objects.requireNonNull(actor, "actor must not be null");

        UUID effectiveOperatorId = requestedOperatorId;
        if (!canManage && actor.roles() != null && actor.roles().contains("OPERATOR")) {
            if (requestedOperatorId != null && !requestedOperatorId.equals(actor.userId())) {
                throw new AccessDeniedException("Operators may only view their own daily priority list");
            }
            effectiveOperatorId = actor.userId();
        }

        List<DailyPriorityEntryResponse> entries = repository
                .findEnrichedByDate(priorityDate, effectiveOperatorId)
                .stream()
                .map(DailyPriorityService::toResponse)
                .toList();
        return new DailyPriorityListResponse(priorityDate, effectiveOperatorId, entries);
    }

    @Transactional(readOnly = true)
    public List<DailyPriorityCandidateResponse> candidates(LocalDate priorityDate, UUID operatorId) {
        Objects.requireNonNull(priorityDate, "priorityDate must not be null");
        Objects.requireNonNull(operatorId, "operatorId must not be null");

        return repository.findCandidates(priorityDate, operatorId).stream()
                .map(row -> {
                    String blockedReason = evaluateCandidateBlockReason(row);
                    return new DailyPriorityCandidateResponse(
                            row.scId(),
                            row.scNumber(),
                            row.scProductId(),
                            row.productName(),
                            row.productQuantity(),
                            row.snapshotStepId(),
                            row.stepOrder(),
                            row.operationId(),
                            row.operationCode(),
                            row.operationName(),
                            row.operationKind(),
                            row.sectionId(),
                            row.readyPieceCount(),
                            row.startedPieceCount(),
                            blockedReason == null,
                            blockedReason,
                            row.alreadyPrioritized());
                })
                .toList();
    }

    private static void validateAddInputs(AddDailyPriorityRequest req) {
        if (req.priorityRank() != null) {
            DailyPriorityEntry.validateRank(req.priorityRank());
        }
        DailyPriorityEntry.validateTargetQuantity(req.targetQuantity());
        DailyPriorityEntry.validatePmNote(req.pmNote());
    }

    static String evaluateEligibilityBlockReason(DailyPriorityRepository.ProductStepEligibility step) {
        if (!"ACTIVE".equals(step.scStatus())) {
            return "SIZE_CARD_NOT_ACTIVE";
        }
        if (!"OPERATION".equals(step.nodeType()) || step.operationId() == null) {
            return "NOT_AN_OPERATION_STEP";
        }
        if (!"IN_HOUSE".equals(step.operationKind())) {
            return "NON_IN_HOUSE_OPERATION";
        }
        if (!step.operationActive()) {
            return "OPERATION_INACTIVE";
        }
        if (step.readyPieceCount() <= 0) {
            return step.materialIssued() ? "NO_READY_PIECES" : "AWAITING_MATERIAL";
        }
        return null;
    }

    static String evaluateCandidateBlockReason(DailyPriorityRepository.CandidateRow row) {
        if (row.alreadyPrioritized()) {
            return "ALREADY_PRIORITIZED";
        }
        if (!"IN_HOUSE".equals(row.operationKind())) {
            return "NON_IN_HOUSE_OPERATION";
        }
        if (!row.operationActive()) {
            return "OPERATION_INACTIVE";
        }
        if (row.readyPieceCount() <= 0) {
            return row.materialIssued() ? "NO_READY_PIECES" : "AWAITING_MATERIAL";
        }
        return null;
    }

    private Optional<String> beginIdempotency(String scopedKey, String requestHash) {
        if (idempotencyService == null) {
            return Optional.empty();
        }
        return idempotencyService.begin(scopedKey, requestHash);
    }

    private void completeIdempotency(String scopedKey, Object response) {
        if (idempotencyService != null) {
            idempotencyService.complete(scopedKey, toJson(response));
        }
    }

    private String toJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (JacksonException ex) {
            throw new IllegalStateException("Failed to serialize idempotency response", ex);
        }
    }

    private <T> T fromJson(String json, Class<T> type) {
        try {
            return objectMapper.readValue(json, type);
        } catch (JacksonException ex) {
            throw new IllegalStateException("Failed to deserialize idempotency response", ex);
        }
    }

    private static String sha256(String input) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static String primaryRole(AuthenticatedUser actor) {
        if (actor.roles() == null || actor.roles().isEmpty()) {
            return null;
        }
        return actor.roles().getFirst();
    }

    private static DailyPriorityEntryResponse toResponse(DailyPriorityRepository.EnrichedPriorityRow row) {
        return toResponse(
                row.entry(),
                row.scNumber(),
                row.productName(),
                row.productQuantity(),
                row.stepOrder(),
                row.operationCode(),
                row.operationName(),
                row.sectionId(),
                row.operatorName());
    }

    private static DailyPriorityEntryResponse toResponse(
            DailyPriorityEntry e,
            String scNumber,
            String productName,
            int productQuantity,
            int stepOrder,
            String operationCode,
            String operationName,
            UUID sectionId,
            String operatorName) {
        return new DailyPriorityEntryResponse(
                e.id(),
                e.scId(),
                scNumber,
                e.scProductId(),
                productName,
                productQuantity,
                e.snapshotStepId(),
                stepOrder,
                e.operationId(),
                operationCode,
                operationName,
                sectionId,
                e.operatorId(),
                operatorName,
                e.priorityDate(),
                e.priorityRank(),
                e.targetQuantity(),
                e.pmNote(),
                e.status().name(),
                e.removalReason(),
                e.closedReason(),
                e.version(),
                e.createdAt(),
                e.updatedAt());
    }
}
