package com.velan.production.order.internal.application;

import com.velan.production.integration.api.RmScInboxPort;
import com.velan.production.integration.api.RmScInboxPort.RequeueResult;
import com.velan.production.integration.api.RmScPollCompletedEvent;
import com.velan.production.integration.api.domain.RequeueOutcome;
import com.velan.production.order.api.RmAttentionDetailResponse;
import com.velan.production.order.api.RmAttentionQueueSummaryResponse;
import com.velan.production.order.api.RmAttentionSummaryResponse;
import com.velan.production.order.internal.application.RmIntakeRepository.AttentionActionState;
import com.velan.production.order.internal.application.RmIntakeRepository.AttentionDetailRow;
import com.velan.production.order.internal.application.RmIntakeRepository.AttentionFilter;
import com.velan.production.order.internal.application.RmIntakeRepository.AttentionListRow;
import com.velan.production.order.internal.application.RmIntakeRepository.AttentionSummaryCountRow;
import com.velan.production.order.internal.domain.RmAttentionPolicy;
import com.velan.production.order.internal.domain.RmAttentionPolicy.AllowedActions;
import com.velan.production.order.internal.domain.RmAttentionReasonCode;
import com.velan.production.order.internal.domain.RmAttentionSeverity;
import com.velan.production.order.internal.domain.RmAttentionStatus;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ErrorCode;
import com.velan.production.shared.error.MasterDataErrors;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.persistence.MasterDataQuerySupport;
import com.velan.production.shared.persistence.PageQuery;
import com.velan.production.shared.security.AuthenticatedUser;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Application service for querying, dismissing, resolving, and re-evaluating RM intake attention items.
 */
@Service
public class RmAttentionService {

    private static final Set<String> ALLOWED_SORT_FIELDS = Set.of(
            "createdAt", "severity", "reasonCode", "status", "scNumber", "resolvedAt");

    private final RmIntakeRepository repository;
    private final RmScInboxPort inboxPort;
    private final AuditService auditService;
    private final ApplicationEventPublisher eventPublisher;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public RmAttentionService(
            RmIntakeRepository repository,
            RmScInboxPort inboxPort,
            AuditService auditService,
            ApplicationEventPublisher eventPublisher,
            ObjectProvider<ObjectMapper> objectMapperProvider,
            ObjectProvider<Clock> clockProvider) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.inboxPort = Objects.requireNonNull(inboxPort, "inboxPort must not be null");
        this.auditService = Objects.requireNonNull(auditService, "auditService must not be null");
        this.eventPublisher = eventPublisher;
        this.objectMapper = objectMapperProvider != null
                ? objectMapperProvider.getIfAvailable(() -> JsonMapper.builder().build())
                : JsonMapper.builder().build();
        this.clock = clockProvider != null ? clockProvider.getIfAvailable(Clock::systemUTC) : Clock.systemUTC();
    }

    @Transactional(readOnly = true)
    public PageQuery.PageResult<RmAttentionSummaryResponse> list(
            Integer page,
            Integer size,
            String sort,
            RmAttentionStatus status,
            RmAttentionSeverity severity,
            RmAttentionReasonCode reasonCode,
            String rmScId,
            String scNumber,
            Instant createdFrom,
            Instant createdTo) {
        if (createdFrom != null && createdTo != null && createdFrom.isAfter(createdTo)) {
            throw new ValidationException("'createdFrom' must not be after 'createdTo'");
        }
        PageQuery pq = MasterDataQuerySupport.buildPageQuery(page, size, sort, ALLOWED_SORT_FIELDS);
        AttentionFilter filter = new AttentionFilter(
                status, severity, reasonCode, rmScId, scNumber, createdFrom, createdTo);
        PageQuery.PageResult<AttentionListRow> rows = repository.listAttention(pq, filter);
        List<RmAttentionSummaryResponse> items = rows.items().stream()
                .map(RmAttentionService::toSummaryResponse)
                .toList();
        return new PageQuery.PageResult<>(items, rows.page(), rows.size(), rows.totalElements(), rows.totalPages());
    }

    @Transactional(readOnly = true)
    public RmAttentionDetailResponse getDetail(UUID id) {
        AttentionDetailRow detail = repository.findAttentionDetail(id)
                .orElseThrow(() -> MasterDataErrors.notFound("RmIntakeAttention", id));
        return toDetailResponse(detail);
    }

    @Transactional(readOnly = true)
    public RmAttentionQueueSummaryResponse getSummary() {
        List<AttentionSummaryCountRow> rows = repository.findOpenAttentionSummaryRows();
        long total = 0L;
        Map<String, Long> bySeverity = new LinkedHashMap<>();
        bySeverity.put(RmAttentionSeverity.ERROR.name(), 0L);
        bySeverity.put(RmAttentionSeverity.WARN.name(), 0L);
        Map<String, Long> byReason = new LinkedHashMap<>();
        for (AttentionSummaryCountRow row : rows) {
            total += row.count();
            bySeverity.merge(row.severity().name(), row.count(), (a, b) -> a + b);
            byReason.merge(row.reasonCode().name(), row.count(), (a, b) -> a + b);
        }
        return new RmAttentionQueueSummaryResponse(total, Map.copyOf(bySeverity), Map.copyOf(byReason));
    }

    @Transactional
    public RmAttentionDetailResponse dismiss(UUID id, String rawNote, AuthenticatedUser actor) {
        AttentionActionState state = repository.findAttentionActionState(id)
                .orElseThrow(() -> MasterDataErrors.notFound("RmIntakeAttention", id));
        String note = RmAttentionPolicy.validateDismiss(state.reasonCode(), state.status(), rawNote);
        return applyTransition(state, RmAttentionStatus.DISMISSED, note, actor);
    }

    @Transactional
    public RmAttentionDetailResponse resolve(UUID id, String rawNote, AuthenticatedUser actor) {
        AttentionActionState state = repository.findAttentionActionState(id)
                .orElseThrow(() -> MasterDataErrors.notFound("RmIntakeAttention", id));
        String note = RmAttentionPolicy.validateResolve(state.reasonCode(), state.status(), rawNote);
        return applyTransition(state, RmAttentionStatus.RESOLVED, note, actor);
    }

    @Transactional
    public RmAttentionDetailResponse reEvaluate(UUID id, AuthenticatedUser actor) {
        AttentionActionState state = repository.findAttentionActionState(id)
                .orElseThrow(() -> MasterDataErrors.notFound("RmIntakeAttention", id));
        RmAttentionPolicy.validateReEvaluate(
                state.reasonCode(), state.status(), state.rmScId(), state.registryImportedScId());

        RequeueResult requeue = inboxPort.requeueLatestSizeCardEvent(state.rmScId());
        if (requeue.outcome() == RequeueOutcome.NOT_FOUND) {
            throw new BusinessRuleException("No stored RM inbox payload available to re-evaluate");
        }
        if (requeue.outcome() == RequeueOutcome.PAYLOAD_UNUSABLE) {
            throw new BusinessRuleException(
                    "Stored RM payload was purged or unusable; wait for the next RM update");
        }
        if (requeue.outcome() == RequeueOutcome.ALREADY_PENDING) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Latest RM inbox event is already PENDING re-evaluation");
        }

        UUID actorId = resolveActorId(actor);
        String actorRole = resolveActorRole(actor);
        Map<String, Object> oldVal = new LinkedHashMap<>();
        oldVal.put("eventStatus", requeue.previousStatus());
        Map<String, Object> newVal = new LinkedHashMap<>();
        newVal.put("eventId", requeue.eventId().toString());
        newVal.put("eventStatus", "PENDING");
        newVal.put("rmScId", state.rmScId());
        newVal.put("reasonCode", state.reasonCode().name());

        auditService.record(
                AuditEvent.of(
                        AuditAction.UPDATE,
                        "rm_intake_attention",
                        id.toString(),
                        state.scId(),
                        oldVal,
                        newVal,
                        "Re-queued RM inbox event for re-evaluation"),
                actorId,
                actorRole);

        publishAfterCommit(new RmScPollCompletedEvent(clock.instant(), false));
        return getDetail(id);
    }

    private RmAttentionDetailResponse applyTransition(
            AttentionActionState state,
            RmAttentionStatus targetStatus,
            String note,
            AuthenticatedUser actor) {
        Instant now = clock.instant();
        UUID actorId = resolveActorId(actor);
        String actorRole = resolveActorRole(actor);

        int updated = repository.transitionAttentionStatus(
                state.id(), RmAttentionStatus.OPEN, targetStatus, actorId, now, note);
        if (updated == 0) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Attention item was already modified concurrently; reload and retry: " + state.id());
        }

        auditService.record(
                AuditEvent.of(
                        AuditAction.UPDATE,
                        "rm_intake_attention",
                        state.id().toString(),
                        state.scId(),
                        Map.of("status", state.status().name()),
                        Map.of("status", targetStatus.name(), "reasonCode", state.reasonCode().name()),
                        note),
                actorId,
                actorRole);

        return getDetail(state.id());
    }

    private void publishAfterCommit(RmScPollCompletedEvent event) {
        if (eventPublisher == null) {
            return;
        }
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

    private static RmAttentionSummaryResponse toSummaryResponse(AttentionListRow row) {
        AllowedActions actions = RmAttentionPolicy.allowedActions(
                row.reasonCode(), row.status(), row.rmScId(), row.registryImportedScId());
        return new RmAttentionSummaryResponse(
                row.id(),
                row.reasonCode(),
                RmAttentionPolicy.groupOf(row.reasonCode()),
                row.severity(),
                row.rmScId(),
                row.scId(),
                row.rmItemId(),
                row.scNumber(),
                row.status(),
                row.createdAt(),
                actorSummary(row.resolvedBy(), row.resolvedByEmployeeId(), row.resolvedByName()),
                row.resolvedAt(),
                row.resolutionNote(),
                actions.canDismiss(),
                actions.canResolve(),
                actions.canReEvaluate());
    }

    private RmAttentionDetailResponse toDetailResponse(AttentionDetailRow detail) {
        AttentionListRow row = detail.summary();
        AllowedActions actions = RmAttentionPolicy.allowedActions(
                row.reasonCode(), row.status(), row.rmScId(), row.registryImportedScId());
        JsonNode detailJson = parseDetailJson(detail.detailJson());

        RmAttentionDetailResponse.LinkedScSummary linkedSc = detail.linkedScId() == null
                ? null
                : new RmAttentionDetailResponse.LinkedScSummary(
                        detail.linkedScId(),
                        detail.linkedScNumber(),
                        detail.linkedScStatus(),
                        detail.linkedScSource(),
                        detail.linkedPoId(),
                        detail.linkedPoNumber());

        RmAttentionDetailResponse.RegistryState regState = detail.regRmScId() == null
                ? null
                : new RmAttentionDetailResponse.RegistryState(
                        detail.regRmScId(),
                        detail.regScNumber(),
                        detail.regPoNumber(),
                        detail.regRmStatus(),
                        detail.regRmVersion(),
                        detail.regRmUpdatedAt(),
                        detail.regIsBaseline(),
                        detail.regImportedScId(),
                        detail.regLastSeenAt());

        return new RmAttentionDetailResponse(
                row.id(),
                row.reasonCode(),
                RmAttentionPolicy.groupOf(row.reasonCode()),
                row.severity(),
                row.rmScId(),
                row.scId(),
                row.rmItemId(),
                row.scNumber(),
                detailJson,
                detail.fingerprint(),
                row.status(),
                row.createdAt(),
                actorSummary(row.resolvedBy(), row.resolvedByEmployeeId(), row.resolvedByName()),
                row.resolvedAt(),
                row.resolutionNote(),
                actions.canDismiss(),
                actions.canResolve(),
                actions.canReEvaluate(),
                linkedSc,
                regState);
    }

    private JsonNode parseDetailJson(String json) {
        if (json == null || json.isBlank()) {
            return objectMapper.createObjectNode();
        }
        try {
            return objectMapper.readTree(json);
        } catch (Exception ex) {
            return objectMapper.createObjectNode().put("raw", json);
        }
    }

    private static RmAttentionSummaryResponse.ActorSummary actorSummary(
            UUID userId, String employeeId, String name) {
        if (userId == null) {
            return null;
        }
        return new RmAttentionSummaryResponse.ActorSummary(userId, employeeId, name);
    }

    private static UUID resolveActorId(AuthenticatedUser actor) {
        return actor != null ? actor.userId() : AuditService.SYSTEM_ACTOR_ID;
    }

    private static String resolveActorRole(AuthenticatedUser actor) {
        if (actor != null && actor.roles() != null && !actor.roles().isEmpty()) {
            return actor.roles().getFirst();
        }
        return "SYSTEM";
    }
}
