package com.velan.production.quality.internal.application;

import com.velan.production.quality.api.AwaitingAssignmentItemResponse;
import com.velan.production.quality.api.AwaitingReplacementReleaseItemResponse;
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
import com.velan.production.vendor.api.VendorReturnQcBridgePort;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ExceptionExecutionDispatcherService {

    public static final String PERMISSION_QC_DISPOSITION_DECIDE = "QC_DISPOSITION_DECIDE";
    public static final String PERMISSION_PLANNING_VIEW = "PLANNING_VIEW";
    public static final String PERMISSION_PLANNING_MANAGE = "PLANNING_MANAGE";
    public static final int DEFAULT_PAGE_SIZE = 50;
    public static final int MAX_PAGE_SIZE = 200;

    private final ExtraProcessExecutionService extraProcessService;
    private final ReturnExecutionService returnService;
    private final RejectAndRestartExecutionService rejectAndRestartService;
    private final ContinueExecutionService continueService;
    private final ExceptionExecutionRepository executionRepository;
    private final PermissionService permissionService;
    private final VendorReturnQcBridgePort vendorReturnQcBridgePort;
    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;

    @Autowired
    public ExceptionExecutionDispatcherService(
            ExtraProcessExecutionService extraProcessService,
            ReturnExecutionService returnService,
            ObjectProvider<RejectAndRestartExecutionService> rejectAndRestartServiceProvider,
            ObjectProvider<ContinueExecutionService> continueServiceProvider,
            ExceptionExecutionRepository executionRepository,
            ObjectProvider<PermissionService> permissionServiceProvider,
            ObjectProvider<VendorReturnQcBridgePort> vendorReturnQcBridgePortProvider,
            ObjectProvider<NamedParameterJdbcTemplate> jdbcProvider,
            ObjectProvider<Clock> clockProvider) {
        this(
                extraProcessService,
                returnService,
                rejectAndRestartServiceProvider != null ? rejectAndRestartServiceProvider.getIfAvailable() : null,
                continueServiceProvider != null ? continueServiceProvider.getIfAvailable() : null,
                executionRepository,
                permissionServiceProvider != null ? permissionServiceProvider.getIfAvailable() : null,
                vendorReturnQcBridgePortProvider != null ? vendorReturnQcBridgePortProvider.getIfAvailable() : null,
                jdbcProvider != null ? jdbcProvider.getIfAvailable() : null,
                clockProvider != null ? clockProvider.getIfAvailable(Clock::systemUTC) : Clock.systemUTC());
    }

    public ExceptionExecutionDispatcherService(
            ExtraProcessExecutionService extraProcessService,
            ReturnExecutionService returnService,
            ObjectProvider<RejectAndRestartExecutionService> rejectAndRestartServiceProvider,
            ObjectProvider<ContinueExecutionService> continueServiceProvider,
            ExceptionExecutionRepository executionRepository,
            ObjectProvider<PermissionService> permissionServiceProvider) {
        this(
                extraProcessService,
                returnService,
                rejectAndRestartServiceProvider != null ? rejectAndRestartServiceProvider.getIfAvailable() : null,
                continueServiceProvider != null ? continueServiceProvider.getIfAvailable() : null,
                executionRepository,
                permissionServiceProvider != null ? permissionServiceProvider.getIfAvailable() : null,
                null,
                null,
                Clock.systemUTC());
    }

    public ExceptionExecutionDispatcherService(
            ExtraProcessExecutionService extraProcessService,
            ReturnExecutionService returnService,
            ExceptionExecutionRepository executionRepository,
            PermissionService permissionService) {
        this(extraProcessService, returnService, null, null, executionRepository, permissionService, null, null, Clock.systemUTC());
    }

    public ExceptionExecutionDispatcherService(
            ExtraProcessExecutionService extraProcessService,
            ReturnExecutionService returnService,
            RejectAndRestartExecutionService rejectAndRestartService,
            ExceptionExecutionRepository executionRepository,
            PermissionService permissionService) {
        this(extraProcessService, returnService, rejectAndRestartService, null, executionRepository, permissionService, null, null, Clock.systemUTC());
    }

    public ExceptionExecutionDispatcherService(
            ExtraProcessExecutionService extraProcessService,
            ReturnExecutionService returnService,
            RejectAndRestartExecutionService rejectAndRestartService,
            ContinueExecutionService continueService,
            ExceptionExecutionRepository executionRepository,
            PermissionService permissionService) {
        this(extraProcessService, returnService, rejectAndRestartService, continueService, executionRepository, permissionService, null, null, Clock.systemUTC());
    }

    public ExceptionExecutionDispatcherService(
            ExtraProcessExecutionService extraProcessService,
            ReturnExecutionService returnService,
            RejectAndRestartExecutionService rejectAndRestartService,
            ContinueExecutionService continueService,
            ExceptionExecutionRepository executionRepository,
            PermissionService permissionService,
            VendorReturnQcBridgePort vendorReturnQcBridgePort,
            NamedParameterJdbcTemplate jdbc,
            Clock clock) {
        this.extraProcessService = Objects.requireNonNull(extraProcessService, "extraProcessService must not be null");
        this.returnService = Objects.requireNonNull(returnService, "returnService must not be null");
        this.rejectAndRestartService = rejectAndRestartService;
        this.continueService = continueService;
        this.executionRepository = Objects.requireNonNull(executionRepository, "executionRepository must not be null");
        this.permissionService = permissionService;
        this.vendorReturnQcBridgePort = vendorReturnQcBridgePort;
        this.jdbc = jdbc;
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    public ExceptionExecutionResult execute(
            ExceptionExecutionCommand command,
            String idempotencyKey,
            AuthenticatedUser actor) {
        Objects.requireNonNull(command, "command must not be null");
        ExceptionExecutionResult result = switch (command.executionType()) {
            case EXTRA_PROCESS -> extraProcessService.execute(command, idempotencyKey, actor);
            case RETURN -> returnService.executeBulk(List.of(command), idempotencyKey, actor).get(0);
            case REJECT_AND_RESTART -> {
                validateRejectFieldsAbsent(command);
                yield requireRejectService().execute(command, idempotencyKey, actor);
            }
            case CONTINUE -> {
                validateRejectFieldsAbsent(command);
                yield requireContinueService().execute(command, idempotencyKey, actor);
            }
        };
        notifyVendorBridge(List.of(command), actor);
        return result;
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
            if (type == ExecutionType.REJECT_AND_RESTART || type == ExecutionType.CONTINUE) {
                validateRejectFieldsAbsent(cmd);
            }
        }
        List<ExceptionExecutionResult> results = switch (type) {
            case EXTRA_PROCESS -> extraProcessService.executeBulk(commands, idempotencyKey, actor);
            case RETURN -> returnService.executeBulk(commands, idempotencyKey, actor);
            case REJECT_AND_RESTART -> requireRejectService().executeBulk(commands, idempotencyKey, actor);
            case CONTINUE -> requireContinueService().executeBulk(commands, idempotencyKey, actor);
        };
        notifyVendorBridge(commands, actor);
        return results;
    }

    private void notifyVendorBridge(List<ExceptionExecutionCommand> commands, AuthenticatedUser actor) {
        if (vendorReturnQcBridgePort == null || jdbc == null || commands == null || commands.isEmpty()) {
            return;
        }
        List<UUID> exIds = commands.stream()
                .map(c -> c.exceptionId())
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (exIds.isEmpty()) {
            return;
        }
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT qe.id, qe.piece_operation_id, qe.piece_id,
                       (
                           SELECT pd.reason FROM pm_dispositions pd
                           WHERE pd.qc_exception_id = qe.id
                           ORDER BY pd.decided_at DESC, pd.id DESC
                           LIMIT 1
                       ) AS disposition_reason
                FROM qc_exceptions qe
                WHERE qe.id IN (:ids)
                """, new MapSqlParameterSource("ids", exIds));
        Map<UUID, Map<String, Object>> byExId = new java.util.HashMap<>();
        for (Map<String, Object> r : rows) {
            byExId.put((UUID) r.get("id"), r);
        }
        Instant now = Instant.now(clock);
        UUID actorId = actor != null ? actor.userId() : null;
        for (ExceptionExecutionCommand cmd : commands) {
            Map<String, Object> r = byExId.get(cmd.exceptionId());
            if (r == null) {
                continue;
            }
            String reason = (cmd.instructions() != null && !cmd.instructions().isBlank())
                    ? cmd.instructions().trim()
                    : (r.get("disposition_reason") != null ? String.valueOf(r.get("disposition_reason")) : null);
            vendorReturnQcBridgePort.onPmDispositionExecuted(
                    (UUID) r.get("piece_operation_id"),
                    (UUID) r.get("piece_id"),
                    cmd.executionType().name(),
                    reason,
                    actorId,
                    now);
        }
    }

    @Transactional(readOnly = true)
    public PageQuery.PageResult<AwaitingAssignmentItemResponse> listAwaitingAssignment(
            UUID scId,
            UUID scProductId,
            AwaitingAssignmentReasonCode reasonCode,
            Integer page,
            Integer size) {
        requirePlanningPermission();
        int p = normalizePage(page);
        int s = normalizeSize(size);
        return executionRepository.findAwaitingAssignment(scId, scProductId, reasonCode, p, s);
    }

    @Transactional(readOnly = true)
    public PageQuery.PageResult<AwaitingReplacementReleaseItemResponse> listAwaitingReplacementRelease(
            UUID scId,
            UUID scProductId,
            Integer page,
            Integer size) {
        requirePlanningPermission();
        int p = normalizePage(page);
        int s = normalizeSize(size);
        return executionRepository.findAwaitingReplacementRelease(scId, scProductId, p, s);
    }

    private RejectAndRestartExecutionService requireRejectService() {
        if (rejectAndRestartService == null) {
            throw new IllegalStateException("RejectAndRestartExecutionService is not configured");
        }
        return rejectAndRestartService;
    }

    private static void validateRejectFieldsAbsent(ExceptionExecutionCommand cmd) {
        String label = cmd.executionType().name();
        if (cmd.targetSnapshotStepId() != null) {
            throw new BusinessRuleException("targetSnapshotStepId is not allowed for " + label);
        }
        if (cmd.extraOperationId() != null) {
            throw new BusinessRuleException("extraOperationId is not allowed for " + label);
        }
        if (cmd.instructions() != null && !cmd.instructions().isBlank()) {
            throw new BusinessRuleException("instructions is not allowed for " + label);
        }
        if (cmd.dynamicLimits() != null && !cmd.dynamicLimits().isEmpty()) {
            throw new BusinessRuleException("dynamicLimits is not allowed for " + label);
        }
    }

    private void requirePlanningPermission() {
        if (permissionService != null
                && !permissionService.has(PERMISSION_PLANNING_VIEW)
                && !permissionService.has(PERMISSION_PLANNING_MANAGE)) {
            throw new AccessDeniedException(
                    "Missing permission: " + PERMISSION_PLANNING_VIEW + " or " + PERMISSION_PLANNING_MANAGE);
        }
    }

    private static int normalizePage(Integer page) {
        int p = page == null ? 0 : page;
        if (p < 0) {
            throw new ValidationException("page must be >= 0");
        }
        return p;
    }

    private static int normalizeSize(Integer size) {
        int s = size == null ? DEFAULT_PAGE_SIZE : size;
        if (s < 1 || s > MAX_PAGE_SIZE) {
            throw new ValidationException("size must be between 1 and " + MAX_PAGE_SIZE);
        }
        return s;
    }

    private ContinueExecutionService requireContinueService() {
        if (continueService == null) {
            throw new IllegalStateException("ContinueExecutionService is not available");
        }
        return continueService;
    }
}
