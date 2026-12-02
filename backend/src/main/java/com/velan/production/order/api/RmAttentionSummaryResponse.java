package com.velan.production.order.api;

import com.velan.production.order.internal.domain.RmAttentionPolicy.ReasonGroup;
import com.velan.production.order.internal.domain.RmAttentionReasonCode;
import com.velan.production.order.internal.domain.RmAttentionSeverity;
import com.velan.production.order.internal.domain.RmAttentionStatus;
import java.time.Instant;
import java.util.UUID;

public record RmAttentionSummaryResponse(
        UUID id,
        RmAttentionReasonCode reasonCode,
        ReasonGroup reasonGroup,
        RmAttentionSeverity severity,
        String rmScId,
        UUID scId,
        String rmItemId,
        String scNumber,
        RmAttentionStatus status,
        Instant createdAt,
        ActorSummary resolvedBy,
        Instant resolvedAt,
        String resolutionNote,
        boolean canDismiss,
        boolean canResolve,
        boolean canReEvaluate) {

    public record ActorSummary(UUID id, String employeeId, String name) {
    }
}
