package com.velan.production.order.api;

import com.velan.production.order.internal.domain.IntakeSource;
import com.velan.production.order.internal.domain.RmAttentionPolicy.ReasonGroup;
import com.velan.production.order.internal.domain.RmAttentionReasonCode;
import com.velan.production.order.internal.domain.RmAttentionSeverity;
import com.velan.production.order.internal.domain.RmAttentionStatus;
import com.velan.production.order.internal.domain.ScStatus;
import java.time.Instant;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

public record RmAttentionDetailResponse(
        UUID id,
        RmAttentionReasonCode reasonCode,
        ReasonGroup reasonGroup,
        RmAttentionSeverity severity,
        String rmScId,
        UUID scId,
        String rmItemId,
        String scNumber,
        JsonNode detail,
        String fingerprint,
        RmAttentionStatus status,
        Instant createdAt,
        RmAttentionSummaryResponse.ActorSummary resolvedBy,
        Instant resolvedAt,
        String resolutionNote,
        boolean canDismiss,
        boolean canResolve,
        boolean canReEvaluate,
        LinkedScSummary linkedSizeCard,
        RegistryState registryState) {

    public record LinkedScSummary(
            UUID id,
            String scNumber,
            ScStatus status,
            IntakeSource source,
            UUID poId,
            String poNumber) {
    }

    public record RegistryState(
            String rmScId,
            String scNumber,
            String poNumber,
            String rmStatus,
            Long rmVersion,
            Instant rmUpdatedAt,
            boolean isBaseline,
            UUID importedScId,
            Instant lastSeenAt) {
    }
}
