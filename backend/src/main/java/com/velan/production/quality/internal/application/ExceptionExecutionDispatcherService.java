package com.velan.production.quality.internal.application;

import com.velan.production.quality.api.AwaitingAssignmentItemResponse;
import com.velan.production.quality.api.ExceptionExecutionCommand;
import com.velan.production.quality.api.ExceptionExecutionResult;
import com.velan.production.quality.api.domain.AwaitingAssignmentReasonCode;
import com.velan.production.quality.api.domain.ExecutionType;
import com.velan.production.quality.internal.domain.ExceptionExecutionRepository;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.persistence.PageQuery;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionService;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ExceptionExecutionDispatcherService {

    public static final String PERMISSION_QC_DISPOSITION_DECIDE = "QC_DISPOSITION_DECIDE";
    public static final String PERMISSION_PLANNING_VIEW = "PLANNING_VIEW";
    public static final int DEFAULT_PAGE_SIZE = 50;
    public static final int MAX_PAGE_SIZE = 200;

    private final ExtraProcessExecutionService extraProcessService;
    private final ReturnExecutionService returnService;
    private final ExceptionExecutionRepository executionRepository;
    private final PermissionService permissionService;

    @Autowired
    public ExceptionExecutionDispatcherService(
            ExtraProcessExecutionService extraProcessService,
            ReturnExecutionService returnService,
            ExceptionExecutionRepository executionRepository,
            ObjectProvider<PermissionService> permissionServiceProvider) {
        this(
                extraProcessService,
                returnService,
                executionRepository,
                permissionServiceProvider != null ? permissionServiceProvider.getIfAvailable() : null);
    }

    public ExceptionExecutionDispatcherService(
            ExtraProcessExecutionService extraProcessService,
            ReturnExecutionService returnService,
            ExceptionExecutionRepository executionRepository,
            PermissionService permissionService) {
        this.extraProcessService = Objects.requireNonNull(extraProcessService, "extraProcessService must not be null");
        this.returnService = Objects.requireNonNull(returnService, "returnService must not be null");
        this.executionRepository = Objects.requireNonNull(executionRepository, "executionRepository must not be null");
        this.permissionService = permissionService;
    }

    public ExceptionExecutionResult execute(
            ExceptionExecutionCommand command,
            String idempotencyKey,
            AuthenticatedUser actor) {
        Objects.requireNonNull(command, "command must not be null");
        return switch (command.executionType()) {
            case EXTRA_PROCESS -> extraProcessService.execute(command, idempotencyKey, actor);
            case RETURN -> returnService.executeBulk(List.of(command), idempotencyKey, actor).get(0);
            case REJECT_AND_RESTART -> throw new BusinessRuleException("execute type not supported yet");
        };
    }

    public List<ExceptionExecutionResult> executeBulk(
            List<ExceptionExecutionCommand> commands,
            String idempotencyKey,
            AuthenticatedUser actor) {
        if (commands == null || commands.isEmpty()) {
            throw new ValidationException("At least one exception command is required");
        }
        ExecutionType type = commands.get(0).executionType();
        for (ExceptionExecutionCommand cmd : commands) {
            if (cmd.executionType() != type) {
                throw new ValidationException("All commands in a bulk execute request must share the same executionType");
            }
        }
        return switch (type) {
            case EXTRA_PROCESS -> extraProcessService.executeBulk(commands, idempotencyKey, actor);
            case RETURN -> returnService.executeBulk(commands, idempotencyKey, actor);
            case REJECT_AND_RESTART -> throw new BusinessRuleException("execute type not supported yet");
        };
    }

    @Transactional(readOnly = true)
    public PageQuery.PageResult<AwaitingAssignmentItemResponse> listAwaitingAssignment(
            UUID scId,
            UUID scProductId,
            AwaitingAssignmentReasonCode reasonCode,
            Integer page,
            Integer size) {
        if (permissionService != null && !permissionService.has(PERMISSION_PLANNING_VIEW)) {
            throw new AccessDeniedException("Missing permission: " + PERMISSION_PLANNING_VIEW);
        }
        int p = page == null ? 0 : page;
        int s = size == null ? DEFAULT_PAGE_SIZE : size;
        if (p < 0) {
            throw new ValidationException("page must be >= 0");
        }
        if (s < 1 || s > MAX_PAGE_SIZE) {
            throw new ValidationException("size must be between 1 and " + MAX_PAGE_SIZE);
        }
        return executionRepository.findAwaitingAssignment(scId, scProductId, reasonCode, p, s);
    }
}
