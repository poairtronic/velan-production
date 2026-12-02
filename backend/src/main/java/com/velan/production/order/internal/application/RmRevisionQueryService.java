package com.velan.production.order.internal.application;

import com.velan.production.order.api.RmAttentionSummaryResponse;
import com.velan.production.order.api.RmRevisionDetailResponse;
import com.velan.production.order.api.RmRevisionSummaryResponse;
import com.velan.production.order.internal.application.OrderRepository.RmRevisionRow;
import com.velan.production.order.internal.domain.RmAttentionPolicy;
import com.velan.production.order.internal.domain.RmRevisionStatus;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ErrorCode;
import com.velan.production.shared.error.MasterDataErrors;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.persistence.MasterDataQuerySupport;
import com.velan.production.shared.persistence.PageQuery;
import com.velan.production.shared.security.AuthenticatedUser;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Query and PM acknowledge/dismiss service for Size Card RM revisions ({@code sc_revisions}).
 */
@Service
public class RmRevisionQueryService {

    private static final Set<String> ALLOWED_SORT_FIELDS = Set.of("revisionNo", "createdAt", "status");

    private final OrderRepository orderRepository;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public RmRevisionQueryService(
            OrderRepository orderRepository,
            AuditService auditService,
            ObjectProvider<ObjectMapper> objectMapperProvider,
            ObjectProvider<Clock> clockProvider) {
        this.orderRepository = Objects.requireNonNull(orderRepository, "orderRepository must not be null");
        this.auditService = Objects.requireNonNull(auditService, "auditService must not be null");
        this.objectMapper = objectMapperProvider != null
                ? objectMapperProvider.getIfAvailable(() -> JsonMapper.builder().build())
                : JsonMapper.builder().build();
        this.clock = clockProvider != null ? clockProvider.getIfAvailable(Clock::systemUTC) : Clock.systemUTC();
    }

    @Transactional(readOnly = true)
    public PageQuery.PageResult<RmRevisionSummaryResponse> list(UUID scId, Integer page, Integer size) {
        PageQuery pq = MasterDataQuerySupport.buildPageQuery(page, size, "revisionNo,desc", ALLOWED_SORT_FIELDS);
        PageQuery.PageResult<RmRevisionRow> rows = orderRepository.listRmRevisions(scId, pq);
        List<RmRevisionSummaryResponse> items = rows.items().stream()
                .map(RmRevisionQueryService::toSummary)
                .toList();
        return new PageQuery.PageResult<>(items, rows.page(), rows.size(), rows.totalElements(), rows.totalPages());
    }

    @Transactional(readOnly = true)
    public RmRevisionDetailResponse getDetail(UUID scId, UUID revisionId) {
        RmRevisionRow row = orderRepository.findRmRevisionDetail(scId, revisionId)
                .orElseThrow(() -> MasterDataErrors.notFound("RmRevision", revisionId));
        return toDetail(row);
    }

    @Transactional
    public RmRevisionDetailResponse acknowledge(
            UUID scId, UUID revisionId, String rawNote, AuthenticatedUser actor) {
        return transitionProposal(scId, revisionId, RmRevisionStatus.APPLIED, rawNote, actor);
    }

    @Transactional
    public RmRevisionDetailResponse dismiss(
            UUID scId, UUID revisionId, String rawNote, AuthenticatedUser actor) {
        return transitionProposal(scId, revisionId, RmRevisionStatus.DISMISSED, rawNote, actor);
    }

    private RmRevisionDetailResponse transitionProposal(
            UUID scId,
            UUID revisionId,
            RmRevisionStatus targetStatus,
            String rawNote,
            AuthenticatedUser actor) {
        String note = rawNote == null ? "" : rawNote.trim();
        if (note.length() < RmAttentionPolicy.MIN_NOTE_LENGTH) {
            throw new ValidationException(
                    "Note must be at least " + RmAttentionPolicy.MIN_NOTE_LENGTH + " characters");
        }
        RmRevisionStatus current = orderRepository.findRmRevisionStatus(scId, revisionId)
                .orElseThrow(() -> MasterDataErrors.notFound("RmRevision", revisionId));
        if (current != RmRevisionStatus.PROPOSED) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Revision is already " + current + " and cannot be transitioned");
        }

        UUID actorId = actor != null ? actor.userId() : AuditService.SYSTEM_ACTOR_ID;
        String actorRole = (actor != null && actor.roles() != null && !actor.roles().isEmpty())
                ? actor.roles().getFirst()
                : "SYSTEM";
        Instant now = clock.instant();

        int updated = orderRepository.transitionProposedRevision(
                scId, revisionId, targetStatus, actorId, now, note);
        if (updated == 0) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Revision was modified concurrently; reload and retry: " + revisionId);
        }

        auditService.record(
                AuditEvent.of(
                        AuditAction.UPDATE,
                        "sc_revision",
                        revisionId.toString(),
                        scId,
                        Map.of("status", RmRevisionStatus.PROPOSED.name()),
                        Map.of("status", targetStatus.name()),
                        note),
                actorId,
                actorRole);

        return getDetail(scId, revisionId);
    }

    private static RmRevisionSummaryResponse toSummary(RmRevisionRow r) {
        return new RmRevisionSummaryResponse(
                r.id(),
                r.scId(),
                r.revisionNo(),
                r.summary(),
                r.rmVersion(),
                r.source(),
                r.status(),
                actor(r.createdBy(), r.createdByEmployeeId(), r.createdByName()),
                r.createdAt(),
                actor(r.appliedBy(), r.appliedByEmployeeId(), r.appliedByName()),
                r.appliedAt());
    }

    private RmRevisionDetailResponse toDetail(RmRevisionRow r) {
        return new RmRevisionDetailResponse(
                r.id(),
                r.scId(),
                r.revisionNo(),
                r.summary(),
                r.rmVersion(),
                r.source(),
                r.status(),
                parseJson(r.diffJson()),
                actor(r.createdBy(), r.createdByEmployeeId(), r.createdByName()),
                r.createdAt(),
                actor(r.appliedBy(), r.appliedByEmployeeId(), r.appliedByName()),
                r.appliedAt());
    }

    private JsonNode parseJson(String json) {
        if (json == null || json.isBlank()) {
            return objectMapper.createObjectNode();
        }
        try {
            return objectMapper.readTree(json);
        } catch (Exception ex) {
            return objectMapper.createObjectNode().put("raw", json);
        }
    }

    private static RmAttentionSummaryResponse.ActorSummary actor(UUID id, String empId, String name) {
        if (id == null) {
            return null;
        }
        return new RmAttentionSummaryResponse.ActorSummary(id, empId, name);
    }
}
