package com.velan.production.quality.internal.application;

import com.velan.production.quality.api.ExceptionExecutionCommand;
import com.velan.production.quality.api.ExceptionExecutionResult;
import com.velan.production.quality.api.ReturnExecutedEvent;
import com.velan.production.quality.api.domain.ExecutionType;
import com.velan.production.quality.internal.domain.ExceptionExecutionRepository;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.idempotency.IdempotencyService;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionService;
import java.time.Clock;
import java.time.Instant;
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
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

@Service
public class ReturnExecutionService {

    public static final String PERMISSION_QC_DISPOSITION_DECIDE = "QC_DISPOSITION_DECIDE";

    private final ExceptionExecutionRepository executionRepository;
    private final PermissionService permissionService;
    private final IdempotencyService idempotencyService;
    private final AuditService auditService;
    private final ApplicationEventPublisher eventPublisher;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Autowired
    public ReturnExecutionService(
            ExceptionExecutionRepository executionRepository,
            ObjectProvider<PermissionService> permissionServiceProvider,
            ObjectProvider<IdempotencyService> idempotencyServiceProvider,
            AuditService auditService,
            ObjectProvider<ApplicationEventPublisher> eventPublisherProvider,
            ObjectProvider<ObjectMapper> objectMapperProvider,
            ObjectProvider<Clock> clockProvider) {
        this(
                executionRepository,
                permissionServiceProvider != null ? permissionServiceProvider.getIfAvailable() : null,
                idempotencyServiceProvider != null ? idempotencyServiceProvider.getIfAvailable() : null,
                auditService,
                eventPublisherProvider != null ? eventPublisherProvider.getIfAvailable() : null,
                objectMapperProvider != null
                        ? objectMapperProvider.getIfAvailable(() -> JsonMapper.builder().build())
                        : JsonMapper.builder().build(),
                clockProvider != null ? clockProvider.getIfAvailable(Clock::systemUTC) : Clock.systemUTC());
    }

    public ReturnExecutionService(
            ExceptionExecutionRepository executionRepository,
            PermissionService permissionService,
            IdempotencyService idempotencyService,
            AuditService auditService,
            ObjectMapper objectMapper,
            Clock clock) {
        this(
                executionRepository,
                permissionService,
                idempotencyService,
                auditService,
                null,
                objectMapper,
                clock);
    }

    public ReturnExecutionService(
            ExceptionExecutionRepository executionRepository,
            PermissionService permissionService,
            IdempotencyService idempotencyService,
            AuditService auditService,
            ApplicationEventPublisher eventPublisher,
            ObjectMapper objectMapper,
            Clock clock) {
        this.executionRepository = Objects.requireNonNull(executionRepository, "executionRepository must not be null");
        this.permissionService = permissionService;
        this.idempotencyService = idempotencyService;
        this.auditService = Objects.requireNonNull(auditService, "auditService must not be null");
        this.eventPublisher = eventPublisher;
        this.objectMapper = objectMapper != null ? objectMapper : JsonMapper.builder().build();
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    @Transactional
    public List<ExceptionExecutionResult> executeBulk(
            List<ExceptionExecutionCommand> commands,
            String idempotencyKey,
            AuthenticatedUser actor) {
        Objects.requireNonNull(actor, "actor must not be null");
        if (permissionService != null && !permissionService.has(PERMISSION_QC_DISPOSITION_DECIDE)) {
            throw new AccessDeniedException("Missing permission: " + PERMISSION_QC_DISPOSITION_DECIDE);
        }
        String trimmedKey = idempotencyKey == null ? "" : idempotencyKey.trim();
        if (trimmedKey.isEmpty()) {
            throw new ValidationException("Idempotency-Key header is required");
        }
        if (commands == null || commands.isEmpty()) {
            throw new ValidationException("At least one exception command is required");
        }
        if (commands.size() > ExceptionExecutionRepository.MAX_BULK_EXECUTE) {
            throw new ValidationException(
                    "At most " + ExceptionExecutionRepository.MAX_BULK_EXECUTE + " exceptions may be executed at once");
        }

        UUID sharedTarget = commands.get(0).targetSnapshotStepId();
        for (ExceptionExecutionCommand cmd : commands) {
            if (cmd.executionType() != ExecutionType.RETURN) {
                throw new ValidationException("ExecutionType must be RETURN");
            }
            if (!Objects.equals(sharedTarget, cmd.targetSnapshotStepId())) {
                throw new ValidationException("All exceptions in a bulk RETURN must share the same targetSnapshotStepId");
            }
        }

        String scopedKey = QcExecutionSupport.sha256Hex(actor.userId() + ":QC_EXEC_RETURN:" + trimmedKey);
        String requestHash = QcExecutionSupport.sha256Hex(commands.size() + ":" + sharedTarget);

        if (idempotencyService != null) {
            Optional<String> replay = idempotencyService.begin(scopedKey, requestHash);
            if (replay.isPresent()) {
                return deserialize(replay.get());
            }
        }

        Instant now = Instant.now(clock);
        List<ExceptionExecutionResult> results = executionRepository.executeBulk(commands, actor.userId(), now);

        if (!results.isEmpty()) {
            List<AuditEvent> auditEvents = results.stream()
                    .map(res -> new AuditEvent(
                            AuditAction.STATUS_CHANGE,
                            "QC_EXCEPTION",
                            res.exceptionId().toString(),
                            actor.userId(),
                            Map.of("status", "DECIDED"),
                            Map.of(
                                    "status", res.status().name(),
                                    "targetSnapshotStepId", String.valueOf(res.targetSnapshotStepId())),
                            "Executed RETURN"))
                    .toList();
            auditService.recordBatch(auditEvents, actor.userId(), null);
        }

        if (idempotencyService != null) {
            idempotencyService.complete(scopedKey, serialize(results));
        }
        if (!results.isEmpty()) {
            publishEventAfterCommit(
                    results.stream().map(r -> r.exceptionId()).toList(),
                    null,
                    actor.userId(),
                    now);
        }
        return results;
    }

    private void publishEventAfterCommit(List<UUID> exceptionIds, UUID scId, UUID actorId, Instant now) {
        if (eventPublisher == null || exceptionIds.isEmpty()) {
            return;
        }
        ReturnExecutedEvent event = new ReturnExecutedEvent(exceptionIds, scId, actorId, now);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    eventPublisher.publishEvent(event);
                }
            });
        } else {
            eventPublisher.publishEvent(event);
        }
    }

    private String serialize(List<ExceptionExecutionResult> results) {
        try {
            return objectMapper.writeValueAsString(results);
        } catch (JacksonException e) {
            throw new IllegalStateException("Failed to serialize ExceptionExecutionResult list", e);
        }
    }

    private List<ExceptionExecutionResult> deserialize(String json) {
        try {
            return objectMapper.readValue(json, new TypeReference<List<ExceptionExecutionResult>>() {});
        } catch (JacksonException e) {
            throw new IllegalStateException("Failed to deserialize ExceptionExecutionResult list", e);
        }
    }
}
