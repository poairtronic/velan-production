package com.velan.production.quality.internal.application;

import com.velan.production.execution.api.CompletionRecalculationPort;
import com.velan.production.execution.api.DailyPriorityEntryCompletionPort;
import com.velan.production.quality.api.ExceptionExecutionCommand;
import com.velan.production.quality.api.ExceptionExecutionResult;
import com.velan.production.quality.api.domain.ExecutionType;
import com.velan.production.quality.internal.domain.ContinueExecutionPort;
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
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Executes decided {@code CONTINUE} (concession) dispositions in bulk (1..150) or single (= bulk of 1).
 * Never publishes ECR events or creates outbox rows (Q31-1, Q32-6).
 */
@Service
public class ContinueExecutionService {

    public static final String PERMISSION_QC_DISPOSITION_DECIDE = "QC_DISPOSITION_DECIDE";

    private final ContinueExecutionPort continuePort;
    private final PermissionService permissionService;
    private final IdempotencyService idempotencyService;
    private final AuditService auditService;
    private final DailyPriorityEntryCompletionPort dailyPriorityCompletionPort;
    @Autowired(required = false)
    private CompletionRecalculationPort completionRecalculationPort;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Autowired
    public ContinueExecutionService(
            ContinueExecutionPort continuePort,
            ObjectProvider<PermissionService> permissionServiceProvider,
            ObjectProvider<IdempotencyService> idempotencyServiceProvider,
            AuditService auditService,
            ObjectProvider<DailyPriorityEntryCompletionPort> dailyPriorityCompletionPortProvider,
            ObjectProvider<ObjectMapper> objectMapperProvider,
            ObjectProvider<Clock> clockProvider) {
        this(
                continuePort,
                permissionServiceProvider != null ? permissionServiceProvider.getIfAvailable() : null,
                idempotencyServiceProvider != null ? idempotencyServiceProvider.getIfAvailable() : null,
                auditService,
                dailyPriorityCompletionPortProvider != null
                        ? dailyPriorityCompletionPortProvider.getIfAvailable()
                        : null,
                objectMapperProvider != null
                        ? objectMapperProvider.getIfAvailable(() -> JsonMapper.builder().build())
                        : JsonMapper.builder().build(),
                clockProvider != null ? clockProvider.getIfAvailable(Clock::systemUTC) : Clock.systemUTC());
    }

    public ContinueExecutionService(
            ContinueExecutionPort continuePort,
            PermissionService permissionService,
            IdempotencyService idempotencyService,
            AuditService auditService,
            ObjectMapper objectMapper,
            Clock clock) {
        this(continuePort, permissionService, idempotencyService, auditService, null, objectMapper, clock);
    }

    public ContinueExecutionService(
            ContinueExecutionPort continuePort,
            PermissionService permissionService,
            IdempotencyService idempotencyService,
            AuditService auditService,
            DailyPriorityEntryCompletionPort dailyPriorityCompletionPort,
            ObjectMapper objectMapper,
            Clock clock) {
        this.continuePort = Objects.requireNonNull(continuePort, "continuePort must not be null");
        this.permissionService = permissionService;
        this.idempotencyService = idempotencyService;
        this.auditService = Objects.requireNonNull(auditService, "auditService must not be null");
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
            if (cmd.executionType() != ExecutionType.CONTINUE) {
                throw new ValidationException("ExecutionType must be CONTINUE");
            }
            if (!seenIds.add(cmd.exceptionId())) {
                throw new ValidationException("Duplicate exceptionId in bulk request: " + cmd.exceptionId());
            }
            hashInput.append(cmd.exceptionId()).append(':').append(cmd.expectedVersion()).append(';');
        }

        String scopedKey = QcExecutionSupport.sha256Hex(actor.userId() + ":QC_EXEC_CONTINUE:" + trimmedKey);
        String requestHash = QcExecutionSupport.sha256Hex(hashInput.toString());

        if (idempotencyService != null) {
            Optional<String> replay = idempotencyService.begin(scopedKey, requestHash);
            if (replay.isPresent()) {
                return deserialize(replay.get());
            }
        }

        Instant now = Instant.now(clock);
        List<ContinueExecutionPort.ContinueOutcome> outcomes =
                continuePort.executeContinueBulkWithContext(commands, actor.userId(), now);
        if (completionRecalculationPort != null) {
            List<UUID> allPieceIds = outcomes.stream()
                    .map(o -> o.result().pieceId())
                    .distinct()
                    .toList();
            completionRecalculationPort.recalculateForPieces(allPieceIds, actor.userId());
        }

        if (dailyPriorityCompletionPort != null) {
            record ProductStepPair(UUID scProductId, UUID snapshotStepId) {}
            Set<ProductStepPair> pairs = new LinkedHashSet<>();
            for (ContinueExecutionPort.ContinueOutcome o : outcomes) {
                if (o.scProductId() != null && o.snapshotStepId() != null) {
                    pairs.add(new ProductStepPair(o.scProductId(), o.snapshotStepId()));
                }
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
        auditService.record(new AuditEvent(
                AuditAction.STATUS_CHANGE,
                "QC_EXCEPTION",
                results.size() == 1 ? results.get(0).exceptionId().toString() : "BATCH:" + results.size(),
                actor.userId(),
                Map.of("status", "DECIDED"),
                Map.of("status", "RESOLVED", "exceptionIds", exceptionIds),
                "Executed CONTINUE concession (" + results.size() + ")"));

        if (idempotencyService != null) {
            idempotencyService.complete(scopedKey, serialize(results));
        }
        return results;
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
