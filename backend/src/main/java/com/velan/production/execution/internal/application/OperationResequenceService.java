package com.velan.production.execution.internal.application;

import com.velan.production.execution.internal.domain.operationcontrol.OperationControlRepository;
import com.velan.production.execution.internal.domain.operationcontrol.OperationControlResult;
import com.velan.production.execution.internal.domain.operationcontrol.OperationControlValidator;
import com.velan.production.execution.internal.domain.operationcontrol.ResequenceCommand;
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
public class OperationResequenceService {

    public static final String PERMISSION_OPERATION_CONTROL = "OPERATION_CONTROL";

    private final OperationControlRepository repository;
    private final AuditService auditService;
    private final PermissionService permissionService;
    private final IdempotencyService idempotencyService;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Autowired
    public OperationResequenceService(
            OperationControlRepository repository,
            AuditService auditService,
            PermissionService permissionService,
            ObjectProvider<IdempotencyService> idempotencyServiceProvider,
            ObjectMapper objectMapper) {
        this(
                repository,
                auditService,
                permissionService,
                idempotencyServiceProvider != null ? idempotencyServiceProvider.getIfAvailable() : null,
                objectMapper,
                Clock.systemUTC());
    }

    OperationResequenceService(
            OperationControlRepository repository,
            AuditService auditService,
            PermissionService permissionService,
            Clock clock) {
        this(repository, auditService, permissionService, null, null, clock);
    }

    public OperationResequenceService(
            OperationControlRepository repository,
            AuditService auditService,
            PermissionService permissionService,
            IdempotencyService idempotencyService,
            ObjectMapper objectMapper,
            Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.auditService = Objects.requireNonNull(auditService, "auditService must not be null");
        this.permissionService = permissionService;
        this.idempotencyService = idempotencyService;
        this.objectMapper = objectMapper;
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Transactional
    public OperationControlResult execute(
            ResequenceCommand command, String idempotencyKey, AuthenticatedUser actor) {
        Objects.requireNonNull(actor, "actor must not be null");
        if (permissionService != null && !permissionService.has(PERMISSION_OPERATION_CONTROL)) {
            throw new AccessDeniedException("Missing permission: " + PERMISSION_OPERATION_CONTROL);
        }
        OperationControlValidator.validateResequence(command);
        return OperationControlIdempotencySupport.executeIdempotent(
                idempotencyService,
                objectMapper,
                actor.userId(),
                "OP_CTRL_RESEQUENCE",
                idempotencyKey,
                command,
                () -> execute(command, actor));
    }

    @Transactional
    public OperationControlResult execute(ResequenceCommand command, AuthenticatedUser actor) {
        Objects.requireNonNull(actor, "actor must not be null");
        if (permissionService != null && !permissionService.has(PERMISSION_OPERATION_CONTROL)) {
            throw new AccessDeniedException("Missing permission: " + PERMISSION_OPERATION_CONTROL);
        }
        OperationControlValidator.validateResequence(command);
        String trimmedReason = OperationControlValidator.requireValidReason(command.reason());

        Instant now = Instant.now(clock);
        OperationControlRepository.OperationControlOutcome outcome =
                repository.resequenceWithContext(command, actor.userId(), now);

        OperationControlResult result = outcome.result();
        UUID primaryScId = outcome.stepContexts().isEmpty() ? null : outcome.stepContexts().getFirst().scId();

        auditService.recordBatch(
                List.of(new AuditEvent(
                        AuditAction.RESEQUENCE,
                        "SC_PRODUCT_TEMPLATE_STEP",
                        command.scProductId().toString(),
                        primaryScId,
                        Map.of(),
                        Map.of(
                                "scProductId", command.scProductId(),
                                "orderedStepIds", command.orderedStepIds(),
                                "affectedPieceIds", result.affectedPieceIds()),
                        trimmedReason)),
                actor.userId(),
                primaryRole(actor));

        return result;
    }

    private static String primaryRole(AuthenticatedUser actor) {
        return actor.roles() != null && !actor.roles().isEmpty()
                ? actor.roles().iterator().next()
                : null;
    }
}
