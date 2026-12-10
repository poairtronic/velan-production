package com.velan.production.integration.api;

import java.time.Instant;
import java.util.UUID;

/**
 * Domain/application event published after commit when an ECR outbox event
 * reaches {@code PUBLISHED} (either via live/fake dispatch or manual Admin resolution)
 * with a confirmed ECR {@code reportNumber}.
 * <p>
 * Phase 31 listens to this event to persist {@code ecr_report_number} on {@code qc_exceptions}.
 */
public record EcrReportDelivered(
        UUID outboxEventId,
        String aggregateType,
        String aggregateId,
        UUID scId,
        String reportNumber,
        String reportId,
        Instant publishedAt,
        boolean manualResolve) {

    public EcrReportDelivered(
            UUID outboxEventId,
            String aggregateType,
            String aggregateId,
            UUID scId,
            String reportNumber,
            String reportId,
            Instant publishedAt) {
        this(outboxEventId, aggregateType, aggregateId, scId, reportNumber, reportId, publishedAt, false);
    }
}
