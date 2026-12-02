package com.velan.production.order.internal.application;

import com.velan.production.order.api.DynamicValuesScopeType;
import com.velan.production.order.internal.domain.PurchaseOrderStatus;
import com.velan.production.order.internal.domain.ScStatus;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ImportBatchRepository {

    record PurchaseOrderScopeRow(UUID id, String poNumber, PurchaseOrderStatus status) {
    }

    record SizeCardScopeRow(UUID id, String scNumber, UUID poId, ScStatus status) {
    }

    record ScopedProductRow(
            UUID scId,
            String scNumber,
            ScStatus scStatus,
            UUID scProductId,
            UUID productId,
            String productName,
            boolean isExtension,
            int quantity) {
    }

    record FrozenOperationStepRow(
            UUID scProductId,
            UUID snapshotStepId,
            int stepOrder,
            UUID operationId,
            String operationCode,
            String operationName,
            boolean operationActive) {
    }

    record MasterOperationRow(UUID id, String code, String name, boolean active) {
    }

    record MasterParameterRow(
            UUID id,
            String code,
            String name,
            String kind,
            String dataType,
            boolean active) {
    }

    record OperationParamLinkRow(
            UUID operationId,
            UUID parameterId,
            String parameterCode,
            String parameterName,
            String kind,
            String dataType,
            boolean parameterActive) {
    }

    record PreviewBatchInsert(
            UUID id,
            String source,
            DynamicValuesScopeType scopeType,
            UUID scopeId,
            String fileName,
            String fileSha256,
            int fileSizeBytes,
            int totalRows,
            int totalProducts,
            int succeededProducts,
            int failedProducts,
            String parsedPayloadJson,
            String summaryJson,
            String rowResultsJson,
            Instant previewExpiresAt,
            UUID createdBy,
            Instant createdAt) {
    }

    Optional<PurchaseOrderScopeRow> findPurchaseOrderScope(UUID poId);

    Optional<SizeCardScopeRow> findSizeCardScope(UUID scId);

    List<ScopedProductRow> findScopedProductsBySizeCard(UUID scId);

    List<ScopedProductRow> findScopedProductsByPurchaseOrder(UUID poId);

    List<FrozenOperationStepRow> findFrozenOperationStepsForProducts(Collection<UUID> scProductIds);

    List<MasterOperationRow> findOperationsByCodesLower(Collection<String> codesLower);

    List<MasterParameterRow> findAllParameters();

    List<OperationParamLinkRow> findOperationParametersForOperations(Collection<UUID> operationIds);

    void insertPreviewBatch(PreviewBatchInsert batch);

    int deleteExpiredPreviewBatches(Instant cutoff);
}
