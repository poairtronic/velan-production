package com.velan.production.quality.internal.application;

import com.velan.production.quality.api.DecideQcExceptionCommand;
import com.velan.production.quality.api.QcPendingDispositionEvent;
import com.velan.production.quality.api.DecideQcExceptionResponse;
import com.velan.production.quality.api.QcExceptionRecord;
import com.velan.production.quality.api.domain.QcExceptionStatus;
import com.velan.production.quality.internal.domain.QcExceptionRepository;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.idempotency.IdempotencyService;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionService;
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
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

@Service
public class QcExceptionService {

    public static final String PERMISSION_QC_DISPOSITION_DECIDE = "QC_DISPOSITION_DECIDE";
    public static final int MIN_REASON_LENGTH_EXCLUSIVE = 10;
    public static final String DEFAULT_QC_FAIL_REASON = "QC dynamic tolerance failure";

    private final QcExceptionRepository repository;
    private final PermissionService permissionService;
    private final IdempotencyService idempotencyService;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final ApplicationEventPublisher eventPublisher;

    @Autowired
    public QcExceptionService(
            QcExceptionRepository repository,
            ObjectProvider<PermissionService> permissionServiceProvider,
            ObjectProvider<IdempotencyService> idempotencyServiceProvider,
            AuditService auditService,
            ObjectProvider<ObjectMapper> objectMapperProvider,
            ObjectProvider<Clock> clockProvider,
            ObjectProvider<ApplicationEventPublisher> eventPublisherProvider) {
        this(
                repository,
                permissionServiceProvider != null ? permissionServiceProvider.getIfAvailable() : null,
                idempotencyServiceProvider != null ? idempotencyServiceProvider.getIfAvailable() : null,
                auditService,
                objectMapperProvider != null
                        ? objectMapperProvider.getIfAvailable(() -> JsonMapper.builder().build())
                        : JsonMapper.builder().build(),
                clockProvider != null ? clockProvider.getIfAvailable(Clock::systemUTC) : Clock.systemUTC(),
                eventPublisherProvider != null ? eventPublisherProvider.getIfAvailable() : null);
    }

    public QcExceptionService(
            QcExceptionRepository repository,
            PermissionService permissionService,
            IdempotencyService idempotencyService,
            AuditService auditService,
            ObjectMapper objectMapper,
            Clock clock) {
        this(repository, permissionService, idempotencyService, auditService, objectMapper, clock, null);
    }

    public QcExceptionService(
            QcExceptionRepository repository,
            PermissionService permissionService,
            IdempotencyService idempotencyService,
            AuditService auditService,
            ObjectMapper objectMapper,
            Clock clock,
            ApplicationEventPublisher eventPublisher) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.permissionService = permissionService;
        this.idempotencyService = idempotencyService;
        this.auditService = Objects.requireNonNull(auditService, "auditService must not be null");
        this.objectMapper = objectMapper != null ? objectMapper : JsonMapper.builder().build();
        this.clock = clock != null ? clock : Clock.systemUTC();
        this.eventPublisher = eventPublisher;
    }

    @Transactional(readOnly = true)
    public List<QcExceptionRepository.QuarantinedPieceItem> listQuarantined(
            UUID scId,
            UUID scProductId,
            UUID snapshotStepId,
            QcExceptionStatus status,
            int page,
            int size) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(Math.max(1, size), 200);
        return repository.findQuarantinedForPm(scId, scProductId, snapshotStepId, status, safePage * safeSize, safeSize);
    }

    @Transactional
    public QcExceptionRecord getDetail(UUID exceptionId) {
        Objects.requireNonNull(exceptionId, "exceptionId must not be null");
        return repository.lockExceptionForDecision(exceptionId)
                .orElseThrow(() -> new NotFoundException("QC exception not found"));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public List<UUID> createForFailedOperations(List<UUID> pieceOperationIds, UUID actorId, Instant occurredAt) {
        return createForFailedOperations(pieceOperationIds, actorId, occurredAt, Map.of());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public List<UUID> createForFailedOperations(
            List<UUID> pieceOperationIds,
            UUID actorId,
            Instant occurredAt,
            Map<UUID, String> reasonsByPieceOpId) {
        Objects.requireNonNull(actorId, "actorId must not be null");
        Objects.requireNonNull(occurredAt, "occurredAt must not be null");
        if (pieceOperationIds == null || pieceOperationIds.isEmpty()) {
            return List.of();
        }
        List<UUID> uniqueIds = new ArrayList<>(new LinkedHashSet<>(pieceOperationIds));
        if (uniqueIds.contains(null)) {
            throw new ValidationException("pieceOperationIds must not contain null entries");
        }
        if (uniqueIds.size() > QcExceptionRepository.MAX_BATCH_PIECES) {
            throw new ValidationException("At most " + QcExceptionRepository.MAX_BATCH_PIECES + " exceptions may be created at once");
        }

        List<QcExceptionRepository.FailedPieceOpContext> contexts = repository.loadFailedPieceOpContexts(uniqueIds);
        if (contexts.size() != uniqueIds.size()) {
            throw new NotFoundException("One or more failed piece operations were not found");
        }
        for (QcExceptionRepository.FailedPieceOpContext ctx : contexts) {
            if (ctx.hasOpenException()) {
                throw new ConflictException(
                        "Piece " + ctx.pieceId() + " already has an open/decided QC exception");
            }
        }

        List<UUID> createdIds = (reasonsByPieceOpId == null || reasonsByPieceOpId.isEmpty())
                ? repository.createExceptionsForFailedPieceOperations(
                        contexts, DEFAULT_QC_FAIL_REASON, actorId, occurredAt)
                : repository.createExceptionsForFailedPieceOperationsWithReasons(
                        contexts, reasonsByPieceOpId, DEFAULT_QC_FAIL_REASON, actorId, occurredAt);
        // S6: QC fail items belong in Attention (/quality/attention), not RM Intake & Attention.
        if (eventPublisher != null && !createdIds.isEmpty()) {
            UUID submitId = UUID.randomUUID();
            Map<List<UUID>, Long> countsByScAndProduct = contexts.stream()
                    .collect(java.util.stream.Collectors.groupingBy(
                            ctx -> List.of(ctx.scId(), ctx.scProductId()),
                            java.util.stream.Collectors.counting()));
            countsByScAndProduct.forEach((key, count) -> eventPublisher.publishEvent(
                    new QcPendingDispositionEvent(key.get(0), key.get(1), submitId, count.intValue())));
        }
        return createdIds;
    }

    @Transactional
    public DecideQcExceptionResponse decide(
            DecideQcExceptionCommand command,
            String idempotencyKey,
            AuthenticatedUser actor) {
        Objects.requireNonNull(command, "command must not be null");
        Objects.requireNonNull(actor, "actor must not be null");

        if (permissionService != null && !permissionService.has(PERMISSION_QC_DISPOSITION_DECIDE)) {
            throw new AccessDeniedException("Missing permission: " + PERMISSION_QC_DISPOSITION_DECIDE);
        }
        String trimmedKey = idempotencyKey == null ? "" : idempotencyKey.trim();
        if (trimmedKey.isEmpty()) {
            throw new ValidationException("Idempotency-Key header is required");
        }
        if (command.exceptionId() == null || command.disposition() == null) {
            throw new ValidationException("exceptionId and disposition are required");
        }
        String trimmedReason = command.reason() == null ? "" : command.reason().trim();
        if (command.disposition() == com.velan.production.quality.api.domain.PmDispositionType.CONTINUE
                && trimmedReason.isEmpty()) {
            throw new ValidationException("Reason is required for Accept as is (CONTINUE)");
        }

        String scopedKey = QcExecutionSupport.sha256Hex(actor.userId() + ":QC_DISPOSITION:" + trimmedKey);
        String requestHash = QcExecutionSupport.sha256Hex(
                command.exceptionId() + ":" + command.disposition().name() + ":" + trimmedReason);

        if (idempotencyService != null) {
            Optional<String> replay = idempotencyService.begin(scopedKey, requestHash);
            if (replay.isPresent()) {
                return deserialize(replay.get());
            }
        }

        QcExceptionRecord current = repository.lockExceptionForDecision(command.exceptionId())
                .orElseThrow(() -> new NotFoundException("QC exception not found"));

        if (current.status() != QcExceptionStatus.OPEN && current.status() != QcExceptionStatus.DECIDED) {
            throw new ConflictException(
                    "QC exception cannot be decided or changed in status " + current.status());
        }
        if (command.expectedVersion() != null && !command.expectedVersion().equals(current.version())) {
            throw new ConflictException(
                    "QC exception version mismatch: expected " + command.expectedVersion() + " but was " + current.version());
        }

        Instant now = Instant.now(clock);
        UUID dispositionId = UUID.randomUUID();
        repository.appendDispositionHistory(
                dispositionId,
                current.scId(),
                current.id(),
                current.pieceId(),
                current.pieceOperationId(),
                command.disposition(),
                trimmedReason,
                actor.userId(),
                now);

        int updated = repository.recordDisposition(current.id(), current.version());
        if (updated != 1) {
            throw new ConflictException("Concurrent modification on QC exception " + current.id());
        }

        int historyCount = repository.countDispositionHistory(current.id());

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("disposition", command.disposition().name());
        details.put("previousDisposition", current.currentDisposition() != null ? current.currentDisposition().name() : null);
        details.put("previousStatus", current.status().name());
        details.put("reason", trimmedReason);
        details.put("historyCount", historyCount);

        auditService.record(new AuditEvent(
                AuditAction.STATUS_CHANGE,
                "QC_EXCEPTION",
                current.id().toString(),
                actor.userId(),
                Map.of("status", current.status().name()),
                details,
                trimmedReason));

        DecideQcExceptionResponse response = new DecideQcExceptionResponse(
                current.id(),
                current.scId(),
                current.pieceId(),
                current.pieceOperationId(),
                QcExceptionStatus.DECIDED,
                command.disposition(),
                trimmedReason,
                actor.userId(),
                now,
                current.version() + 1,
                historyCount);

        if (idempotencyService != null) {
            idempotencyService.complete(scopedKey, serialize(response));
        }
        return response;
    }

    private String serialize(DecideQcExceptionResponse response) {
        try {
            return objectMapper.writeValueAsString(response);
        } catch (JacksonException e) {
            throw new IllegalStateException("Failed to serialize DecideQcExceptionResponse", e);
        }
    }

    private DecideQcExceptionResponse deserialize(String json) {
        try {
            return objectMapper.readValue(json, DecideQcExceptionResponse.class);
        } catch (JacksonException e) {
            throw new IllegalStateException("Failed to deserialize DecideQcExceptionResponse", e);
        }
    }
}
