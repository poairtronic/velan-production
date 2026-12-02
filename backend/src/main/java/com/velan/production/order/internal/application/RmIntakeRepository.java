package com.velan.production.order.internal.application;

import com.velan.production.order.internal.domain.IntakeSource;
import com.velan.production.order.internal.domain.RmAttentionReasonCode;
import com.velan.production.order.internal.domain.RmAttentionSeverity;
import com.velan.production.order.internal.domain.RmAttentionStatus;
import com.velan.production.order.internal.domain.ScStatus;
import com.velan.production.shared.persistence.PageQuery;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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

    record AttentionFilter(
            RmAttentionStatus status,
            RmAttentionSeverity severity,
            RmAttentionReasonCode reasonCode,
            String rmScId,
            String scNumber,
            Instant createdFrom,
            Instant createdTo) {
    }

    record AttentionListRow(
            UUID id,
            RmAttentionReasonCode reasonCode,
            RmAttentionSeverity severity,
            String rmScId,
            UUID scId,
            String rmItemId,
            String scNumber,
            RmAttentionStatus status,
            Instant createdAt,
            UUID resolvedBy,
            String resolvedByEmployeeId,
            String resolvedByName,
            Instant resolvedAt,
            String resolutionNote,
            UUID registryImportedScId) {
    }

    record AttentionDetailRow(
            AttentionListRow summary,
            String detailJson,
            String fingerprint,
            UUID linkedScId,
            String linkedScNumber,
            ScStatus linkedScStatus,
            IntakeSource linkedScSource,
            UUID linkedPoId,
            String linkedPoNumber,
            String regRmScId,
            String regScNumber,
            String regPoNumber,
            String regRmStatus,
            Long regRmVersion,
            Instant regRmUpdatedAt,
            boolean regIsBaseline,
            UUID regImportedScId,
            Instant regLastSeenAt) {
    }

    record AttentionSummaryCountRow(
            RmAttentionSeverity severity,
            RmAttentionReasonCode reasonCode,
            long count) {
    }

    record AttentionActionState(
            UUID id,
            RmAttentionReasonCode reasonCode,
            RmAttentionStatus status,
            String rmScId,
            UUID scId,
            UUID registryImportedScId) {
    }

    record ActiveImportedRegistryRow(
            String rmScId,
            String scNumber,
            UUID importedScId,
            Instant lastSeenAt) {
    }

    record AvailableFilter(
            String q,
            String rmStatus,
            Boolean isBaseline) {
    }

    record AvailableScRow(
            String rmScId,
            String scNumber,
            String poNumber,
            String rmStatus,
            Long rmVersion,
            Instant rmUpdatedAt,
            Instant firstSeenAt,
            Instant lastSeenAt,
            boolean isBaseline,
            long openAttentionCount) {
    }

    record IntakeStatusCounts(
            long availableCount,
            long baselineAvailableCount,
            long importedCount,
            long openAttentionCount) {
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

    PageQuery.PageResult<AttentionListRow> listAttention(PageQuery pageQuery, AttentionFilter filter);

    Optional<AttentionDetailRow> findAttentionDetail(UUID id);

    List<AttentionSummaryCountRow> findOpenAttentionSummaryRows();

    Optional<AttentionActionState> findAttentionActionState(UUID id);

    int transitionAttentionStatus(
            UUID id,
            RmAttentionStatus expectedStatus,
            RmAttentionStatus targetStatus,
            UUID resolvedBy,
            Instant resolvedAt,
            String resolutionNote);

    int refreshRegistryLastSeenBatch(Collection<String> rmScIds, Instant seenAt);

    List<ActiveImportedRegistryRow> findActiveImportedRegistryEntries();

    Optional<RmScRegistryEntry> lockRegistryByRmScIdForUpdate(String rmScId);

    PageQuery.PageResult<AvailableScRow> listAvailableForImport(PageQuery pageQuery, AvailableFilter filter);

    IntakeStatusCounts getIntakeStatusCounts();
}
