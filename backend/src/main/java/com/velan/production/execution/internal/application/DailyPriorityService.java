package com.velan.production.execution.internal.application;

import com.velan.production.execution.api.AddDailyPriorityRequest;
import com.velan.production.execution.api.DailyPriorityAssignedEvent;
import com.velan.production.execution.api.CopyDailyPriorityRequest;
import com.velan.production.execution.api.CopyDailyPriorityResponse;
import com.velan.production.execution.api.DailyPriorityCandidateResponse;
import com.velan.production.execution.api.DailyPriorityEntryResponse;
import com.velan.production.execution.api.DailyPriorityListResponse;
import com.velan.production.execution.api.ReassignDailyPriorityRequest;
import com.velan.production.execution.api.ReassignFromInactiveRequest;
import com.velan.production.execution.api.ReassignFromInactiveResponse;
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
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

@Service
public class DailyPriorityService {

    private static final int RANK_SHIFT_PADDING = 1000;

    @Autowired(required = false)
    private PieceEntryLinker pieceEntryLinker;

    @Autowired(required = false)
    private org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate jdbc;

    private final DailyPriorityRepository repository;
    private final IdempotencyService idempotencyService;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final ApplicationEventPublisher eventPublisher;

    @Autowired
    public DailyPriorityService(
            DailyPriorityRepository repository,
            ObjectProvider<IdempotencyService> idempotencyServiceProvider,
            AuditService auditService,
            ObjectProvider<ObjectMapper> objectMapperProvider,
            ObjectProvider<Clock> clockProvider,
            ObjectProvider<ApplicationEventPublisher> eventPublisherProvider) {
        this(
                repository,
                idempotencyServiceProvider != null ? idempotencyServiceProvider.getIfAvailable() : null,
                auditService,
                objectMapperProvider != null
                        ? objectMapperProvider.getIfAvailable(() -> JsonMapper.builder().build())
                        : JsonMapper.builder().build(),
                clockProvider != null ? clockProvider.getIfAvailable(Clock::systemUTC) : Clock.systemUTC(),
                eventPublisherProvider != null ? eventPublisherProvider.getIfAvailable() : null);
    }

    public DailyPriorityService(
            DailyPriorityRepository repository,
            IdempotencyService idempotencyService,
            AuditService auditService,
            ObjectMapper objectMapper,
            Clock clock) {
        this(repository, idempotencyService, auditService, objectMapper, clock, null);
    }

    public DailyPriorityService(
            DailyPriorityRepository repository,
            IdempotencyService idempotencyService,
            AuditService auditService,
            ObjectMapper objectMapper,
            Clock clock,
            ApplicationEventPublisher eventPublisher) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.idempotencyService = idempotencyService;
        this.auditService = Objects.requireNonNull(auditService, "auditService must not be null");
        this.objectMapper = objectMapper != null ? objectMapper : JsonMapper.builder().build();
        this.clock = clock != null ? clock : Clock.systemUTC();
        this.eventPublisher = eventPublisher;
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
        if (repository.existsOtherActiveOperatorForStep(
                req.priorityDate(), req.scProductId(), req.snapshotStepId(), req.operatorId())) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Another operator already has an ACTIVE entry for this product-line operation on " + req.priorityDate());
        }

        int maxRank = existing.stream().mapToInt(e -> e.priorityRank()).max().orElse(0);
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

        if (req.targetQuantity() == null || req.targetQuantity() <= 0) {
            throw new ValidationException("targetQuantity must be greater than 0");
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
        if (pieceEntryLinker != null) {
            pieceEntryLinker.linkUnlinkedPieces(
                    created.id(), step.scId(), step.snapshotStepId(), req.operatorId(), req.targetQuantity());
        }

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

        if (eventPublisher != null) {
            eventPublisher.publishEvent(new DailyPriorityAssignedEvent(
                    created.operatorId(), created.id(), step.sectionId(), 1));
        }

        return toResponse(
                created,
                step.scNumber(),
                step.productName(),
                step.productQuantity(),
                step.stepOrder(),
                step.operationCode(),
                step.operationName(),
                step.sectionId(),
                operator.name(),
                !operator.active());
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
        List<String> newOrder = orderedIds.stream().map(id -> id.toString()).toList();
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
            boolean assigneeActive = repository.findOperatorStatusSummary(entry.operatorId())
                    .map(summary -> summary.active())
                    .orElse(true);
            if (assigneeActive) {
                throw new ConflictException(
                        ErrorCode.ERR_CONFLICT,
                        "OPERATION_ALREADY_STARTED: Cannot remove daily priority entry once the operation has started");
            }
        }

        if (jdbc != null) {
            Integer inProgressCount = jdbc.queryForObject("""
                    SELECT COUNT(*) FROM piece_operations
                    WHERE daily_priority_entry_id = :entryId
                      AND status = 'IN_PROGRESS'
                    """, new org.springframework.jdbc.core.namedparam.MapSqlParameterSource("entryId", entryId), Integer.class);
            if (inProgressCount != null && inProgressCount > 0) {
                throw new ConflictException(
                        ErrorCode.ERR_CONFLICT,
                        "Cannot remove: operation is IN_PROGRESS; use Reassign");
            }
            Integer valueCount = jdbc.queryForObject("""
                    SELECT COUNT(*) FROM piece_operation_values pov
                    JOIN piece_operations po ON po.id = pov.piece_operation_id
                    WHERE po.daily_priority_entry_id = :entryId
                      AND po.status IN ('WAITING', 'READY', 'PENDING', 'OPENED', 'IN_PROGRESS')
                    """, new org.springframework.jdbc.core.namedparam.MapSqlParameterSource("entryId", entryId), Integer.class);
            if (valueCount != null && valueCount > 0) {
                throw new ConflictException(
                        ErrorCode.ERR_CONFLICT,
                        "Cannot remove: saved draft values exist; use Reassign");
            }
        }

        Instant now = Instant.now(clock);
        String trimmedReason = req.reason().trim();
        boolean closed = repository.close(
                entryId, DailyPriorityStatus.REMOVED, trimmedReason, actor.userId(), req.version(), now);
        if (!closed) {
            throw new ConflictException(ErrorCode.ERR_CONFLICT, "Concurrent modification while removing entry");
        }

        if (jdbc != null) {
            jdbc.update("""
                    UPDATE piece_operations
                    SET status = CASE WHEN status = 'OPENED' THEN 'READY' ELSE status END,
                        daily_priority_entry_id = NULL,
                        scheduled_at = NULL,
                        scheduled_by = NULL,
                        scheduled_operator_id = NULL,
                        scheduled_machine_id = NULL,
                        version = version + 1
                    WHERE daily_priority_entry_id = :entryId
                      AND status IN ('WAITING', 'READY', 'PENDING', 'OPENED')
                    """, new org.springframework.jdbc.core.namedparam.MapSqlParameterSource("entryId", entryId));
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
    public DailyPriorityEntryResponse reassign(
            UUID entryId, ReassignDailyPriorityRequest req, AuthenticatedUser actor) {
        Objects.requireNonNull(entryId, "entryId must not be null");
        Objects.requireNonNull(req, "request must not be null");
        Objects.requireNonNull(actor, "actor must not be null");

        if (req.reason() == null || req.reason().trim().length() < DailyPriorityEntry.MIN_REMOVAL_REASON_TRIMMED_LENGTH) {
            throw new ValidationException("reason must be longer than 10 non-whitespace characters");
        }

        DailyPriorityRepository.EntryReassignContext ctx = repository
                .findEntryReassignContext(entryId)
                .orElseThrow(() -> new NotFoundException("Daily priority entry not found: " + entryId));

        DailyPriorityEntry entry = ctx.entry();
        if (entry.status() != DailyPriorityStatus.ACTIVE) {
            throw new ConflictException(ErrorCode.ERR_CONFLICT, "Daily priority entry is not ACTIVE");
        }
        if (entry.operatorId().equals(req.newOperatorId())) {
            throw new BusinessRuleException("New operator must be different from current operator");
        }
        if (entry.version() != req.version()) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Stale version for entry " + entryId + ": expected " + entry.version() + ", got " + req.version());
        }

        boolean currentAssigneeActive = ctx.currentAssigneeActive();
        DailyPriorityRepository.ProductStepEligibility step = ctx.step();
        if (step.startedPieceCount() > 0 && currentAssigneeActive) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "OPERATION_ALREADY_STARTED: Cannot reassign once the operation has started unless current assignee is inactive");
        }

        if (!"ACTIVE".equals(step.scStatus())) {
            throw new BusinessRuleException("SIZE_CARD_NOT_ACTIVE");
        }
        if (!"OPERATION".equals(step.nodeType()) || step.operationId() == null) {
            throw new BusinessRuleException("NOT_AN_OPERATION_STEP");
        }
        if (!"IN_HOUSE".equals(step.operationKind()) && !"VENDOR".equals(step.operationKind())) {
            throw new BusinessRuleException("NON_IN_HOUSE_OPERATION");
        }
        if (!step.operationActive()) {
            throw new BusinessRuleException("OPERATION_INACTIVE");
        }
        if (currentAssigneeActive && step.readyPieceCount() <= 0) {
            throw new BusinessRuleException(step.materialIssued() ? "NO_READY_PIECES" : "AWAITING_MATERIAL");
        }
        if (ctx.otherActiveOperatorExists()) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Another operator already has an ACTIVE entry for this product-line operation on " + entry.priorityDate());
        }

        DailyPriorityRepository.OperatorEligibility newOp = repository
                .findOperatorEligibility(req.newOperatorId(), step.sectionId())
                .orElseThrow(() -> new NotFoundException("Target operator not found"));
        if (!newOp.active()) {
            throw new BusinessRuleException("Target operator user is inactive");
        }
        if (!newOp.hasOperatorRole()) {
            throw new BusinessRuleException("Target user does not hold the OPERATOR role");
        }
        if (!newOp.assignedToSection()) {
            throw new BusinessRuleException("Target operator is not assigned to the operation's section");
        }

        // Deadlock-free lock order: lock ACTIVE rows of both operators ordered by operator_id ASC
        List<DailyPriorityEntry> lockedRows = repository.lockActiveByDateAndOperatorsOrdered(
                entry.priorityDate(), entry.operatorId(), req.newOperatorId());

        DailyPriorityEntry lockedEntry = lockedRows.stream()
                .filter(e -> e.id().equals(entryId))
                .findFirst()
                .orElseThrow(() -> new ConflictException(ErrorCode.ERR_CONFLICT, "Daily priority entry is no longer ACTIVE"));
        if (lockedEntry.version() != req.version()) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Stale version for entry " + entryId + ": expected " + lockedEntry.version() + ", got " + req.version());
        }

        boolean duplicateOnTarget = lockedRows.stream()
                .anyMatch(e -> e.operatorId().equals(req.newOperatorId())
                        && e.scProductId().equals(entry.scProductId())
                        && e.snapshotStepId().equals(entry.snapshotStepId()));
        if (duplicateOnTarget) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Target operator already has an ACTIVE entry for this product-line operation");
        }

        int nextRank = lockedRows.stream()
                .filter(e -> e.operatorId().equals(req.newOperatorId()))
                .mapToInt(e -> e.priorityRank())
                .max()
                .orElse(0) + 1;

        Instant now = Instant.now(clock);
        String trimmedReason = req.reason().trim();
        boolean updated = repository.reassignEntry(
                entryId, req.newOperatorId(), nextRank, req.version(), actor.userId(), now);
        if (!updated) {
            throw new ConflictException(ErrorCode.ERR_CONFLICT, "Concurrent modification while reassigning entry");
        }

        if (jdbc != null) {
            List<UUID> unfinishedIds = jdbc.queryForList("""
                    SELECT id FROM piece_operations
                    WHERE daily_priority_entry_id = :entryId
                      AND status IN ('WAITING', 'PENDING', 'READY', 'OPENED', 'IN_PROGRESS')
                    ORDER BY id ASC
                    FOR UPDATE
                    """, new org.springframework.jdbc.core.namedparam.MapSqlParameterSource("entryId", entryId), UUID.class);
            if (!unfinishedIds.isEmpty()) {
                if (pieceEntryLinker != null) {
                    pieceEntryLinker.linkSpecificUnfinishedPieces(entryId, unfinishedIds, req.newOperatorId(), false, false);
                } else {
                    jdbc.update("""
                            UPDATE piece_operations
                            SET scheduled_operator_id = :newOperatorId,
                                version = version + 1
                            WHERE id IN (:ids)
                            """, new org.springframework.jdbc.core.namedparam.MapSqlParameterSource()
                            .addValue("newOperatorId", req.newOperatorId())
                            .addValue("ids", unfinishedIds));
                    jdbc.update("""
                            UPDATE daily_priority_entries
                            SET target_quantity = :qty, updated_at = NOW()
                            WHERE id = :entryId
                            """, new org.springframework.jdbc.core.namedparam.MapSqlParameterSource()
                            .addValue("qty", unfinishedIds.size())
                            .addValue("entryId", entryId));
                }
            }
        }

        auditService.record(
                new AuditEvent(
                        AuditAction.REASSIGNMENT,
                        "DAILY_PRIORITY_ENTRY",
                        entryId.toString(),
                        entry.scId(),
                        Map.of(
                                "operatorId", entry.operatorId().toString(),
                                "priorityRank", entry.priorityRank()),
                        Map.of(
                                "operatorId", req.newOperatorId().toString(),
                                "priorityRank", nextRank,
                                "inactiveAssigneeException", !currentAssigneeActive),
                        trimmedReason),
                actor.userId(),
                primaryRole(actor));

        DailyPriorityEntry reassigned = new DailyPriorityEntry(
                entry.id(),
                entry.scId(),
                entry.scProductId(),
                entry.snapshotStepId(),
                entry.operationId(),
                req.newOperatorId(),
                entry.priorityDate(),
                nextRank,
                entry.targetQuantity(),
                entry.pmNote(),
                DailyPriorityStatus.ACTIVE,
                null,
                null,
                null,
                null,
                null,
                entry.createdBy(),
                actor.userId(),
                entry.version() + 1,
                entry.createdAt(),
                now,
                entry.isReleased(),
                entry.releasedBy(),
                entry.releasedAt());
        if (eventPublisher != null) {
            eventPublisher.publishEvent(new DailyPriorityAssignedEvent(
                    reassigned.operatorId(), reassigned.id(), step.sectionId(), 1));
        }
        return toResponse(
                reassigned,
                step.scNumber(),
                step.productName(),
                step.productQuantity(),
                step.stepOrder(),
                step.operationCode(),
                step.operationName(),
                step.sectionId(),
                newOp.name(),
                false);
    }

    @Transactional
    public ReassignFromInactiveResponse reassignFromInactive(
            ReassignFromInactiveRequest req, AuthenticatedUser actor) {
        Objects.requireNonNull(req, "request must not be null");
        Objects.requireNonNull(actor, "actor must not be null");

        if (req.reason() == null || req.reason().trim().length() < DailyPriorityEntry.MIN_REMOVAL_REASON_TRIMMED_LENGTH) {
            throw new ValidationException("reason must be longer than 10 non-whitespace characters");
        }
        if (req.fromDate() != null && req.toDate() != null && req.fromDate().isAfter(req.toDate())) {
            throw new ValidationException("fromDate must not be after toDate");
        }
        if (req.fromOperatorId().equals(req.toOperatorId())) {
            throw new BusinessRuleException("fromOperatorId and toOperatorId must be different");
        }

        DailyPriorityRepository.OperatorStatusSummary fromOp = repository
                .findOperatorStatusSummary(req.fromOperatorId())
                .orElseThrow(() -> new NotFoundException("Source operator not found: " + req.fromOperatorId()));
        if (fromOp.active()) {
            throw new BusinessRuleException("Source operator must be inactive for bulk reassignment");
        }

        DailyPriorityRepository.OperatorStatusSummary toOp = repository
                .findOperatorStatusSummary(req.toOperatorId())
                .orElseThrow(() -> new NotFoundException("Target operator not found: " + req.toOperatorId()));
        if (!toOp.active()) {
            throw new BusinessRuleException("Target operator must be active");
        }
        if (!toOp.hasOperatorRole()) {
            throw new BusinessRuleException("Target user does not hold the OPERATOR role");
        }

        List<DailyPriorityEntry> sourceEntries = repository.lockActiveEntriesForOperatorAndDateRange(
                req.fromOperatorId(), req.fromDate(), req.toDate());
        if (sourceEntries.isEmpty()) {
            return new ReassignFromInactiveResponse(
                    req.fromOperatorId(), req.toOperatorId(), 0, List.of(), List.of());
        }

        Map<LocalDate, List<DailyPriorityEntry>> targetLockedByDate = new HashMap<>();
        Map<LocalDate, Integer> nextRankByDate = new HashMap<>();
        Set<UUID> stepIds = sourceEntries.stream().map(e -> e.snapshotStepId()).collect(java.util.stream.Collectors.toSet());
        Set<LocalDate> dates = sourceEntries.stream().map(e -> e.priorityDate()).collect(java.util.stream.Collectors.toSet());
        Map<UUID, DailyPriorityRepository.ProductStepEligibility> stepMap = repository.findProductStepEligibilities(stepIds);
        Set<UUID> toOpSections = repository.findOperatorSectionIds(req.toOperatorId());
        Set<String> conflictingStepKeys = repository.findConflictingActiveStepsForDates(dates, stepIds, req.fromOperatorId());

        List<DailyPriorityRepository.ReassignUpdate> updates = new ArrayList<>();
        List<DailyPriorityEntryResponse> movedResponses = new ArrayList<>();
        List<ReassignFromInactiveResponse.SkippedReassignItem> skipped = new ArrayList<>();
        Instant now = Instant.now(clock);
        String trimmedReason = req.reason().trim();

        for (DailyPriorityEntry src : sourceEntries) {
            DailyPriorityRepository.ProductStepEligibility step = stepMap.get(src.snapshotStepId());
            if (step == null) {
                skipped.add(new ReassignFromInactiveResponse.SkippedReassignItem(
                        src.id(), src.priorityDate(), src.scProductId(), src.snapshotStepId(), "STEP_NOT_FOUND"));
                continue;
            }
            if (!"ACTIVE".equals(step.scStatus())) {
                skipped.add(new ReassignFromInactiveResponse.SkippedReassignItem(
                        src.id(), src.priorityDate(), src.scProductId(), src.snapshotStepId(), "SIZE_CARD_NOT_ACTIVE"));
                continue;
            }
            if ((!"IN_HOUSE".equals(step.operationKind()) && !"VENDOR".equals(step.operationKind())) || !step.operationActive()) {
                skipped.add(new ReassignFromInactiveResponse.SkippedReassignItem(
                        src.id(), src.priorityDate(), src.scProductId(), src.snapshotStepId(), "OPERATION_INELIGIBLE"));
                continue;
            }

            if (!toOpSections.contains(step.sectionId())) {
                skipped.add(new ReassignFromInactiveResponse.SkippedReassignItem(
                        src.id(), src.priorityDate(), src.scProductId(), src.snapshotStepId(), "TARGET_OPERATOR_NOT_IN_SECTION"));
                continue;
            }

            List<DailyPriorityEntry> targetRows = targetLockedByDate.computeIfAbsent(
                    src.priorityDate(),
                    d -> repository.lockActiveByDateAndOperatorsOrdered(d, req.fromOperatorId(), req.toOperatorId())
                            .stream()
                            .filter(e -> e.operatorId().equals(req.toOperatorId()))
                            .collect(java.util.stream.Collectors.toCollection(ArrayList::new)));

            boolean duplicate = targetRows.stream()
                    .anyMatch(e -> e.scProductId().equals(src.scProductId())
                            && e.snapshotStepId().equals(src.snapshotStepId()));
            if (duplicate) {
                skipped.add(new ReassignFromInactiveResponse.SkippedReassignItem(
                        src.id(), src.priorityDate(), src.scProductId(), src.snapshotStepId(), "ALREADY_PRIORITIZED_ON_TARGET"));
                continue;
            }
            if (conflictingStepKeys.contains(src.priorityDate() + ":" + src.snapshotStepId())) {
                skipped.add(new ReassignFromInactiveResponse.SkippedReassignItem(
                        src.id(), src.priorityDate(), src.scProductId(), src.snapshotStepId(), "OTHER_OPERATOR_ACTIVE"));
                continue;
            }

            int nextRank = nextRankByDate.computeIfAbsent(
                    src.priorityDate(),
                    d -> targetRows.stream().mapToInt(e -> e.priorityRank()).max().orElse(0)) + 1;
            nextRankByDate.put(src.priorityDate(), nextRank);

            updates.add(new DailyPriorityRepository.ReassignUpdate(
                    src.id(), req.toOperatorId(), nextRank, src.version()));
            DailyPriorityEntry moved = new DailyPriorityEntry(
                    src.id(), src.scId(), src.scProductId(), src.snapshotStepId(), src.operationId(),
                    req.toOperatorId(), src.priorityDate(), nextRank, src.targetQuantity(), src.pmNote(),
                    DailyPriorityStatus.ACTIVE, null, null, null, null, null,
                    src.createdBy(), actor.userId(), src.version() + 1, src.createdAt(), now,
                    src.isReleased(), src.releasedBy(), src.releasedAt());
            targetRows.add(moved);
            movedResponses.add(toResponse(
                    moved, step.scNumber(), step.productName(), step.productQuantity(), step.stepOrder(),
                    step.operationCode(), step.operationName(), step.sectionId(), toOp.name(), false));
        }

        if (!skipped.isEmpty()) {
            String details = skipped.stream()
                    .map(s -> s.entryId() + "(" + s.priorityDate() + "):" + s.reason())
                    .collect(java.util.stream.Collectors.joining(", "));
            throw new BusinessRuleException(
                    "Bulk reassign from inactive operator rejected (all-or-nothing): " + details);
        }

        repository.batchReassignEntries(updates, actor.userId(), now);

        List<AuditEvent> auditEvents = new ArrayList<>(sourceEntries.size() + 1);
        for (int i = 0; i < sourceEntries.size(); i++) {
            DailyPriorityEntry src = sourceEntries.get(i);
            DailyPriorityEntryResponse moved = movedResponses.get(i);
            auditEvents.add(new AuditEvent(
                    AuditAction.REASSIGNMENT,
                    "DAILY_PRIORITY_ENTRY",
                    src.id().toString(),
                    src.scId(),
                    Map.of("operatorId", req.fromOperatorId().toString(), "priorityRank", src.priorityRank()),
                    Map.of("operatorId", req.toOperatorId().toString(), "priorityRank", moved.priorityRank()),
                    trimmedReason));
        }
        auditEvents.add(new AuditEvent(
                AuditAction.REASSIGNMENT,
                "DAILY_PRIORITY_BULK_REASSIGN",
                req.fromOperatorId() + "->" + req.toOperatorId(),
                null,
                Map.of("fromOperatorId", req.fromOperatorId().toString()),
                Map.of("toOperatorId", req.toOperatorId().toString(), "movedCount", movedResponses.size()),
                trimmedReason));
        auditService.recordBatch(auditEvents, actor.userId(), primaryRole(actor));

        return new ReassignFromInactiveResponse(
                req.fromOperatorId(), req.toOperatorId(), movedResponses.size(), movedResponses, List.of());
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
                    opId -> targetExisting.stream().mapToInt(e -> e.priorityRank()).max().orElse(0)) + 1;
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
                    opOpt.get().name(),
                    !opOpt.get().active()));
        }
        repository.createBatch(toCreate);
        if (pieceEntryLinker != null) {
            for (DailyPriorityEntry target : toCreate) {
                // Find matching source entry from yesterday via snapshotStepId + scProductId
                List<DailyPriorityEntry> matching = repository.lockActiveByDateAndOperator(req.sourceDate(), target.operatorId());
                for (DailyPriorityEntry srcEntry : matching) {
                    if (srcEntry.scProductId().equals(target.scProductId())
                            && srcEntry.snapshotStepId().equals(target.snapshotStepId())) {
                        pieceEntryLinker.carryOverUnfinishedFromSource(
                                srcEntry.id(), target.id(), target.operatorId());
                        break;
                    }
                }
            }
        }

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
                            row.availableCount(),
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
        if (!"IN_HOUSE".equals(step.operationKind()) && !"VENDOR".equals(step.operationKind())) {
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
        if (!"IN_HOUSE".equals(row.operationKind()) && !"VENDOR".equals(row.operationKind())) {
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
                row.operatorName(),
                row.assigneeInactive());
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
            String operatorName,
            boolean assigneeInactive) {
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
                assigneeInactive,
                e.priorityDate(),
                e.priorityRank(),
                e.targetQuantity(),
                e.pmNote(),
                e.status().name(),
                e.removalReason(),
                e.closedReason(),
                e.version(),
                e.createdAt(),
                e.updatedAt(),
                e.isReleased(),
                e.releasedBy(),
                e.releasedAt());
    }
}
