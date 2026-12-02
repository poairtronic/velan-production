package com.velan.production.order.internal.application;

import com.velan.production.order.internal.domain.RmAttentionReasonCode;
import com.velan.production.order.internal.domain.RmAttentionSeverity;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Persistence port for {@code rm_sc_registry} and {@code rm_intake_attention}.
 */
public interface RmIntakeRepository {

    record RmScRegistryEntry(
            String rmScId,
            String scNumber,
            String poNumber,
            String rmStatus,
            Long rmVersion,
            Instant rmUpdatedAt,
            boolean isBaseline,
            UUID importedScId,
            String lastPayloadHash) {
    }

    record RmScRegistryUpsert(
            String rmScId,
            String scNumber,
            String poNumber,
            String rmStatus,
            Long rmVersion,
            Instant rmUpdatedAt,
            boolean isBaseline,
            UUID importedScId,
            String lastPayloadHash,
            Instant seenAt) {
    }

    record RmIntakeAttentionInsert(
            UUID id,
            RmAttentionReasonCode reasonCode,
            RmAttentionSeverity severity,
            String rmScId,
            UUID scId,
            String rmItemId,
            String scNumber,
            String detailJson,
            String fingerprint,
            Instant createdAt) {
    }

    Map<String, RmScRegistryEntry> findRegistryByRmScIds(Collection<String> rmScIds);

    void upsertRegistryBatch(List<RmScRegistryUpsert> entries);

    int insertAttentionBatchIgnoreConflicts(List<RmIntakeAttentionInsert> items);

    int autoResolveOpenAttentionForRmSc(
            String rmScId,
            UUID scId,
            UUID resolvedBy,
            Instant resolvedAt,
            String resolutionNote);
}
