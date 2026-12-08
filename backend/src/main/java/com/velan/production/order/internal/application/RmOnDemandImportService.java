package com.velan.production.order.internal.application;

import com.velan.production.integration.api.RmMappingIssue;
import com.velan.production.integration.api.RmScContractDtos.RmScContractPayload;
import com.velan.production.integration.api.RmScInboxPort;
import com.velan.production.integration.api.RmScInboxPort.RmIntakeConfig;
import com.velan.production.integration.api.RmScInboxPort.RmPendingScEvent;
import com.velan.production.integration.api.RmScInboxPort.RmScMappingResult;
import com.velan.production.integration.api.RmScInboxPort.RmScSyncCursorState;
import com.velan.production.order.api.RmAvailableScSummaryResponse;
import com.velan.production.order.api.RmIntakeStatusResponse;
import com.velan.production.order.api.SizeCardDetailResponse;
import com.velan.production.order.internal.application.RmIntakeRepository.AvailableFilter;
import com.velan.production.order.internal.application.RmIntakeRepository.AvailableScRow;
import com.velan.production.order.internal.application.RmIntakeRepository.IntakeStatusCounts;
import com.velan.production.order.internal.application.RmIntakeRepository.RmScRegistryEntry;
import com.velan.production.order.internal.application.RmIntakeValidator.ValidationFlag;
import com.velan.production.order.internal.application.RmProductResolver.RmIntakeFlaggedException;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ErrorCode;
import com.velan.production.shared.error.MasterDataErrors;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.persistence.MasterDataQuerySupport;
import com.velan.production.shared.persistence.PageQuery;
import com.velan.production.shared.security.AuthenticatedUser;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Phase 18.6 query and on-demand import service for RM Size Cards in {@code rm_sc_registry}
 * (baseline and in-progress RM Size Cards eligible for explicit PM/Admin import).
 */
@Service
public class RmOnDemandImportService {

    private static final Set<String> ALLOWED_SORT_FIELDS = Set.of(
            "rmUpdatedAt", "firstSeenAt", "lastSeenAt", "scNumber", "poNumber", "rmStatus");

    private final RmScInboxPort inboxPort;
    private final RmIntakeRepository intakeRepository;
    private final OrderRepository orderRepository;
    private final RmScIntakeService intakeService;
    private final TransactionTemplate transactionTemplate;

    public RmOnDemandImportService(
            RmScInboxPort inboxPort,
            RmIntakeRepository intakeRepository,
            OrderRepository orderRepository,
            RmScIntakeService intakeService,
            ObjectProvider<TransactionTemplate> txTemplateProvider) {
        this.inboxPort = Objects.requireNonNull(inboxPort, "inboxPort must not be null");
        this.intakeRepository = Objects.requireNonNull(intakeRepository, "intakeRepository must not be null");
        this.orderRepository = Objects.requireNonNull(orderRepository, "orderRepository must not be null");
        this.intakeService = Objects.requireNonNull(intakeService, "intakeService must not be null");
        this.transactionTemplate = txTemplateProvider != null ? txTemplateProvider.getIfAvailable() : null;
    }

    @Transactional(readOnly = true)
    public RmIntakeStatusResponse getIntakeStatus() {
        RmIntakeConfig config = inboxPort.getIntakeConfig();
        RmScSyncCursorState cursor = inboxPort.getSizeCardCursorState().orElse(null);
        IntakeStatusCounts counts = intakeRepository.getIntakeStatusCounts();
        return new RmIntakeStatusResponse(
                config.enabled(),
                config.contractVersion(),
                config.batchSize(),
                config.maxRetries(),
                cursor != null ? cursor.lastCursor() : null,
                cursor != null ? cursor.lastSuccessAt() : null,
                cursor != null ? cursor.baselineCompletedAt() : null,
                cursor != null && cursor.lastPollFullSnapshot(),
                counts.availableCount(),
                counts.baselineAvailableCount(),
                counts.importedCount(),
                counts.openAttentionCount());
    }

    @Transactional(readOnly = true)
    public PageQuery.PageResult<RmAvailableScSummaryResponse> listAvailable(
            Integer page,
            Integer size,
            String sort,
            String q,
            String rmStatus,
            Boolean isBaseline) {
        PageQuery pq = MasterDataQuerySupport.buildPageQuery(page, size, sort, ALLOWED_SORT_FIELDS);
        AvailableFilter filter = new AvailableFilter(q, rmStatus, isBaseline);
        PageQuery.PageResult<AvailableScRow> rows = intakeRepository.listAvailableForImport(pq, filter);
        List<RmAvailableScSummaryResponse> items = rows.items().stream()
                .map(RmOnDemandImportService::toSummary)
                .toList();
        return new PageQuery.PageResult<>(items, rows.page(), rows.size(), rows.totalElements(), rows.totalPages());
    }

    public SizeCardDetailResponse importByRmScId(String rawRmScId, AuthenticatedUser actor) {
        String rmScId = rawRmScId == null ? "" : rawRmScId.trim();
        if (rmScId.isEmpty()) {
            throw new BusinessRuleException("rmScId must not be blank");
        }
        UUID actorId = resolveActorId(actor);
        String actorRole = resolveActorRole(actor);
        RmIntakeConfig config = inboxPort.getIntakeConfig();

        try {
            UUID scId = executeInTx(() -> importInTx(rmScId, config, actorId, actorRole));
            return orderRepository.findSizeCardDetail(scId)
                    .orElseThrow(() -> MasterDataErrors.notFound("SizeCard", scId));
        } catch (OnDemandFlaggedTxAbort flaggedAbort) {
            intakeService.persistFlagsForOnDemand(
                    flaggedAbort.event,
                    flaggedAbort.payload,
                    flaggedAbort.flags,
                    flaggedAbort.preserveBaselineFlag);
            String summary = flaggedAbort.flags.stream()
                    .map(flag -> flag.detail())
                    .filter(s -> s != null && !s.isBlank())
                    .findFirst()
                    .orElse("On-demand import blocked by intake validation rules");
            throw new BusinessRuleException("On-demand import flagged for review: " + summary);
        } catch (OnDemandMappingTxAbort mappingAbort) {
            intakeService.persistMappingIssuesForOnDemand(mappingAbort.event, mappingAbort.issues);
            String summary = mappingAbort.issues.stream()
                    .map(issue -> issue.detail())
                    .filter(s -> s != null && !s.isBlank())
                    .findFirst()
                    .orElse("Stored RM payload could not be mapped");
            throw new BusinessRuleException("Stored RM payload has mapping errors: " + summary);
        }
    }

    private UUID importInTx(
            String rmScId,
            RmIntakeConfig config,
            UUID actorId,
            String actorRole) {
        RmScRegistryEntry reg = intakeRepository.lockRegistryByRmScIdForUpdate(rmScId)
                .orElseThrow(() -> new NotFoundException("RM Size Card registry entry not found: " + rmScId));
        RmAvailableIntakePolicy.validateForOnDemandImport(rmScId, reg.rmStatus(), reg.importedScId());

        UUID existingScId = orderRepository.findSizeCardIdByRmScRef(rmScId).orElse(null);
        if (existingScId != null) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Size Card has already been imported from RM: " + rmScId);
        }

        RmPendingScEvent latestEvent = inboxPort.findLatestSizeCardEvent(rmScId)
                .orElseThrow(() -> new BusinessRuleException(
                        "No stored RM inbox payload available to import for rmScId: " + rmScId));

        RmScMappingResult mapped = inboxPort.mapPendingSizeCardEvent(latestEvent, config.contractVersion());
        if (mapped.payload().isEmpty() || !mapped.issues().isEmpty()) {
            throw new OnDemandMappingTxAbort(latestEvent, mapped.issues());
        }

        RmScContractPayload payload = mapped.payload().get();
        RmAvailableIntakePolicy.validateForOnDemandImport(rmScId, payload.status(), null);

        try {
            return intakeService.createSingleScForOnDemandInCurrentTx(
                    latestEvent, payload, reg.isBaseline(), actorId, actorRole);
        } catch (RmIntakeFlaggedException flaggedEx) {
            throw new OnDemandFlaggedTxAbort(latestEvent, payload, flaggedEx.flags(), reg.isBaseline());
        }
    }

    private <T> T executeInTx(Supplier<T> action) {
        if (transactionTemplate == null) {
            return action.get();
        }
        return transactionTemplate.execute(status -> action.get());
    }

    private static RmAvailableScSummaryResponse toSummary(AvailableScRow row) {
        return new RmAvailableScSummaryResponse(
                row.rmScId(),
                row.scNumber(),
                row.poNumber(),
                row.rmStatus(),
                row.rmVersion(),
                row.rmUpdatedAt(),
                row.firstSeenAt(),
                row.lastSeenAt(),
                row.isBaseline(),
                row.openAttentionCount());
    }

    private static UUID resolveActorId(AuthenticatedUser actor) {
        return actor != null && actor.userId() != null ? actor.userId() : AuditService.SYSTEM_ACTOR_ID;
    }

    private static String resolveActorRole(AuthenticatedUser actor) {
        if (actor != null && actor.roles() != null && !actor.roles().isEmpty()) {
            return actor.roles().getFirst();
        }
        return "PM";
    }

    private static final class OnDemandFlaggedTxAbort extends RuntimeException {
        final RmPendingScEvent event;
        final RmScContractPayload payload;
        final List<ValidationFlag> flags;
        final boolean preserveBaselineFlag;

        OnDemandFlaggedTxAbort(
                RmPendingScEvent event,
                RmScContractPayload payload,
                List<ValidationFlag> flags,
                boolean preserveBaselineFlag) {
            super("On-demand import flagged");
            this.event = event;
            this.payload = payload;
            this.flags = flags;
            this.preserveBaselineFlag = preserveBaselineFlag;
        }
    }

    private static final class OnDemandMappingTxAbort extends RuntimeException {
        final RmPendingScEvent event;
        final List<RmMappingIssue> issues;

        OnDemandMappingTxAbort(RmPendingScEvent event, List<RmMappingIssue> issues) {
            super("On-demand import mapping issues");
            this.event = event;
            this.issues = issues;
        }
    }
}
