package com.velan.production.order.internal.application;

import com.velan.production.order.api.PurchaseOrderDetailResponse;
import com.velan.production.order.api.PurchaseOrderSummaryResponse;
import com.velan.production.order.api.SizeCardDetailResponse;
import com.velan.production.order.api.SizeCardProductResponse;
import com.velan.production.order.api.SizeCardSummaryResponse;
import com.velan.production.order.internal.domain.IntakeSource;
import com.velan.production.order.internal.domain.PurchaseOrder;
import com.velan.production.order.internal.domain.PurchaseOrderStatus;
import com.velan.production.order.internal.domain.ScStatus;
import com.velan.production.order.internal.domain.SizeCardHeader;
import com.velan.production.order.internal.domain.SizeCardProduct;
import com.velan.production.shared.persistence.PageQuery;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface OrderRepository {

    record ProductRow(UUID id, String name, boolean active) {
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

    void insertSizeCard(SizeCardHeader sc);

    PageQuery.PageResult<SizeCardSummaryResponse> listSizeCards(
            PageQuery pageQuery, ScStatus status, UUID poId, IntakeSource source, String q);

    Optional<SizeCardDetailResponse> findSizeCardDetail(UUID scId);

    Optional<ProductRow> findProductByNormalizedName(String normalizedName);

    void insertProduct(UUID id, String name, Instant now);

    Optional<SizeCardProduct> findSizeCardProduct(UUID scId, UUID scProductId);

    Optional<SizeCardProductResponse> findSizeCardProductResponse(UUID scId, UUID scProductId);

    boolean existsProductOnSizeCard(UUID scId, UUID productId, UUID excludeScProductId);

    void insertSizeCardProduct(SizeCardProduct item);

    int updateSizeCardProduct(UUID scId, UUID scProductId, UUID productId, int quantity, long expectedVersion, Instant now);

    int deleteSizeCardProductWithTemplateSnapshot(UUID scId, UUID scProductId, long expectedVersion);
}
