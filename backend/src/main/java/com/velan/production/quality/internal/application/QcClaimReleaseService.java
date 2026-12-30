package com.velan.production.quality.internal.application;

import com.velan.production.quality.api.ReleaseQcPieceOperationsRequest;
import com.velan.production.quality.api.ReleaseQcPieceOperationsResponse;
import com.velan.production.quality.internal.domain.QcExecutionRepository;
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
import com.velan.production.shared.security.PermissionService;
import com.velan.production.shared.security.SectionScope;
import com.velan.production.shared.security.SectionScopeResolver;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

@Service
public class QcClaimReleaseService {

    public static final int MAX_RELEASE_BATCH = QcExecutionRepository.MAX_BATCH_PIECES;
    public static final int MIN_REASON_LENGTH_EXCLUSIVE = 10;
    public static final String PERMISSION_SUPERVISOR_RELEASE = "PLANNING_MANAGE";

    private final QcExecutionRepository repository;
    private final SectionScopeResolver sectionScopeResolver;
    private final PermissionService permissionService;
    private final IdempotencyService idempotencyService;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Autowired
    public QcClaimReleaseService(
            QcExecutionRepository repository,
            SectionScopeResolver sectionScopeResolver,
            ObjectProvider<PermissionService> permissionServiceProvider,
            ObjectProvider<IdempotencyService> idempotencyServiceProvider,
            AuditService auditService,
            ObjectProvider<ObjectMapper> objectMapperProvider,
            ObjectProvider<Clock> clockProvider) {
        this(
                repository,
                sectionScopeResolver,
                permissionServiceProvider != null ? permissionServiceProvider.getIfAvailable() : null,
                idempotencyServiceProvider != null ? idempotencyServiceProvider.getIfAvailable() : null,
                auditService,
                objectMapperProvider != null
                        ? objectMapperProvider.getIfAvailable(() -> JsonMapper.builder().build())
                        : JsonMapper.builder().build(),
                clockProvider != null ? clockProvider.getIfAvailable(Clock::systemUTC) : Clock.systemUTC());
    }

    public QcClaimReleaseService(
            QcExecutionRepository repository,
            SectionScopeResolver sectionScopeResolver,
            PermissionService permissionService,
            IdempotencyService idempotencyService,
            AuditService auditService,
            ObjectMapper objectMapper,
            Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.sectionScopeResolver = Objects.requireNonNull(sectionScopeResolver, "sectionScopeResolver must not be null");
        this.permissionService = permissionService;
        this.idempotencyService = idempotencyService;
        this.auditService = Objects.requireNonNull(auditService, "auditService must not be null");
        this.objectMapper = objectMapper != null ? objectMapper : JsonMapper.builder().build();
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    @Transactional
    public ReleaseQcPieceOperationsResponse release(
            ReleaseQcPieceOperationsRequest request,
            String idempotencyKey,
            AuthenticatedUser actor) {
        Objects.requireNonNull(request, "request must not be null");
        Objects.requireNonNull(actor, "actor must not be null");

        String trimmedKey = idempotencyKey == null ? "" : idempotencyKey.trim();
        if (trimmedKey.isEmpty()) {
            throw new ValidationException("Idempotency-Key header is required");
        }
        if (request.scProductId() == null || request.snapshotStepId() == null) {
            throw new ValidationException("scProductId and snapshotStepId are required");
        }
        if (request.pieceOperationIds() == null || request.pieceOperationIds().isEmpty()) {
            throw new ValidationException("pieceOperationIds must not be empty");
        }
        List<UUID> requestedIds = new ArrayList<>(new LinkedHashSet<>(request.pieceOperationIds()));
        if (requestedIds.contains(null)) {
            throw new ValidationException("pieceOperationIds must not contain null entries");
        }
        if (requestedIds.size() > MAX_RELEASE_BATCH) {
            throw new ValidationException("At most " + MAX_RELEASE_BATCH + " piece operations may be released in one request");
        }
        String trimmedReason = request.reason() == null ? "" : request.reason().trim();
        if (trimmedReason.length() <= MIN_REASON_LENGTH_EXCLUSIVE) {
            throw new ValidationException("Release reason is required and must be over 10 characters");
        }

        String scopedKey = QcExecutionSupport.sha256Hex(actor.userId() + ":QC_CLAIM_RELEASE:" + trimmedKey);
        String requestHash = QcExecutionSupport.sha256Hex(
                request.scProductId() + ":" + request.snapshotStepId() + ":" + trimmedReason + ":"
                        + requestedIds.stream().map(id -> id.toString()).collect(Collectors.joining(",")));

        if (idempotencyService != null) {
            Optional<String> replay = idempotencyService.begin(scopedKey, requestHash);
            if (replay.isPresent()) {
                return deserialize(replay.get());
            }
        }

        SectionScope scope = QcExecutionSupport.resolveFailClosedScope(sectionScopeResolver, actor);

        // SQL 1: lock step context
        QcExecutionRepository.QcStepContextRow stepCtx = repository
                .lockStepContext(request.scProductId(), request.snapshotStepId())
                .orElseThrow(() -> new NotFoundException(
                        "Step not found for scProductId=" + request.scProductId()
                                + " and snapshotStepId=" + request.snapshotStepId()));
        QcExecutionSupport.enforceSectionAccess(scope, stepCtx);
        QcExecutionSupport.requireSupportedActiveStep(stepCtx);

        // SQL 2: lock piece operations
        List<QcExecutionRepository.QcPieceOperationRow> lockedRows =
                repository.lockPieceOperationsForQcOpen(requestedIds);
        Map<UUID, QcExecutionRepository.QcPieceOperationRow> rowById = new LinkedHashMap<>();
        for (QcExecutionRepository.QcPieceOperationRow row : lockedRows) {
            rowById.put(row.id(), row);
        }

        List<UUID> missingIds = new ArrayList<>();
        for (UUID id : requestedIds) {
            if (!rowById.containsKey(id)) {
                missingIds.add(id);
            }
        }
        if (!missingIds.isEmpty()) {
            throw new NotFoundException("Piece operation(s) not found: " + missingIds);
        }

        List<String> ruleFailures = new ArrayList<>();
        boolean needsSupervisor = false;
        for (UUID id : requestedIds) {
            QcExecutionRepository.QcPieceOperationRow row = rowById.get(id);
            if (!request.scProductId().equals(row.scProductId())
                    || !request.snapshotStepId().equals(row.snapshotStepId())) {
                ruleFailures.add(QcExecutionSupport.label(row) + ": does not belong to (scProductId, snapshotStepId)");
                continue;
            }
            if (!QcExecutionSupport.ALLOWED_PIECE_STATUSES.contains(row.pieceStatus())) {
                ruleFailures.add(QcExecutionSupport.label(row) + ": piece status is " + row.pieceStatus());
                continue;
            }
            if (!QcExecutionSupport.STATUS_QC_IN_PROGRESS.equals(row.status())) {
                ruleFailures.add(QcExecutionSupport.label(row) + ": operation status is " + row.status()
                        + " (must be QC_IN_PROGRESS)");
                continue;
            }
            if (!actor.userId().equals(row.qcStartedBy())) {
                needsSupervisor = true;
            }
        }

        if (!ruleFailures.isEmpty()) {
            throw new BusinessRuleException("Cannot release QC claim: " + String.join("; ", ruleFailures));
        }

        if (needsSupervisor) {
            boolean isSupervisor = permissionService != null
                    && permissionService.hasPermission(actor.userId(), PERMISSION_SUPERVISOR_RELEASE);
            if (!isSupervisor) {
                throw new AccessDeniedException(
                        "Only the claiming QC user or a supervisor with "
                                + PERMISSION_SUPERVISOR_RELEASE + " may release claimed piece operations");
            }
        }

        Instant now = Instant.now(clock);
        List<QcExecutionRepository.QcPieceOperationReleaseUpdate> releaseUpdates =
                new ArrayList<>(requestedIds.size());
        List<QcExecutionRepository.QcPieceEventInsert> events = new ArrayList<>(requestedIds.size());
        List<ReleaseQcPieceOperationsResponse.ReleasedQcPieceOperationItem> responseItems =
                new ArrayList<>(requestedIds.size());

        for (UUID id : requestedIds) {
            QcExecutionRepository.QcPieceOperationRow row = rowById.get(id);
            String targetStatus = resolveRestoredStatus(
                    stepCtx.operationKind(), row.vendorDcTrackerId(), row.vendorMarkId());
            releaseUpdates.add(new QcExecutionRepository.QcPieceOperationReleaseUpdate(row.id(), targetStatus));
            events.add(new QcExecutionRepository.QcPieceEventInsert(
                    UUID.randomUUID(),
                    row.scId(),
                    row.pieceId(),
                    row.id(),
                    QcExecutionSupport.EVENT_QC_CLAIM_RELEASED,
                    QcExecutionSupport.STATUS_QC_IN_PROGRESS,
                    targetStatus,
                    actor.userId(),
                    now,
                    trimmedReason));
            responseItems.add(new ReleaseQcPieceOperationsResponse.ReleasedQcPieceOperationItem(
                    row.id(),
                    row.pieceId(),
                    row.serialNumber(),
                    targetStatus,
                    row.qcStartedBy(),
                    row.version() + 1));
        }

        // SQL 3: delete DRAFT measurement_values
        repository.deleteAllDraftMeasurementValues(requestedIds);

        // SQL 4: reset qc_inspections to SCHEDULED
        int releasedInsp = repository.releaseClaimedQcInspections(requestedIds);
        if (releasedInsp != requestedIds.size()) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Concurrent modification while resetting claimed QC inspections");
        }

        // SQL 5: release piece_operations and clear qc_started_*
        int releasedOps = repository.releasePieceOperationsFromQc(releaseUpdates);
        if (releasedOps != requestedIds.size()) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Concurrent modification while releasing QC piece operations");
        }

        // SQL 6: insert piece_events
        repository.insertPieceEvents(events);

        // +1 Audit row
        auditService.record(
                new AuditEvent(
                        AuditAction.STATUS_CHANGE,
                        "QC_PIECE_OPERATION",
                        stepCtx.snapshotStepId().toString(),
                        stepCtx.scId(),
                        Map.of("status", QcExecutionSupport.STATUS_QC_IN_PROGRESS, "count", requestedIds.size()),
                        Map.of(
                                "scProductId", stepCtx.scProductId(),
                                "snapshotStepId", stepCtx.snapshotStepId(),
                                "operationKind", stepCtx.operationKind(),
                                "releasedCount", requestedIds.size(),
                                "pieceOperationIds", requestedIds),
                        trimmedReason),
                actor.userId(),
                QcExecutionSupport.primaryRole(actor));

        ReleaseQcPieceOperationsResponse response = new ReleaseQcPieceOperationsResponse(
                stepCtx.scId(),
                stepCtx.scProductId(),
                stepCtx.snapshotStepId(),
                stepCtx.operationId(),
                stepCtx.sectionId(),
                responseItems.size(),
                List.copyOf(responseItems));

        if (idempotencyService != null) {
            idempotencyService.complete(scopedKey, serialize(response));
        }
        return response;
    }

    private static String resolveRestoredStatus(String operationKind, UUID vendorDcTrackerId, UUID vendorMarkId) {
        return switch (operationKind) {
            case "QC" -> QcExecutionSupport.STATUS_READY;
            case "IN_HOUSE" -> QcExecutionSupport.STATUS_QC_PENDING;
            case "VENDOR" -> (vendorDcTrackerId != null || vendorMarkId != null)
                    ? QcExecutionSupport.STATUS_QC_PENDING
                    : QcExecutionSupport.STATUS_PENDING;
            default -> throw new BusinessRuleException("Unsupported operationKind for QC claim release: " + operationKind);
        };
    }

    private String serialize(ReleaseQcPieceOperationsResponse response) {
        try {
            return objectMapper.writeValueAsString(response);
        } catch (JacksonException ex) {
            throw new IllegalStateException("Failed to serialize QC claim release response", ex);
        }
    }

    private ReleaseQcPieceOperationsResponse deserialize(String json) {
        try {
            return objectMapper.readValue(json, ReleaseQcPieceOperationsResponse.class);
        } catch (JacksonException ex) {
            throw new IllegalStateException("Failed to deserialize cached QC claim release response", ex);
        }
    }
}
