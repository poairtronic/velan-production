package com.velan.production.quality.internal.application;

import com.velan.production.quality.api.CustomToleranceRowInput;
import com.velan.production.quality.api.DynamicLimitInput;
import com.velan.production.quality.api.ExceptionExecutionCommand;
import com.velan.production.quality.api.ExceptionExecutionResult;
import com.velan.production.quality.api.ExtraProcessExecutedEvent;
import com.velan.production.quality.api.domain.ExecutionType;
import com.velan.production.quality.api.QcExceptionRecord;
import com.velan.production.quality.api.domain.PmDispositionType;
import com.velan.production.quality.api.domain.QcExceptionStatus;
import com.velan.production.quality.internal.domain.ExceptionExecutionRepository;
import com.velan.production.quality.internal.domain.QcExceptionRepository;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.persistence.StepParameterCopySupport;
import com.velan.production.shared.idempotency.IdempotencyService;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionService;
import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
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
public class ExtraProcessExecutionService {

    public static final String PERMISSION_QC_DISPOSITION_DECIDE = "QC_DISPOSITION_DECIDE";

    public record MasterOperationInfo(UUID id, String kind, boolean active) {
    }

    public record MasterParameterInfo(UUID id, String kind, String dataType) {
    }

    public interface MasterOperationLookup {
        Optional<MasterOperationInfo> findOperation(UUID operationId);

        List<MasterParameterInfo> findOperationParameters(UUID operationId);
    }

    private final QcExceptionRepository exceptionRepository;
    private final ExceptionExecutionRepository executionRepository;
    private final MasterOperationLookup operationLookup;
    private final PermissionService permissionService;
    private final IdempotencyService idempotencyService;
    private final AuditService auditService;
    private final ApplicationEventPublisher eventPublisher;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Autowired
    public ExtraProcessExecutionService(
            QcExceptionRepository exceptionRepository,
            ExceptionExecutionRepository executionRepository,
            ObjectProvider<MasterOperationLookup> operationLookupProvider,
            ObjectProvider<PermissionService> permissionServiceProvider,
            ObjectProvider<IdempotencyService> idempotencyServiceProvider,
            AuditService auditService,
            ObjectProvider<ApplicationEventPublisher> eventPublisherProvider,
            ObjectProvider<ObjectMapper> objectMapperProvider,
            ObjectProvider<Clock> clockProvider) {
        this(
                exceptionRepository,
                executionRepository,
                operationLookupProvider != null ? operationLookupProvider.getIfAvailable() : null,
                permissionServiceProvider != null ? permissionServiceProvider.getIfAvailable() : null,
                idempotencyServiceProvider != null ? idempotencyServiceProvider.getIfAvailable() : null,
                auditService,
                eventPublisherProvider != null ? eventPublisherProvider.getIfAvailable() : null,
                objectMapperProvider != null
                        ? objectMapperProvider.getIfAvailable(() -> JsonMapper.builder().build())
                        : JsonMapper.builder().build(),
                clockProvider != null ? clockProvider.getIfAvailable(Clock::systemUTC) : Clock.systemUTC());
    }

    public ExtraProcessExecutionService(
            QcExceptionRepository exceptionRepository,
            ExceptionExecutionRepository executionRepository,
            MasterOperationLookup operationLookup,
            PermissionService permissionService,
            IdempotencyService idempotencyService,
            AuditService auditService,
            ObjectMapper objectMapper,
            Clock clock) {
        this(
                exceptionRepository,
                executionRepository,
                operationLookup,
                permissionService,
                idempotencyService,
                auditService,
                null,
                objectMapper,
                clock);
    }

    public ExtraProcessExecutionService(
            QcExceptionRepository exceptionRepository,
            ExceptionExecutionRepository executionRepository,
            MasterOperationLookup operationLookup,
            PermissionService permissionService,
            IdempotencyService idempotencyService,
            AuditService auditService,
            ApplicationEventPublisher eventPublisher,
            ObjectMapper objectMapper,
            Clock clock) {
        this.exceptionRepository = Objects.requireNonNull(exceptionRepository, "exceptionRepository must not be null");
        this.executionRepository = Objects.requireNonNull(executionRepository, "executionRepository must not be null");
        this.operationLookup = operationLookup;
        this.permissionService = permissionService;
        this.idempotencyService = idempotencyService;
        this.auditService = Objects.requireNonNull(auditService, "auditService must not be null");
        this.eventPublisher = eventPublisher;
        this.objectMapper = objectMapper != null ? objectMapper : JsonMapper.builder().build();
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    @Transactional
    public ExceptionExecutionResult execute(
            ExceptionExecutionCommand command,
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
        if (command.executionType() != ExecutionType.EXTRA_PROCESS) {
            throw new ValidationException("ExecutionType must be EXTRA_PROCESS");
        }

        String scopedKey = QcExecutionSupport.sha256Hex(actor.userId() + ":QC_EXEC_EXTRA:" + trimmedKey);
        String requestHash = QcExecutionSupport.sha256Hex(
                command.exceptionId() + ":" + command.extraOperationId() + ":" + command.dynamicLimits().size());

        if (idempotencyService != null) {
            Optional<String> replay = idempotencyService.begin(scopedKey, requestHash);
            if (replay.isPresent()) {
                return deserialize(replay.get());
            }
        }

        QcExceptionRecord current = exceptionRepository.lockExceptionForDecision(command.exceptionId())
                .orElseThrow(() -> new NotFoundException("QC exception not found"));

        if (current.status() != QcExceptionStatus.DECIDED) {
            throw new ConflictException("QC exception must be in DECIDED status, was " + current.status());
        }
        if (current.currentDisposition() != PmDispositionType.EXTRA_PROCESS) {
            throw new ConflictException("QC exception disposition must be EXTRA_PROCESS, was " + current.currentDisposition());
        }
        if (command.expectedVersion() != null && !command.expectedVersion().equals(current.version())) {
            throw new ConflictException(
                    "QC exception version mismatch: expected " + command.expectedVersion() + " but was " + current.version());
        }

        if (operationLookup != null) {
            MasterOperationInfo op = operationLookup.findOperation(command.extraOperationId())
                    .orElseThrow(() -> new NotFoundException("Extra operation not found"));
            if (!op.active()) {
                throw new ValidationException("Extra operation must be active");
            }
            if (!"IN_HOUSE".equals(op.kind()) && !"QC".equals(op.kind()) && !"VENDOR".equals(op.kind())) {
                throw new ValidationException("Extra operation must be IN_HOUSE, QC, or VENDOR kind");
            }
            if (!command.customToleranceRows().isEmpty()) {
                validateCustomToleranceRows(command.customToleranceRows());
            } else {
                List<MasterParameterInfo> params = operationLookup.findOperationParameters(op.id());
                if (params.isEmpty()) {
                    throw new ValidationException("Extra operation must have at least one parameter");
                }
                validateDynamicLimits(params, command.dynamicLimits());
            }
        } else if (!command.customToleranceRows().isEmpty()) {
            validateCustomToleranceRows(command.customToleranceRows());
        }

        Instant now = Instant.now(clock);
        ExceptionExecutionResult result = executionRepository.executeExtraProcess(command, actor.userId(), now);

        auditService.record(new AuditEvent(
                AuditAction.STATUS_CHANGE,
                "QC_EXCEPTION",
                current.id().toString(),
                actor.userId(),
                Map.of("status", current.status().name()),
                Map.of(
                        "status", result.status().name(),
                        "extraStepId", String.valueOf(result.extraStepId()),
                        "createdPieceOperationId", String.valueOf(result.createdPieceOperationId())),
                "Executed EXTRA_PROCESS"));

        if (idempotencyService != null) {
            idempotencyService.complete(scopedKey, serialize(result));
        }
        publishEventAfterCommit(List.of(result.exceptionId()), current.scId(), actor.userId(), now);
        return result;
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

        UUID sharedOperationId = commands.get(0).extraOperationId();
        List<DynamicLimitInput> sharedLimits = commands.get(0).dynamicLimits();
        List<CustomToleranceRowInput> sharedCustomRows = commands.get(0).customToleranceRows();
        Set<UUID> seenIds = new HashSet<>(commands.size());
        StringBuilder hashInput = new StringBuilder();
        for (ExceptionExecutionCommand cmd : commands) {
            if (cmd == null) {
                throw new ValidationException("Command entry must not be null");
            }
            if (cmd.executionType() != ExecutionType.EXTRA_PROCESS) {
                throw new ValidationException("ExecutionType must be EXTRA_PROCESS");
            }
            if (!seenIds.add(cmd.exceptionId())) {
                throw new ValidationException("Duplicate exceptionId in bulk request: " + cmd.exceptionId());
            }
            if (!Objects.equals(sharedOperationId, cmd.extraOperationId())) {
                throw new ValidationException("All exceptions in a bulk EXTRA_PROCESS must share extraOperationId");
            }
            if (!Objects.equals(sharedLimits, cmd.dynamicLimits())) {
                throw new ValidationException("All exceptions in a bulk EXTRA_PROCESS must share dynamicLimits");
            }
            if (!Objects.equals(sharedCustomRows, cmd.customToleranceRows())) {
                throw new ValidationException("All exceptions in a bulk EXTRA_PROCESS must share customToleranceRows");
            }
            hashInput.append(cmd.exceptionId()).append(':').append(cmd.expectedVersion()).append(';');
        }
        hashInput.append(sharedOperationId).append(':').append(sharedLimits.size()).append(':').append(sharedCustomRows.size());

        String scopedKey = QcExecutionSupport.sha256Hex(actor.userId() + ":QC_EXEC_EXTRA_BULK:" + trimmedKey);
        String requestHash = QcExecutionSupport.sha256Hex(hashInput.toString());

        if (idempotencyService != null) {
            Optional<String> replay = idempotencyService.begin(scopedKey, requestHash);
            if (replay.isPresent()) {
                return deserializeList(replay.get());
            }
        }

        if (operationLookup != null) {
            MasterOperationInfo op = operationLookup.findOperation(sharedOperationId)
                    .orElseThrow(() -> new NotFoundException("Extra operation not found"));
            if (!op.active()) {
                throw new ValidationException("Extra operation must be active");
            }
            if (!"IN_HOUSE".equals(op.kind()) && !"QC".equals(op.kind()) && !"VENDOR".equals(op.kind())) {
                throw new ValidationException("Extra operation must be IN_HOUSE, QC, or VENDOR kind");
            }
            if (!sharedCustomRows.isEmpty()) {
                validateCustomToleranceRows(sharedCustomRows);
            } else {
                List<MasterParameterInfo> params = operationLookup.findOperationParameters(op.id());
                if (params.isEmpty()) {
                    throw new ValidationException("Extra operation must have at least one parameter");
                }
                validateDynamicLimits(params, sharedLimits);
            }
        } else if (!sharedCustomRows.isEmpty()) {
            validateCustomToleranceRows(sharedCustomRows);
        }

        Instant now = Instant.now(clock);
        List<ExceptionExecutionResult> results =
                executionRepository.executeExtraProcessBulk(commands, actor.userId(), now);

        auditService.record(new AuditEvent(
                AuditAction.STATUS_CHANGE,
                "QC_EXCEPTION",
                results.size() == 1 ? results.get(0).exceptionId().toString() : "BATCH:" + results.size(),
                actor.userId(),
                Map.of("status", "DECIDED"),
                Map.of(
                        "status", "EXECUTED",
                        "exceptionIds", results.stream().map(r -> r.exceptionId().toString()).toList(),
                        "extraStepIds", results.stream().map(r -> String.valueOf(r.extraStepId())).toList()),
                "Executed EXTRA_PROCESS (" + results.size() + ")"));

        if (idempotencyService != null) {
            idempotencyService.complete(scopedKey, serializeList(results));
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
        ExtraProcessExecutedEvent event = new ExtraProcessExecutedEvent(exceptionIds, scId, actorId, now);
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

    public static void validateCustomToleranceRows(List<CustomToleranceRowInput> rows) {
        if (rows == null || rows.isEmpty()) {
            throw new ValidationException("At least one tolerance row is required for extra operation");
        }
        Set<String> seenNames = new HashSet<>();
        for (int i = 0; i < rows.size(); i++) {
            CustomToleranceRowInput r = rows.get(i);
            int idx = i + 1;
            if (r == null) {
                throw new ValidationException("Tolerance row #" + idx + " must not be null");
            }
            String name = r.parameterName() == null ? "" : r.parameterName().trim();
            if (name.isEmpty()) {
                throw new ValidationException("Parameter name is required on tolerance row #" + idx);
            }
            if (!seenNames.add(name.toLowerCase(java.util.Locale.ROOT))) {
                throw new ValidationException("Duplicate parameter name '" + name + "' in extra operation tolerance rows");
            }
            if (r.minValue() == null || r.maxValue() == null || r.targetValue() == null) {
                throw new ValidationException("Min, Max, and Target are all required for '" + name + "'");
            }
            if (r.minValue().compareTo(r.targetValue()) > 0 || r.targetValue().compareTo(r.maxValue()) > 0) {
                throw new ValidationException(
                        "Tolerance row '" + name + "' must satisfy Min <= Target <= Max (got "
                                + r.minValue() + " / " + r.targetValue() + " / " + r.maxValue() + ")");
            }
        }
    }

    private static void validateDynamicLimits(
            List<MasterParameterInfo> params,
            List<DynamicLimitInput> limits) {
        StepParameterCopySupport.validateDynamicLimits(
                params.stream().map(p -> new StepParameterCopySupport.MasterParamSpec(p.id(), p.kind())).toList(),
                limits.stream()
                        .map(l -> new StepParameterCopySupport.DynamicLimitSpec(
                                l.parameterId(), l.minValue(), l.maxValue(), l.targetValue()))
                        .toList());
    }

    private String serialize(ExceptionExecutionResult result) {
        try {
            return objectMapper.writeValueAsString(result);
        } catch (JacksonException e) {
            throw new IllegalStateException("Failed to serialize ExceptionExecutionResult", e);
        }
    }

    private ExceptionExecutionResult deserialize(String json) {
        try {
            return objectMapper.readValue(json, ExceptionExecutionResult.class);
        } catch (JacksonException e) {
            throw new IllegalStateException("Failed to deserialize ExceptionExecutionResult", e);
        }
    }

    private String serializeList(List<ExceptionExecutionResult> results) {
        try {
            return objectMapper.writeValueAsString(results);
        } catch (JacksonException e) {
            throw new IllegalStateException("Failed to serialize ExceptionExecutionResult list", e);
        }
    }

    private List<ExceptionExecutionResult> deserializeList(String json) {
        try {
            return objectMapper.readValue(json, new TypeReference<List<ExceptionExecutionResult>>() {});
        } catch (JacksonException e) {
            throw new IllegalStateException("Failed to deserialize ExceptionExecutionResult list", e);
        }
    }
}
