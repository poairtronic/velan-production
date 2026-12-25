package com.velan.production.order.internal.application;

import com.velan.production.order.api.domain.DynamicValuesScopeType;
import com.velan.production.order.api.domain.ImportBatchStatus;
import com.velan.production.order.internal.domain.PurchaseOrderStatus;
import com.velan.production.order.internal.domain.ScStatus;
import com.velan.production.shared.persistence.PageQuery;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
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

    record LockedImportBatchRow(
            UUID id,
            DynamicValuesScopeType scopeType,
            UUID scopeId,
            String status,
            int totalRows,
            int totalProducts,
            int succeededProducts,
            int failedProducts,
            String parsedPayloadJson,
            String summaryJson,
            String rowResultsJson,
            Instant previewExpiresAt,
            UUID createdBy,
            Instant committedAt) {
    }

    record LockedScProductDetailRow(
            UUID scProductId,
            UUID scId,
            String scNumber,
            ScStatus scStatus,
            UUID productId,
            String productName,
            int quantity) {
    }

    record ScProductStepParamRow(
            UUID id,
            UUID scId,
            UUID scProductId,
            UUID snapshotStepId,
            UUID sourceParameterId,
            String code,
            String name,
            String kind,
            String dataType) {
    }

    record OperationParamSnapshotSource(
            UUID operationId,
            UUID sourceParameterId,
            String code,
            String name,
            String kind,
            String dataType,
            String unit,
            String optionsJson,
            BigDecimal expectedNumeric,
            Boolean expectedBool,
            String expectedOptionCode,
            String expectedOptionLabel,
            int paramOrder,
            boolean isOptional) {

        public OperationParamSnapshotSource(
                UUID operationId,
                UUID sourceParameterId,
                String code,
                String name,
                String kind,
                String dataType,
                String unit,
                String optionsJson,
                BigDecimal expectedNumeric,
                Boolean expectedBool,
                String expectedOptionCode,
                String expectedOptionLabel,
                int paramOrder) {
            this(operationId, sourceParameterId, code, name, kind, dataType, unit, optionsJson,
                    expectedNumeric, expectedBool, expectedOptionCode, expectedOptionLabel, paramOrder, false);
        }
    }

    record StepParameterInsert(
            UUID id,
            UUID scId,
            UUID scProductId,
            UUID snapshotStepId,
            UUID sourceParameterId,
            String code,
            String name,
            String kind,
            String dataType,
            String unit,
            String optionsJson,
            BigDecimal expectedNumeric,
            Boolean expectedBool,
            String expectedOptionCode,
            String expectedOptionLabel,
            int paramOrder,
            boolean isOptional) {

        public StepParameterInsert(
                UUID id,
                UUID scId,
                UUID scProductId,
                UUID snapshotStepId,
                UUID sourceParameterId,
                String code,
                String name,
                String kind,
                String dataType,
                String unit,
                String optionsJson,
                BigDecimal expectedNumeric,
                Boolean expectedBool,
                String expectedOptionCode,
                String expectedOptionLabel,
                int paramOrder) {
            this(id, scId, scProductId, snapshotStepId, sourceParameterId, code, name, kind, dataType, unit,
                    optionsJson, expectedNumeric, expectedBool, expectedOptionCode, expectedOptionLabel,
                    paramOrder, false);
        }
    }

    record DynamicValueUpsert(
            UUID id,
            UUID scId,
            UUID scProductId,
            UUID snapshotStepId,
            UUID stepParameterId,
            BigDecimal minValue,
            BigDecimal maxValue,
            BigDecimal targetValue,
            UUID updatedBy,
            Instant updatedAt) {
    }

    record ProductDynamicCoverageRow(
            UUID scProductId,
            int totalDynamicNumericParams,
            int populatedDynamicValues) {
    }

    record ImportRecordInsert(
            UUID id,
            UUID scId,
            String source,
            UUID importedBy,
            Instant importedAt,
            UUID importBatchId) {
    }

    record ImportBatchHistoryFilter(
            ImportBatchStatus status,
            DynamicValuesScopeType scopeType,
            UUID scopeId,
            UUID createdBy,
            String q,
            Instant from,
            Instant to) {
    }

    record ImportBatchSummaryRow(
            UUID id,
            String source,
            DynamicValuesScopeType scopeType,
            UUID scopeId,
            String scopeLabel,
            String fileName,
            String fileSha256,
            int fileSizeBytes,
            String status,
            int totalRows,
            int totalProducts,
            int succeededProducts,
            int failedProducts,
            Instant previewExpiresAt,
            UUID createdBy,
            String createdByEmployeeId,
            String createdByName,
            Instant createdAt,
            UUID committedBy,
            String committedByEmployeeId,
            String committedByName,
            Instant committedAt) {
    }

    record ImportBatchDetailRow(
            ImportBatchSummaryRow header,
            String summaryJson,
            String rowResultsJson) {
    }

    record LinkedImportRecordRow(
            UUID id,
            UUID scId,
            String scNumber,
            String source,
            Instant importedAt) {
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

    Optional<LockedImportBatchRow> lockImportBatchForUpdate(UUID importBatchId);

    List<LockedScProductDetailRow> lockScProductsOrdered(Collection<UUID> scProductIds);

    void lockScHeadersOrdered(Collection<UUID> scIds);

    Set<UUID> findScProductIdsWithPiecesOrStartedOperations(Collection<UUID> scProductIds);

    default Map<UUID, String> findProductionLockReasons(Collection<UUID> scProductIds) {
        Map<UUID, String> reasons = new HashMap<>();
        for (UUID id : findScProductIdsWithPiecesOrStartedOperations(scProductIds)) {
            reasons.put(id, "pieces or operations started");
        }
        return reasons;
    }

    List<ScProductStepParamRow> findStepParametersForSteps(Collection<UUID> snapshotStepIds);

    Set<UUID> findStepParameterIdsWithOperatorValues(Collection<UUID> stepParameterIds);

    void deleteScOnlyDynamicValuesAndParameters(Collection<UUID> stepParameterIds);

    List<OperationParamSnapshotSource> findOperationParamSnapshotSources(Collection<UUID> operationIds);

    void batchInsertStepParameters(List<StepParameterInsert> inserts);

    void batchUpsertDynamicValues(List<DynamicValueUpsert> upserts);

    List<ProductDynamicCoverageRow> findProductDynamicCoverage(Collection<UUID> scProductIds);

    int batchCompleteDesignNodes(Collection<UUID> scProductIds, UUID actorId, Instant now);

    int batchBumpScProductVersions(Collection<UUID> scProductIds, Instant now);

    void batchInsertImportRecords(List<ImportRecordInsert> records);

    void markImportBatchCommitted(
            UUID importBatchId,
            int succeededProducts,
            int failedProducts,
            String summaryJson,
            String rowResultsJson,
            UUID committedBy,
            Instant committedAt);

    PageQuery.PageResult<ImportBatchSummaryRow> listImportBatches(
            PageQuery pageQuery,
            ImportBatchHistoryFilter filter);

    Optional<ImportBatchDetailRow> findImportBatchDetail(UUID importBatchId);

    List<LinkedImportRecordRow> findImportRecordsByBatchId(UUID importBatchId);
}
