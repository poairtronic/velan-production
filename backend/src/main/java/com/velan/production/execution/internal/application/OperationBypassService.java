package com.velan.production.execution.internal.application;

import com.velan.production.execution.api.DailyPriorityEntryCompletionPort;
import com.velan.production.execution.internal.domain.operationcontrol.BypassCommand;
import com.velan.production.execution.internal.domain.operationcontrol.OperationControlRepository;
import com.velan.production.execution.internal.domain.operationcontrol.OperationControlResult;
import com.velan.production.execution.internal.domain.operationcontrol.OperationControlValidator;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.idempotency.IdempotencyService;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionService;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Service
public class OperationBypassService {

    public static final String PERMISSION_OPERATION_CONTROL = "OPERATION_CONTROL";

    private final OperationControlRepository repository;
    private final AuditService auditService;
    private final DailyPriorityEntryCompletionPort dailyPriorityCompletionPort;
    private final PermissionService permissionService;
    private final IdempotencyService idempotencyService;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Autowired(required = false)
    private com.velan.production.execution.api.CompletionRecalculationPort completionRecalculationPort;

    @Autowired
    public OperationBypassService(
            OperationControlRepository repository,
            AuditService auditService,
            DailyPriorityEntryCompletionPort dailyPriorityCompletionPort,
            PermissionService permissionService,
            ObjectProvider<IdempotencyService> idempotencyServiceProvider,
            ObjectMapper objectMapper) {
        this(
                repository,
                auditService,
                dailyPriorityCompletionPort,
                permissionService,
                idempotencyServiceProvider != null ? idempotencyServiceProvider.getIfAvailable() : null,
                objectMapper,
                Clock.systemUTC());
    }

    OperationBypassService(
            OperationControlRepository repository,
            AuditService auditService,
            DailyPriorityEntryCompletionPort dailyPriorityCompletionPort,
            PermissionService permissionService,
            Clock clock) {
        this(repository, auditService, dailyPriorityCompletionPort, permissionService, null, null, clock);
    }

    public OperationBypassService(
            OperationControlRepository repository,
            AuditService auditService,
            DailyPriorityEntryCompletionPort dailyPriorityCompletionPort,
            PermissionService permissionService,
            IdempotencyService idempotencyService,
            ObjectMapper objectMapper,
            Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.auditService = Objects.requireNonNull(auditService, "auditService must not be null");
        this.dailyPriorityCompletionPort = dailyPriorityCompletionPort;
        this.permissionService = permissionService;
        this.idempotencyService = idempotencyService;
        this.objectMapper = objectMapper;
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Transactional
    public OperationControlResult execute(
            BypassCommand command, String idempotencyKey, AuthenticatedUser actor) {
        Objects.requireNonNull(actor, "actor must not be null");
        if (permissionService != null && !permissionService.has(PERMISSION_OPERATION_CONTROL)) {
            throw new AccessDeniedException("Missing permission: " + PERMISSION_OPERATION_CONTROL);
        }
        OperationControlValidator.validateBypass(command);
        return OperationControlIdempotencySupport.executeIdempotent(
                idempotencyService,
                objectMapper,
                actor.userId(),
                "OP_CTRL_BYPASS",
                idempotencyKey,
                command,
                () -> execute(command, actor));
    }

    @Transactional
    public OperationControlResult execute(BypassCommand command, AuthenticatedUser actor) {
        Objects.requireNonNull(actor, "actor must not be null");
        if (permissionService != null && !permissionService.has(PERMISSION_OPERATION_CONTROL)) {
            throw new AccessDeniedException("Missing permission: " + PERMISSION_OPERATION_CONTROL);
        }
        OperationControlValidator.validateBypass(command);
        String trimmedReason = OperationControlValidator.requireValidReason(command.reason());

        Instant now = Instant.now(clock);
        OperationControlRepository.OperationControlOutcome outcome =
                repository.bypassWithContext(command, actor.userId(), now);

        if (dailyPriorityCompletionPort != null && !outcome.stepContexts().isEmpty()) {
            List<DailyPriorityEntryCompletionPort.ProductStepKey> pairs = outcome.stepContexts().stream()
                    .filter(ctx -> ctx.scProductId() != null && ctx.snapshotStepId() != null)
                    .map(ctx -> new DailyPriorityEntryCompletionPort.ProductStepKey(
                            ctx.scProductId(), ctx.snapshotStepId()))
                    .distinct()
                    .toList();
            if (!pairs.isEmpty()) {
                dailyPriorityCompletionPort.markDoneIfCompletedBatch(pairs, actor.userId(), now);
            }
        }

        OperationControlResult result = outcome.result();
        UUID primaryScId = outcome.stepContexts().isEmpty() ? null : outcome.stepContexts().getFirst().scId();
        String entityId = result.affectedPieceOperationIds().size() == 1
                ? result.affectedPieceOperationIds().getFirst().toString()
                : "BATCH:" + result.affectedPieceOperationIds().size();

        auditService.recordBatch(
                List.of(new AuditEvent(
                        AuditAction.BYPASS,
                        "PIECE_OPERATION",
                        entityId,
                        primaryScId,
                        Map.of("status", "PENDING_OR_READY"),
                        Map.of(
                                "status", "BYPASSED",
                                "pieceIds", result.affectedPieceIds(),
                                "pieceOperationIds", result.affectedPieceOperationIds(),
                                "completedPieceIds", result.completedPieceIds()),
                        trimmedReason)),
                actor.userId(),
                primaryRole(actor));

        if (completionRecalculationPort != null && result.affectedPieceIds() != null && !result.affectedPieceIds().isEmpty()) {
            completionRecalculationPort.recalculateForPieces(result.affectedPieceIds(), actor.userId());
        }

        return result;
    }

    private static String primaryRole(AuthenticatedUser actor) {
        return actor.roles() != null && !actor.roles().isEmpty()
                ? actor.roles().iterator().next()
                : null;
    }
}
