package com.velan.production.quality.internal.application;

import com.velan.production.quality.api.OpenQcPieceOperationsRequest;
import com.velan.production.quality.api.OpenQcPieceOperationsResponse;
import com.velan.production.quality.internal.domain.QcExecutionRepository;
import com.velan.production.quality.internal.domain.QcInspectionDecision;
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
import com.velan.production.shared.security.SectionScope;
import com.velan.production.shared.security.SectionScopeResolver;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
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
public class QcExecutionService {

    public static final int MAX_OPEN_BATCH = QcExecutionRepository.MAX_BATCH_PIECES;
    public static final String EVENT_QC_INSPECTION_OPENED = "QC_INSPECTION_OPENED";

    private static final String STATUS_QC_PENDING = "QC_PENDING";
    private static final String STATUS_QC_IN_PROGRESS = "QC_IN_PROGRESS";
    private static final Set<String> ALLOWED_PIECE_STATUSES = Set.of(
            "IN_PRODUCTION",
            "IN_PRODUCTION_REWORK",
            "IN_PRODUCTION_EXTRA_PROCESS");

    private final QcExecutionRepository repository;
    private final SectionScopeResolver sectionScopeResolver;
    private final IdempotencyService idempotencyService;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Autowired
    public QcExecutionService(
            QcExecutionRepository repository,
            SectionScopeResolver sectionScopeResolver,
            ObjectProvider<IdempotencyService> idempotencyServiceProvider,
            AuditService auditService,
            ObjectProvider<ObjectMapper> objectMapperProvider,
            ObjectProvider<Clock> clockProvider) {
        this(
                repository,
                sectionScopeResolver,
                idempotencyServiceProvider != null ? idempotencyServiceProvider.getIfAvailable() : null,
                auditService,
                objectMapperProvider != null
                        ? objectMapperProvider.getIfAvailable(() -> JsonMapper.builder().build())
                        : JsonMapper.builder().build(),
                clockProvider != null ? clockProvider.getIfAvailable(Clock::systemUTC) : Clock.systemUTC());
    }

    public QcExecutionService(
            QcExecutionRepository repository,
            SectionScopeResolver sectionScopeResolver,
            IdempotencyService idempotencyService,
            AuditService auditService,
            ObjectMapper objectMapper,
            Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.sectionScopeResolver = Objects.requireNonNull(sectionScopeResolver, "sectionScopeResolver must not be null");
        this.idempotencyService = idempotencyService;
        this.auditService = Objects.requireNonNull(auditService, "auditService must not be null");
        this.objectMapper = objectMapper != null ? objectMapper : JsonMapper.builder().build();
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    @Transactional
    public OpenQcPieceOperationsResponse open(
            OpenQcPieceOperationsRequest request,
            String idempotencyKey,
            AuthenticatedUser actor) {
        Objects.requireNonNull(request, "request must not be null");
        Objects.requireNonNull(actor, "actor must not be null");

        String trimmedKey = idempotencyKey == null ? "" : idempotencyKey.trim();
        if (trimmedKey.isEmpty()) {
            throw new ValidationException("Idempotency-Key header is required");
        }
        if (request.scProductId() == null) {
            throw new ValidationException("scProductId is required");
        }
        if (request.snapshotStepId() == null) {
            throw new ValidationException("snapshotStepId is required");
        }
        if (request.pieceOperationIds() == null || request.pieceOperationIds().isEmpty()) {
            throw new ValidationException("pieceOperationIds must not be empty");
        }
        List<UUID> requestedIds = new ArrayList<>(new LinkedHashSet<>(request.pieceOperationIds()));
        if (requestedIds.size() > MAX_OPEN_BATCH) {
            throw new ValidationException("At most " + MAX_OPEN_BATCH + " piece operations may be opened in one request");
        }

        String scopedKey = sha256Hex(actor.userId() + ":QC_PIECE_OP_OPEN:" + trimmedKey);
        String requestHash = sha256Hex(request.scProductId() + ":" + request.snapshotStepId() + ":"
                + requestedIds.stream().map(id -> Objects.toString(id, "")).collect(Collectors.joining(",")));

        if (idempotencyService != null) {
            Optional<String> replay = idempotencyService.begin(scopedKey, requestHash);
            if (replay.isPresent()) {
                return deserialize(replay.get());
            }
        }

        SectionScope scope = sectionScopeResolver.resolve(actor.userId(), actor.roles());
        if (!scope.allSections() && scope.sectionIds().isEmpty()) {
            throw new AccessDeniedException("User has no assigned sections for QC inspection");
        }

        QcExecutionRepository.QcStepContextRow stepCtx = repository
                .lockStepContext(request.scProductId(), request.snapshotStepId())
                .orElseThrow(() -> new NotFoundException(
                        "Step not found for scProductId=" + request.scProductId()
                                + " and snapshotStepId=" + request.snapshotStepId()));

        if (!scope.allSections() && (stepCtx.sectionId() == null || !scope.sectionIds().contains(stepCtx.sectionId()))) {
            throw new AccessDeniedException("User does not have access to operation section " + stepCtx.sectionId());
        }
        if (!"ACTIVE".equals(stepCtx.scStatus())) {
            throw new BusinessRuleException("Size Card is not ACTIVE (status: " + stepCtx.scStatus() + ")");
        }
        if ("VENDOR".equals(stepCtx.operationKind())) {
            throw new BusinessRuleException("VENDOR operations cannot be opened in QC inspection");
        }
        if (!"IN_HOUSE".equals(stepCtx.operationKind())) {
            throw new BusinessRuleException(
                    "Operation kind " + stepCtx.operationKind() + " is not supported for QC open");
        }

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
        List<String> claimConflicts = new ArrayList<>();
        List<UUID> newlyOpeningIds = new ArrayList<>();
        List<QcExecutionRepository.QcPieceOperationRow> alreadyOpenedRows = new ArrayList<>();

        for (UUID id : requestedIds) {
            QcExecutionRepository.QcPieceOperationRow row = rowById.get(id);
            if (!request.scProductId().equals(row.scProductId())
                    || !request.snapshotStepId().equals(row.snapshotStepId())) {
                ruleFailures.add(label(row) + ": does not belong to (scProductId, snapshotStepId)");
                continue;
            }
            if (!ALLOWED_PIECE_STATUSES.contains(row.pieceStatus())) {
                ruleFailures.add(label(row) + ": piece status is " + row.pieceStatus());
                continue;
            }
            if (STATUS_QC_IN_PROGRESS.equals(row.status())) {
                if (actor.userId().equals(row.qcStartedBy())) {
                    alreadyOpenedRows.add(row);
                } else {
                    claimConflicts.add(label(row) + " (claimed by " + holderLabel(row) + ")");
                }
                continue;
            }
            if (!STATUS_QC_PENDING.equals(row.status())) {
                ruleFailures.add(label(row) + ": operation status is " + row.status());
                continue;
            }
            newlyOpeningIds.add(id);
        }

        if (!ruleFailures.isEmpty()) {
            throw new BusinessRuleException("Cannot open QC piece operations: " + String.join("; ", ruleFailures));
        }
        if (!claimConflicts.isEmpty()) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Piece operation(s) already claimed by another QC user: " + String.join("; ", claimConflicts));
        }

        Instant now = Instant.now(clock);
        if (!newlyOpeningIds.isEmpty()) {
            int updated = repository.markPieceOperationsQcInProgress(newlyOpeningIds, actor.userId(), now);
            if (updated != newlyOpeningIds.size()) {
                throw new ConflictException(
                        ErrorCode.ERR_CONFLICT,
                        "Concurrent modification while opening QC piece operations");
            }

            List<QcExecutionRepository.QcInspectionClaimUpsert> claims = new ArrayList<>(newlyOpeningIds.size());
            List<QcExecutionRepository.QcPieceEventInsert> events = new ArrayList<>(newlyOpeningIds.size());
            for (UUID id : newlyOpeningIds) {
                QcExecutionRepository.QcPieceOperationRow row = rowById.get(id);
                claims.add(new QcExecutionRepository.QcInspectionClaimUpsert(
                        UUID.randomUUID(),
                        row.scId(),
                        row.pieceId(),
                        row.id(),
                        actor.userId(),
                        QcInspectionDecision.CLAIMED_IN_PROGRESS,
                        now));
                events.add(new QcExecutionRepository.QcPieceEventInsert(
                        UUID.randomUUID(),
                        row.scId(),
                        row.pieceId(),
                        row.id(),
                        EVENT_QC_INSPECTION_OPENED,
                        STATUS_QC_PENDING,
                        STATUS_QC_IN_PROGRESS,
                        actor.userId(),
                        now,
                        null));
            }
            repository.upsertClaimedQcInspections(claims);
            repository.insertPieceEvents(events);

            auditService.record(
                    new AuditEvent(
                            AuditAction.STATUS_CHANGE,
                            "QC_PIECE_OPERATION",
                            stepCtx.snapshotStepId().toString(),
                            stepCtx.scId(),
                            Map.of("status", STATUS_QC_PENDING, "count", newlyOpeningIds.size()),
                            Map.of(
                                    "status", STATUS_QC_IN_PROGRESS,
                                    "scProductId", stepCtx.scProductId(),
                                    "snapshotStepId", stepCtx.snapshotStepId(),
                                    "pieceOperationIds", newlyOpeningIds),
                            null),
                    actor.userId(),
                    primaryRole(actor));
        }

        List<OpenQcPieceOperationsResponse.OpenedQcPieceOperationItem> items = new ArrayList<>(requestedIds.size());
        Set<UUID> newlyOpenedSet = Set.copyOf(newlyOpeningIds);
        for (UUID id : requestedIds) {
            QcExecutionRepository.QcPieceOperationRow row = rowById.get(id);
            if (newlyOpenedSet.contains(id)) {
                items.add(new OpenQcPieceOperationsResponse.OpenedQcPieceOperationItem(
                        row.id(),
                        row.pieceId(),
                        row.serialNumber(),
                        STATUS_QC_IN_PROGRESS,
                        now,
                        actor.userId(),
                        row.version() + 1));
            } else {
                items.add(new OpenQcPieceOperationsResponse.OpenedQcPieceOperationItem(
                        row.id(),
                        row.pieceId(),
                        row.serialNumber(),
                        row.status(),
                        row.qcStartedAt(),
                        row.qcStartedBy(),
                        row.version()));
            }
        }

        OpenQcPieceOperationsResponse response = new OpenQcPieceOperationsResponse(
                stepCtx.scId(),
                stepCtx.scProductId(),
                stepCtx.snapshotStepId(),
                stepCtx.operationId(),
                stepCtx.sectionId(),
                newlyOpeningIds.size(),
                alreadyOpenedRows.size(),
                List.copyOf(items));

        if (idempotencyService != null) {
            idempotencyService.complete(scopedKey, serialize(response));
        }
        return response;
    }

    private static String label(QcExecutionRepository.QcPieceOperationRow row) {
        return row.serialNumber() != null ? row.serialNumber() + " (" + row.id() + ")" : row.id().toString();
    }

    private static String holderLabel(QcExecutionRepository.QcPieceOperationRow row) {
        if (row.qcStartedByName() != null && !row.qcStartedByName().isBlank()) {
            return row.qcStartedByName() + " (" + row.qcStartedBy() + ")";
        }
        return Objects.toString(row.qcStartedBy(), "unknown");
    }

    private static String primaryRole(AuthenticatedUser actor) {
        return actor.roles() != null && !actor.roles().isEmpty() ? actor.roles().getFirst() : null;
    }

    private String serialize(OpenQcPieceOperationsResponse response) {
        try {
            return objectMapper.writeValueAsString(response);
        } catch (JacksonException ex) {
            throw new IllegalStateException("Failed to serialize QC open response", ex);
        }
    }

    private OpenQcPieceOperationsResponse deserialize(String json) {
        try {
            return objectMapper.readValue(json, OpenQcPieceOperationsResponse.class);
        } catch (JacksonException ex) {
            throw new IllegalStateException("Failed to deserialize cached QC open response", ex);
        }
    }

    private static String sha256Hex(String value) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
