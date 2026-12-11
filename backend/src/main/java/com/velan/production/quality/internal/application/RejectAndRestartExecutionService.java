package com.velan.production.quality.internal.application;

import com.velan.production.execution.api.CompletionRecalculationPort;
import com.velan.production.execution.api.DailyPriorityEntryCompletionPort;
import com.velan.production.quality.api.ExceptionExecutionCommand;
import com.velan.production.quality.api.ExceptionExecutionResult;
import com.velan.production.quality.api.RejectAndRestartExecutedEvent;
import com.velan.production.quality.api.domain.ExecutionType;
import com.velan.production.quality.internal.domain.ExceptionExecutionRepository;
import com.velan.production.quality.internal.domain.ExceptionExecutionRepository.RejectAndRestartOutcome;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.idempotency.IdempotencyService;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionService;
import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.LinkedHashSet;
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
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

@Service
public class RejectAndRestartExecutionService {

    public static final String PERMISSION_QC_DISPOSITION_DECIDE = "QC_DISPOSITION_DECIDE";

    private record ProductStepPair(UUID scProductId, UUID snapshotStepId) {
    }

    private final ExceptionExecutionRepository executionRepository;
    private final PermissionService permissionService;
    private final IdempotencyService idempotencyService;
    private final AuditService auditService;
    private final ApplicationEventPublisher eventPublisher;
    private final DailyPriorityEntryCompletionPort dailyPriorityCompletionPort;
    @Autowired(required = false)
    private CompletionRecalculationPort completionRecalculationPort;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Autowired
    public RejectAndRestartExecutionService(
            ExceptionExecutionRepository executionRepository,
            ObjectProvider<PermissionService> permissionServiceProvider,
            ObjectProvider<IdempotencyService> idempotencyServiceProvider,
            AuditService auditService,
            ObjectProvider<ApplicationEventPublisher> eventPublisherProvider,
            ObjectProvider<DailyPriorityEntryCompletionPort> dailyPriorityCompletionPortProvider,
            ObjectProvider<ObjectMapper> objectMapperProvider,
            ObjectProvider<Clock> clockProvider) {
        this(
                executionRepository,
                permissionServiceProvider != null ? permissionServiceProvider.getIfAvailable() : null,
                idempotencyServiceProvider != null ? idempotencyServiceProvider.getIfAvailable() : null,
                auditService,
                eventPublisherProvider != null ? eventPublisherProvider.getIfAvailable() : null,
                dailyPriorityCompletionPortProvider != null ? dailyPriorityCompletionPortProvider.getIfAvailable() : null,
                objectMapperProvider != null
                        ? objectMapperProvider.getIfAvailable(() -> JsonMapper.builder().build())
                        : JsonMapper.builder().build(),
                clockProvider != null ? clockProvider.getIfAvailable(Clock::systemUTC) : Clock.systemUTC());
    }

    public RejectAndRestartExecutionService(
            ExceptionExecutionRepository executionRepository,
            PermissionService permissionService,
            IdempotencyService idempotencyService,
            AuditService auditService,
            ApplicationEventPublisher eventPublisher,
            DailyPriorityEntryCompletionPort dailyPriorityCompletionPort,
            ObjectMapper objectMapper,
            Clock clock) {
        this.executionRepository = Objects.requireNonNull(executionRepository, "executionRepository must not be null");
        this.permissionService = permissionService;
        this.idempotencyService = idempotencyService;
        this.auditService = Objects.requireNonNull(auditService, "auditService must not be null");
        this.eventPublisher = eventPublisher;
        this.dailyPriorityCompletionPort = dailyPriorityCompletionPort;
        this.objectMapper = objectMapper != null ? objectMapper : JsonMapper.builder().build();
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    @Transactional
    public ExceptionExecutionResult execute(
            ExceptionExecutionCommand command,
            String idempotencyKey,
            AuthenticatedUser actor) {
        Objects.requireNonNull(command, "command must not be null");
        return executeBulk(List.of(command), idempotencyKey, actor).get(0);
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

        Set<UUID> seenIds = new HashSet<>(commands.size());
        StringBuilder hashInput = new StringBuilder();
        for (ExceptionExecutionCommand cmd : commands) {
            if (cmd == null) {
                throw new ValidationException("Command entry must not be null");
            }
            if (cmd.executionType() != ExecutionType.REJECT_AND_RESTART) {
                throw new ValidationException("ExecutionType must be REJECT_AND_RESTART");
            }
            if (!seenIds.add(cmd.exceptionId())) {
                throw new ValidationException("Duplicate exceptionId in bulk request: " + cmd.exceptionId());
            }
            hashInput.append(cmd.exceptionId()).append(':').append(cmd.expectedVersion()).append(';');
        }

        String scopedKey = QcExecutionSupport.sha256Hex(actor.userId() + ":QC_EXEC_REJECT:" + trimmedKey);
        String requestHash = QcExecutionSupport.sha256Hex(hashInput.toString());

        if (idempotencyService != null) {
            Optional<String> replay = idempotencyService.begin(scopedKey, requestHash);
            if (replay.isPresent()) {
                return deserialize(replay.get());
            }
        }

        Instant now = Instant.now(clock);
        List<RejectAndRestartOutcome> outcomes =
                executionRepository.executeRejectAndRestartBulkWithContext(commands, actor.userId(), now);
        if (completionRecalculationPort != null) {
            List<UUID> allPieceIds = outcomes.stream()
                    .flatMap(o -> java.util.stream.Stream.of(
                            o.result().pieceId(),
                            o.result().replacementPieceId()))
                    .filter(Objects::nonNull)
                    .distinct()
                    .toList();
            completionRecalculationPort.recalculateForPieces(allPieceIds, actor.userId());
        }

        if (dailyPriorityCompletionPort != null) {
            Set<ProductStepPair> pairs = new LinkedHashSet<>();
            for (RejectAndRestartOutcome o : outcomes) {
                pairs.add(new ProductStepPair(o.scProductId(), o.snapshotStepId()));
            }
            for (ProductStepPair pair : pairs) {
                dailyPriorityCompletionPort.markDoneIfCompleted(
                        pair.scProductId(), pair.snapshotStepId(), actor.userId(), now);
            }
        }

        List<ExceptionExecutionResult> results = outcomes.stream()
                .map(o -> o.result())
                .toList();

        List<String> exceptionIds = results.stream().map(r -> r.exceptionId().toString()).toList();
        List<String> replacementIds = results.stream().map(r -> String.valueOf(r.replacementPieceId())).toList();
        auditService.record(new AuditEvent(
                AuditAction.STATUS_CHANGE,
                "QC_EXCEPTION",
                results.size() == 1 ? results.get(0).exceptionId().toString() : "BATCH:" + results.size(),
                actor.userId(),
                Map.of("status", "DECIDED"),
                Map.of(
                        "status", "EXECUTED",
                        "exceptionIds", exceptionIds,
                        "replacementPieceIds", replacementIds),
                "Executed REJECT_AND_RESTART (" + results.size() + ")"));

        if (idempotencyService != null) {
            idempotencyService.complete(scopedKey, serialize(results));
        }

        publishEventsAfterCommit(outcomes, actor.userId(), now);
        return results;
    }

    private void publishEventsAfterCommit(List<RejectAndRestartOutcome> outcomes, UUID actorId, Instant now) {
        if (eventPublisher == null || outcomes.isEmpty()) {
            return;
        }
        List<RejectAndRestartExecutedEvent> events = outcomes.stream()
                .map(o -> new RejectAndRestartExecutedEvent(
                        o.result().exceptionId(),
                        o.result().pieceId(),
                        o.result().replacementPieceId(),
                        o.scId(),
                        o.scProductId(),
                        o.snapshotStepId(),
                        actorId,
                        now))
                .toList();

        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    for (RejectAndRestartExecutedEvent event : events) {
                        eventPublisher.publishEvent(event);
                    }
                }
            });
        } else {
            for (RejectAndRestartExecutedEvent event : events) {
                eventPublisher.publishEvent(event);
            }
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
