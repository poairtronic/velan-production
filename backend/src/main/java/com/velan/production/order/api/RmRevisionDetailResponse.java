package com.velan.production.order.api;

import com.velan.production.order.internal.domain.RmRevisionSource;
import com.velan.production.order.internal.domain.RmRevisionStatus;
import java.time.Instant;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

public record RmRevisionDetailResponse(
        UUID id,
        UUID scId,
        int revisionNo,
        String summary,
        Long rmVersion,
        RmRevisionSource source,
        RmRevisionStatus status,
        JsonNode diff,
        RmAttentionSummaryResponse.ActorSummary createdBy,
        Instant createdAt,
        RmAttentionSummaryResponse.ActorSummary appliedBy,
        Instant appliedAt) {
}
