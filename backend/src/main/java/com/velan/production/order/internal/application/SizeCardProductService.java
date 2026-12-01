package com.velan.production.order.internal.application;

import com.velan.production.order.api.AddSizeCardProductRequest;
import com.velan.production.order.api.ProductResolveResponse;
import com.velan.production.order.api.SizeCardProductResponse;
import com.velan.production.order.api.UpdateSizeCardProductRequest;
import com.velan.production.order.internal.domain.IntakeConstraints;
import com.velan.production.order.internal.domain.ProductNameNormalizer;
import com.velan.production.order.internal.domain.ScStatus;
import com.velan.production.order.internal.domain.SizeCardHeader;
import com.velan.production.order.internal.domain.SizeCardProduct;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditDiff;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ErrorCode;
import com.velan.production.shared.error.MasterDataErrors;
import com.velan.production.shared.error.ValidationException;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SizeCardProductService {

    private final OrderRepository repository;
    private final OrderProductResolver productResolver;
    private final AuditService auditService;
    private final Clock clock;

    public SizeCardProductService(
            OrderRepository repository,
            OrderProductResolver productResolver,
            AuditService auditService,
            ObjectProvider<Clock> clockProvider) {
        this.repository = repository;
        this.productResolver = productResolver;
        this.auditService = auditService;
        this.clock = clockProvider.getIfAvailable(Clock::systemUTC);
    }

    @Transactional
    public SizeCardProductResponse addProduct(UUID scId, AddSizeCardProductRequest request) {
        // Unified lock order: sc_products (ascending id) -> sc_headers
        repository.findScProductsOrdered(scId, true);
        SizeCardHeader sc = lockAndRequireEditable(scId);

        long currentCount = repository.countProductsByScId(scId);
        if (currentCount >= IntakeConstraints.MAX_PRODUCTS_PER_SIZE_CARD) {
            throw MasterDataErrors.businessRule(
                    "Size Card has reached the maximum of "
                            + IntakeConstraints.MAX_PRODUCTS_PER_SIZE_CARD + " products");
        }

        Instant now = Instant.now(clock);
        UUID productId = productResolver.resolveSingle(
                request.productName(),
                Boolean.TRUE.equals(request.confirmCreateNew()),
                sc.id(),
                now);

        if (repository.existsProductOnSizeCard(scId, productId, null)) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Product is already on this Size Card: " + request.productName().trim());
        }

        SizeCardProduct item = new SizeCardProduct(
                UUID.randomUUID(),
                scId,
                productId,
                request.quantity(),
                0L,
                now,
                now);
        try {
            repository.insertSizeCardProduct(item);
        } catch (DuplicateKeyException ex) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Product is already on this Size Card: " + request.productName().trim());
        }

        AuditDiff.DiffResult diff = AuditDiff.of(
                null,
                Map.of("productId", productId.toString(), "quantity", item.quantity()));
        auditService.record(AuditEvent.of(
                AuditAction.CREATE,
                "size_card_product",
                item.id().toString(),
                scId,
                diff.oldValue(),
                diff.newValue(),
                null));

        return repository.findSizeCardProductResponse(scId, item.id())
                .orElseThrow(() -> MasterDataErrors.notFound("SizeCardProduct", item.id()));
    }

    @Transactional
    public SizeCardProductResponse updateProduct(UUID scId, UUID scProductId, UpdateSizeCardProductRequest request) {
        // Unified lock order: sc_products -> sc_headers
        repository.lockScProductForUpdate(scId, scProductId)
                .orElseThrow(() -> MasterDataErrors.notFound("SizeCardProduct", scProductId));
        lockAndRequireEditable(scId);

        SizeCardProduct existing = repository.findSizeCardProduct(scId, scProductId)
                .orElseThrow(() -> MasterDataErrors.notFound("SizeCardProduct", scProductId));
        if (existing.version() != request.version()) {
            throw MasterDataErrors.staleVersion("SizeCardProduct", scProductId);
        }

        Instant now = Instant.now(clock);
        UUID newProductId = productResolver.resolveSingle(
                request.productName(),
                Boolean.TRUE.equals(request.confirmCreateNew()),
                scId,
                now);

        if (repository.existsProductOnSizeCard(scId, newProductId, scProductId)) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Product is already on this Size Card: " + request.productName().trim());
        }

        int updated;
        try {
            updated = repository.updateSizeCardProduct(
                    scId, scProductId, newProductId, request.quantity(), request.version(), now);
        } catch (DuplicateKeyException ex) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Product is already on this Size Card: " + request.productName().trim());
        }
        if (updated == 0) {
            throw MasterDataErrors.staleVersion("SizeCardProduct", scProductId);
        }

        AuditDiff.DiffResult diff = AuditDiff.of(
                Map.of("productId", existing.productId().toString(), "quantity", existing.quantity()),
                Map.of("productId", newProductId.toString(), "quantity", request.quantity()));
        if (!diff.newValue().isEmpty()) {
            auditService.record(AuditEvent.of(
                    AuditAction.UPDATE,
                    "size_card_product",
                    scProductId.toString(),
                    scId,
                    diff.oldValue(),
                    diff.newValue(),
                    null));
        }

        return repository.findSizeCardProductResponse(scId, scProductId)
                .orElseThrow(() -> MasterDataErrors.notFound("SizeCardProduct", scProductId));
    }

    @Transactional
    public void deleteProduct(UUID scId, UUID scProductId, long version) {
        // Unified lock order: sc_products -> sc_headers
        repository.lockScProductForUpdate(scId, scProductId)
                .orElseThrow(() -> MasterDataErrors.notFound("SizeCardProduct", scProductId));
        lockAndRequireEditable(scId);

        SizeCardProduct existing = repository.findSizeCardProduct(scId, scProductId)
                .orElseThrow(() -> MasterDataErrors.notFound("SizeCardProduct", scProductId));
        if (existing.version() != version) {
            throw MasterDataErrors.staleVersion("SizeCardProduct", scProductId);
        }

        int deleted = repository.deleteSizeCardProductWithTemplateSnapshot(scId, scProductId, version);
        if (deleted == 0) {
            throw MasterDataErrors.staleVersion("SizeCardProduct", scProductId);
        }

        AuditDiff.DiffResult diff = AuditDiff.of(
                Map.of("productId", existing.productId().toString(), "quantity", existing.quantity()),
                null);
        auditService.record(AuditEvent.of(
                AuditAction.DELETE,
                "size_card_product",
                scProductId.toString(),
                scId,
                diff.oldValue(),
                diff.newValue(),
                null));
    }

    @Transactional(readOnly = true)
    public ProductResolveResponse resolveProduct(String rawName) {
        if (rawName == null || rawName.isBlank()) {
            throw new ValidationException("Query parameter 'name' is required");
        }
        String norm = ProductNameNormalizer.normalize(rawName);
        Optional<OrderRepository.ProductRow> match = repository.findProductByNormalizedName(norm);
        return match.map(row -> new ProductResolveResponse(true, row.id(), row.name(), row.active(), norm))
                .orElseGet(() -> new ProductResolveResponse(false, null, null, false, norm));
    }

    private SizeCardHeader lockAndRequireEditable(UUID scId) {
        SizeCardHeader sc = repository.lockSizeCardForUpdate(scId)
                .orElseThrow(() -> MasterDataErrors.notFound("SizeCard", scId));
        if (sc.status() == ScStatus.CANCELLED || sc.status() == ScStatus.ARCHIVED) {
            throw MasterDataErrors.businessRule(
                    "Size Card in status " + sc.status() + " is read-only");
        }
        if (sc.status() == ScStatus.ACTIVE && repository.hasPiecesForSizeCard(scId)) {
            throw MasterDataErrors.businessRule(
                    "Size Card cannot be edited once pieces exist");
        }
        return sc;
    }
}
