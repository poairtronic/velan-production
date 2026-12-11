package com.velan.production.execution.internal.application;

import com.velan.production.execution.internal.domain.operationcontrol.AddOperationCommand;
import com.velan.production.execution.internal.domain.operationcontrol.OperationControlRepository;
import com.velan.production.execution.internal.domain.operationcontrol.OperationControlResult;
import com.velan.production.execution.internal.domain.operationcontrol.OperationControlValidator;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionService;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OperationAddService {

    public static final String PERMISSION_OPERATION_CONTROL = "OPERATION_CONTROL";

    private final OperationControlRepository repository;
    private final AuditService auditService;
    private final PermissionService permissionService;
    private final Clock clock;

    @Autowired
    public OperationAddService(
            OperationControlRepository repository,
            AuditService auditService,
            PermissionService permissionService) {
        this(repository, auditService, permissionService, Clock.systemUTC());
    }

    OperationAddService(
            OperationControlRepository repository,
            AuditService auditService,
            PermissionService permissionService,
            Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.auditService = Objects.requireNonNull(auditService, "auditService must not be null");
        this.permissionService = permissionService;
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Transactional
    public OperationControlResult execute(AddOperationCommand command, AuthenticatedUser actor) {
        Objects.requireNonNull(actor, "actor must not be null");
        if (permissionService != null && !permissionService.has(PERMISSION_OPERATION_CONTROL)) {
            throw new AccessDeniedException("Missing permission: " + PERMISSION_OPERATION_CONTROL);
        }
        OperationControlValidator.validateAdd(command);
        String trimmedReason = OperationControlValidator.requireValidReason(command.reason());

        Instant now = Instant.now(clock);
        OperationControlRepository.OperationControlOutcome outcome =
                repository.addOperationWithContext(command, actor.userId(), now);

        OperationControlResult result = outcome.result();
        UUID primaryScId = outcome.stepContexts().isEmpty() ? null : outcome.stepContexts().getFirst().scId();
        String entityId = result.createdStepIds().size() == 1
                ? result.createdStepIds().getFirst().toString()
                : "BATCH:" + result.createdStepIds().size();

        auditService.recordBatch(
                List.of(new AuditEvent(
                        AuditAction.ADD_OPERATION,
                        "SC_PRODUCT_TEMPLATE_STEP",
                        entityId,
                        primaryScId,
                        Map.of(),
                        Map.of(
                                "masterOperationId", command.masterOperationId(),
                                "insertAtStepOrder", command.insertAtStepOrder(),
                                "createdStepIds", result.createdStepIds(),
                                "affectedPieceIds", result.affectedPieceIds(),
                                "createdPieceOperationIds", result.affectedPieceOperationIds()),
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
