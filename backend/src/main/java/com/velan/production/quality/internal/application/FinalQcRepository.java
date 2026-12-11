package com.velan.production.quality.internal.application;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface FinalQcRepository {

    boolean hasPassedFinalQc(UUID scId);

    UUID insertInspection(UUID scId, UUID inspectorId, String decision, String notes, Instant inspectedAt);

    List<FinalQcInspectionRow> findHistoryByScId(UUID scId);

    record FinalQcInspectionRow(
            UUID id,
            UUID scId,
            UUID inspectorId,
            String decision,
            String notes,
            Instant inspectedAt
    ) {}
}
