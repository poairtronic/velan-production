package com.velan.production.quality.internal.domain;

import com.velan.production.quality.api.domain.EcrDeliveryStatus;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Repository port for persisting and querying ECR delivery metadata on {@code qc_exceptions}.
 */
public interface QcExceptionEcrRepository {

    record QcExceptionEcrStatusView(
            UUID exceptionId,
            UUID ecrOutboxEventId,
            EcrDeliveryStatus ecrStatus,
            String ecrReportNumber,
            String ecrReportId,
            Instant ecrSentAt) {
    }

    void writeDelivery(
            UUID exceptionId,
            UUID outboxEventId,
            EcrDeliveryStatus ecrStatus,
            String ecrReportNumber,
            String ecrReportId,
            Instant ecrSentAt);

    Optional<QcExceptionEcrStatusView> findEcrStatus(UUID exceptionId);
}
