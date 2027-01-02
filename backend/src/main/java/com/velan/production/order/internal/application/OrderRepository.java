package com.velan.production.order.internal.application;

import com.velan.production.order.api.PieceDetailResponse;
import com.velan.production.order.api.ProductSnapshotStepResponse;
import com.velan.production.order.api.PurchaseOrderDetailResponse;
import com.velan.production.order.api.PurchaseOrderSummaryResponse;
import com.velan.production.order.api.SizeCardDetailResponse;
import com.velan.production.order.api.SizeCardProductResponse;
import com.velan.production.order.api.SizeCardSummaryResponse;
import com.velan.production.order.internal.domain.IntakeSource;
import com.velan.production.order.internal.domain.PieceGenerationPlanner;
import com.velan.production.order.internal.domain.PurchaseOrder;
import com.velan.production.order.internal.domain.PurchaseOrderStatus;
import com.velan.production.order.internal.domain.RmRevisionSource;
import com.velan.production.order.internal.domain.RmRevisionStatus;
import com.velan.production.order.internal.domain.ScStatus;
import com.velan.production.order.internal.domain.SetHalf;
import com.velan.production.order.internal.domain.SizeCardHeader;
import com.velan.production.order.internal.domain.SizeCardProduct;
import com.velan.production.shared.persistence.PageQuery;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public interface OrderRepository {

        record ProductRow(UUID id, String name, boolean active) {
        }

        record ProductExtensionRow(UUID id, String name, boolean active, boolean isExtension, Instant updatedAt) {
        }

        record DeletedDynamicValueAuditRow(
                        String operationCode,
                        String parameterCode,
                        String parameterName,
                        BigDecimal minValue,
                        BigDecimal maxValue,
                        BigDecimal targetValue) {
        }

        record LockedScProduct(
                        UUID scProductId,
                        UUID scId,
                        ScStatus scStatus,
                        UUID productId,
                        String productName,
                        long version,
                        boolean designConfirmed) {
                public LockedScProduct(
                                UUID scProductId,
                                UUID scId,
                                ScStatus scStatus,
                                UUID productId,
                                String productName,
                                long version) {
                        this(scProductId, scId, scStatus, productId, productName, version, false);
                }
        }

        record SnapshotStepInsert(
                        UUID id,
                        int stepOrder,
                        String nodeType,
                        UUID operationId,
                        UUID sourceTemplateId,
                        UUID sourceTemplateStepId) {
        }

        record ScProductLockItem(
                        UUID scProductId,
                        UUID productId,
                        String productName,
                        boolean designConfirmed,
                        boolean materialIssued) {
                public ScProductLockItem(UUID scProductId, UUID productId, String productName) {
                        this(scProductId, productId, productName, false, false);
                }
        }

        record FrozenStepReadinessRow(
                        UUID scProductId,
                        String nodeType,
                        UUID sourceTemplateId,
                        UUID operationId,
                        String operationCode,
                        Boolean operationActive) {
        }

        record RmSizeCardProductInsert(
                        SizeCardProduct product,
                        String rmItemId,
                        SetHalf setHalf) {
        }

        record RmScProductRow(
                        UUID id,
                        UUID scId,
                        UUID productId,
                        String productName,
                        int quantity,
                        String rmItemId,
                        SetHalf setHalf,
                        long version) {
        }

        record RmRevisionScHeader(
                        UUID id,
                        String scNumber,
                        UUID poId,
                        String poNumber,
                        ScStatus status,
                        String rmScRef,
                        String rmContentHash,
                        Integer rmRevisionNo,
                        String rmStatus) {
        }

        record RelinkUpdate(UUID scProductId, String newRmItemId) {
        }

        record QuantityUpdate(UUID scProductId, int newQuantity) {
        }

        record RmRevisionInsert(
                        UUID id,
                        UUID scId,
                        int revisionNo,
                        String summary,
                        UUID createdBy,
                        Instant createdAt,
                        Long rmVersion,
                        RmRevisionSource source,
                        RmRevisionStatus status,
                        String diffJson,
                        UUID appliedBy,
                        Instant appliedAt) {
        }

        record RmRevisionRow(
                        UUID id,
                        UUID scId,
                        int revisionNo,
                        String summary,
                        Long rmVersion,
                        RmRevisionSource source,
                        RmRevisionStatus status,
                        String diffJson,
                        UUID createdBy,
                        String createdByEmployeeId,
                        String createdByName,
                        Instant createdAt,
                        UUID appliedBy,
                        String appliedByEmployeeId,
                        String appliedByName,
                        Instant appliedAt) {
        }

        boolean existsPurchaseOrderByNumberNormalized(String poNumber);

        Optional<PurchaseOrder> findPurchaseOrderById(UUID poId);

        Optional<PurchaseOrder> lockPurchaseOrderForUpdate(UUID poId);

        long countNonCancelledSizeCardsByPoId(UUID poId);

        void insertPurchaseOrder(PurchaseOrder po);

        PageQuery.PageResult<PurchaseOrderSummaryResponse> listPurchaseOrders(
                        PageQuery pageQuery, PurchaseOrderStatus status, String q);

        Optional<PurchaseOrderDetailResponse> findPurchaseOrderDetail(UUID poId);

        boolean existsSizeCardByNumberNormalized(String scNumber);

        Optional<SizeCardHeader> findSizeCardById(UUID scId);

        Optional<SizeCardHeader> lockSizeCardForUpdate(UUID scId);

        long countProductsByScId(UUID scId);

        boolean hasPiecesForSizeCard(UUID scId);

    boolean hasPiecesForProduct(UUID scProductId);

        void insertSizeCard(SizeCardHeader sc);

        PageQuery.PageResult<SizeCardSummaryResponse> listSizeCards(
                        PageQuery pageQuery, ScStatus status, UUID poId, IntakeSource source, String q);

        Optional<SizeCardDetailResponse> findSizeCardDetail(UUID scId);

        Optional<ProductRow> findProductByNormalizedName(String normalizedName);

        void insertProduct(UUID id, String name, Instant now);

        Optional<ProductExtensionRow> lockProductByIdForUpdate(UUID productId);

        boolean existsDynamicValuesForProduct(UUID productId);

        boolean existsPiecesForProduct(UUID productId);

        List<DeletedDynamicValueAuditRow> findDynamicValuesForProductAudit(UUID scId, UUID scProductId);

        Optional<SizeCardProduct> findSizeCardProduct(UUID scId, UUID scProductId);

        Optional<SizeCardProductResponse> findSizeCardProductResponse(UUID scId, UUID scProductId);

        boolean existsProductOnSizeCard(UUID scId, UUID productId, UUID excludeScProductId);

        void insertSizeCardProduct(SizeCardProduct item);

        int updateSizeCardProduct(UUID scId, UUID scProductId, UUID productId, int quantity, long expectedVersion,
                        Instant now);

        void clearProductTemplateSnapshot(UUID scId, UUID scProductId);

        int deleteSizeCardProductWithTemplateSnapshot(UUID scId, UUID scProductId, long expectedVersion);

        Optional<LockedScProduct> lockScProductForUpdate(UUID scId, UUID scProductId);

        boolean hasStartedOperationOnProduct(UUID scProductId);

        Optional<UUID> findSelectedTemplateIdForProduct(UUID scProductId);

        void replaceProductTemplateSteps(
                        UUID scId,
                        UUID scProductId,
                        List<SnapshotStepInsert> steps,
                        UUID actorId,
                        Instant now);

        int bumpScProductVersion(UUID scId, UUID scProductId, long expectedVersion, Instant now);

        List<ProductSnapshotStepResponse> findProductSnapshotSteps(UUID scProductId);

        List<ScProductLockItem> findScProductsOrdered(UUID scId, boolean forUpdate);

        List<FrozenStepReadinessRow> findFrozenStepsForStartReadiness(UUID scId);

        int markSizeCardActive(UUID scId, long expectedVersion, Instant now);

        int cancelSizeCard(UUID scId, String reason, UUID actorId, Instant now, long expectedVersion);

        int cancelPurchaseOrder(UUID poId, String reason, UUID actorId, Instant now, long expectedVersion);

        // --- RM intake methods (keep manual intake SQL untouched per Q10) ---

        Optional<PurchaseOrder> findPurchaseOrderByNumberNormalized(String poNumber);

        Optional<PurchaseOrder> lockPurchaseOrderByNumberForUpdate(String poNumber);

        boolean insertPurchaseOrderIgnoreConflict(PurchaseOrder po);

        int backfillPurchaseOrderRmRef(UUID poId, String rmPoRef, Instant now);

        Map<String, UUID> findSizeCardIdsByRmScRefs(Collection<String> rmScRefs);

        Optional<UUID> findSizeCardIdByRmScRef(String rmScRef);

        void insertRmSizeCard(SizeCardHeader sc, String rmContentHash, Integer rmRevisionNo, String rmStatus);

        List<ProductExtensionRow> lockProductsByNormalizedNamesForUpdate(Collection<String> normalizedNames);

        Optional<ProductExtensionRow> findProductWithExtensionByNormalizedName(String normalizedName);

        Set<UUID> findProductIdsWithDynamicValues(Collection<UUID> productIds);

        void insertProductWithExtension(UUID id, String name, boolean isExtension, Instant now);

        void insertRmSizeCardProductsBatch(List<RmSizeCardProductInsert> items);

        Optional<RmScProductRow> findRmScProduct(UUID scId, UUID scProductId);

        // --- Phase 18.5 RM revision & history methods ---

        Optional<RmRevisionScHeader> findRmRevisionScHeader(UUID scId);

        List<RmRevisionPlanner.StoredScProductRow> findStoredScProductsForRevision(UUID scId);

        boolean hasStartedOperationsOnSizeCard(UUID scId);

        int updateRmSizeCardHeaderMetadata(
                        UUID scId, String rmContentHash, Integer rmRevisionNo, String rmStatus, Instant now);

        void updateScProductsRmItemIdBatch(UUID scId, List<RelinkUpdate> updates, Instant now);

        void updateScProductsQuantityBatch(UUID scId, List<QuantityUpdate> updates, Instant now);

        void deleteScProductsByIdsBatch(UUID scId, List<UUID> scProductIds);

        int nextRevisionNumber(UUID scId);

        int supersedeProposedRevisions(UUID scId, UUID actorId, Instant now);

        void insertRmRevision(RmRevisionInsert revision);

        PageQuery.PageResult<RmRevisionRow> listRmRevisions(UUID scId, PageQuery pageQuery);

        Optional<RmRevisionRow> findRmRevisionDetail(UUID scId, UUID revisionId);

        Optional<RmRevisionStatus> findRmRevisionStatus(UUID scId, UUID revisionId);

        int transitionProposedRevision(
                        UUID scId,
                        UUID revisionId,
                        RmRevisionStatus targetStatus,
                        UUID actorId,
                        Instant now,
                        String note);

        // --- Phase 19.3 piece generation methods ---

        record GenerationProductRow(UUID scProductId, String productName, int quantity) {
        }

        record GenerationStepRow(UUID snapshotStepId, UUID scProductId, int stepOrder, String nodeType) {
        }

        List<GenerationProductRow> findProductsForGeneration(UUID scId);

        List<GenerationStepRow> findFrozenStepsForGeneration(UUID scId);

        void insertPiecesBatch(List<PieceGenerationPlanner.PieceInsert> pieces);

        void insertPieceOperationsBatch(List<PieceGenerationPlanner.PieceOperationInsert> operations);

        void cascadeCancelPiecesAndOperations(UUID scId, UUID actorId, Instant now, String reason);

        // --- Phase 19.5 piece read methods ---

        record PieceListCheck(boolean productExists, long totalElements) {
        }

        record PieceListRow(
                        UUID pieceId,
                        int serialNo,
                        String serialNumber,
                        String status,
                        boolean isReplacement) {
        }

        record PieceOperationSummaryRow(
                        UUID pieceId,
                        int stepOrder,
                        String operationCode,
                        String operationName,
                        String status) {
        }

        record PieceHeaderRow(
                        UUID pieceId,
                        int serialNo,
                        String serialNumber,
                        String status,
                        boolean isReplacement,
                        long version,
                        UUID scId,
                        String scNumber,
                        UUID scProductId,
                        String productName,
                        Instant createdAt,
                        Instant updatedAt) {
        }

        record SummaryProductRow(UUID scProductId, String productName, int quantity) {
        }

        record GroupedStatusCountRow(UUID scProductId, String status, int count) {
        }

        PieceListCheck checkProductAndCountPieces(UUID scId, UUID scProductId, String status, Integer serialNo);

        List<PieceListRow> findProductPiecesPage(
                        UUID scId, UUID scProductId, String status, Integer serialNo, int limit, int offset);

        List<PieceOperationSummaryRow> findPieceOperationsForPieceIds(Collection<UUID> pieceIds);

        Optional<PieceHeaderRow> findPieceHeader(UUID pieceId);

        List<PieceDetailResponse.PieceOperationDetail> findPieceOperationsDetail(UUID pieceId);

        Optional<List<SummaryProductRow>> findSummaryProductsForSizeCard(UUID scId);

        List<GroupedStatusCountRow> countPiecesByProductAndStatus(UUID scId);

        List<GroupedStatusCountRow> countOperationsByProductAndStatus(UUID scId);

        // Phase 21.2 Tolerance Read API
        record ToleranceProductHeaderRow(
                        UUID scProductId,
                        String productName,
                        int quantity,
                        String designStatus) {
        }

        record ToleranceStepRow(
                        UUID snapshotStepId,
                        int stepOrder,
                        String nodeType,
                        String operationCode,
                        String operationName) {
        }

        record ToleranceParameterRow(
                        UUID parameterId,
                        UUID snapshotStepId,
                        String code,
                        String name,
                        String kind,
                        String dataType,
                        String unit,
                        int paramOrder,
                        String optionsJson,
                        BigDecimal expectedNumeric,
                        Boolean expectedBool,
                        String expectedOptionCode,
                        String expectedOptionLabel,
                        BigDecimal minValue,
                        BigDecimal targetValue,
                        BigDecimal maxValue,
                        boolean hasDynamicValue,
                        boolean isOptional) {

                public ToleranceParameterRow(
                                UUID parameterId,
                                UUID snapshotStepId,
                                String code,
                                String name,
                                String kind,
                                String dataType,
                                String unit,
                                int paramOrder,
                                String optionsJson,
                                BigDecimal expectedNumeric,
                                Boolean expectedBool,
                                String expectedOptionCode,
                                String expectedOptionLabel,
                                BigDecimal minValue,
                                BigDecimal targetValue,
                                BigDecimal maxValue,
                                boolean hasDynamicValue) {
                        this(parameterId, snapshotStepId, code, name, kind, dataType, unit, paramOrder, optionsJson,
                                        expectedNumeric, expectedBool, expectedOptionCode, expectedOptionLabel,
                                        minValue, targetValue, maxValue, hasDynamicValue, false);
                }
        }

        record PieceOperationToleranceHeaderRow(
                        UUID pieceOperationId,
                        UUID pieceId,
                        String serialNumber,
                        UUID scProductId,
                        UUID snapshotStepId,
                        int stepOrder,
                        String operationCode,
                        String operationName) {
        }

        Optional<ToleranceProductHeaderRow> findToleranceProductHeader(UUID scId, UUID scProductId);

        List<ToleranceStepRow> findToleranceStepsForProduct(UUID scId, UUID scProductId);

        List<ToleranceParameterRow> findToleranceParametersForProduct(UUID scId, UUID scProductId);

        Optional<PieceOperationToleranceHeaderRow> findPieceOperationToleranceHeader(UUID pieceOperationId);

        List<ToleranceParameterRow> findToleranceParametersForStep(UUID snapshotStepId);

        void confirmScProductDesign(UUID scId, UUID scProductId, Instant now);

        default void clearScProductDesignConfirmed(UUID scId, UUID scProductId, Instant now) {
        }
}
