package com.velan.production.order.internal.application;

import com.velan.production.order.api.AddSizeCardProductRequest;
import com.velan.production.order.api.ProductExtensionResponse;
import com.velan.production.order.api.ProductResolveResponse;
import com.velan.production.order.api.SizeCardProductResponse;
import com.velan.production.order.api.UpdateProductExtensionRequest;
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
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SizeCardProductService {

    private final OrderRepository repository;
    private final OrderProductResolver productResolver;
    private final SetProductSplitter setProductSplitter;
    private final AuditService auditService;
    private final Clock clock;

    @Autowired
    public SizeCardProductService(
            OrderRepository repository,
            OrderProductResolver productResolver,
            SetProductSplitter setProductSplitter,
            AuditService auditService,
            ObjectProvider<Clock> clockProvider) {
        this.repository = repository;
        this.productResolver = productResolver;
        this.setProductSplitter = setProductSplitter;
        this.auditService = auditService;
        this.clock = clockProvider.getIfAvailable(Clock::systemUTC);
    }

    public SizeCardProductService(
            OrderRepository repository,
            OrderProductResolver productResolver,
            AuditService auditService,
            ObjectProvider<Clock> clockProvider) {
        this(repository, productResolver, new SetProductSplitter(), auditService, clockProvider);
    }

    @Transactional
    public SizeCardProductResponse addProduct(UUID scId, AddSizeCardProductRequest request) {
        // Unified lock order: sc_products (ascending id) -> sc_headers
        repository.findScProductsOrdered(scId, true);
        SizeCardHeader sc = lockAndRequireEditable(scId);

        List<SetProductSplitter.SplitProduct> splitLines = setProductSplitter.splitSingle(
                request.productName(),
                request.quantity(),
                Boolean.TRUE.equals(request.set()));

        long currentCount = repository.countProductsByScId(scId);
        if (currentCount + splitLines.size() > IntakeConstraints.MAX_PRODUCTS_PER_SIZE_CARD) {
            throw MasterDataErrors.businessRule(
                    "Size Card has reached the maximum of "
                            + IntakeConstraints.MAX_PRODUCTS_PER_SIZE_CARD + " products");
        }

        Instant now = Instant.now(clock);
        List<String> derivedNames = splitLines.stream().map(line -> line.productName()).toList();
        List<UUID> productIds = productResolver.resolveAllForBatch(
                derivedNames,
                Boolean.TRUE.equals(request.confirmCreateNew()),
                sc.id(),
                now);

        for (int i = 0; i < splitLines.size(); i++) {
            if (repository.existsProductOnSizeCard(scId, productIds.get(i), null)) {
                throw new ConflictException(
                        ErrorCode.ERR_CONFLICT,
                        "Product is already on this Size Card: " + splitLines.get(i).productName());
            }
        }

        List<SizeCardProductResponse> created = new java.util.ArrayList<>(splitLines.size());
        for (int i = 0; i < splitLines.size(); i++) {
            SetProductSplitter.SplitProduct line = splitLines.get(i);
            UUID productId = productIds.get(i);
            SizeCardProduct item = new SizeCardProduct(
                    UUID.randomUUID(),
                    scId,
                    productId,
                    line.quantity(),
                    0L,
                    now,
                    now);
            try {
                repository.insertSizeCardProduct(item);
            } catch (DuplicateKeyException ex) {
                throw new ConflictException(
                        ErrorCode.ERR_CONFLICT,
                        "Product is already on this Size Card: " + line.productName());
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

            created.add(repository.findSizeCardProductResponse(scId, item.id())
                    .orElseThrow(() -> MasterDataErrors.notFound("SizeCardProduct", item.id())));
        }

        if (created.size() == 1) {
            return created.getFirst();
        }
        SizeCardProductResponse hm = created.get(0);
        SizeCardProductResponse lm = created.get(1);
        return new SizeCardProductResponse(
                hm.id(),
                hm.scId(),
                hm.productId(),
                hm.productName(),
                hm.quantity(),
                hm.version(),
                hm.selectedTemplate(),
                hm.createdAt(),
                hm.updatedAt(),
                lm);
    }

    @Transactional
    public SizeCardProductResponse updateProduct(UUID scId, UUID scProductId, UpdateSizeCardProductRequest request) {
        // Unified lock order: sc_products -> sc_headers
        OrderRepository.LockedScProduct lockedProduct = repository.lockScProductForUpdate(scId, scProductId)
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

        boolean productChanged = !newProductId.equals(existing.productId());
        Optional<UUID> oldTemplateId = Optional.empty();
        List<OrderRepository.DeletedDynamicValueAuditRow> dynamicValuesToDelete = List.of();
        if (productChanged) {
            dynamicValuesToDelete = DynamicValueWipeAuditSupport.requireConfirmationIfDynamicValuesExist(
                    repository,
                    scId,
                    scProductId,
                    request.confirmOverwriteDynamicValues(),
                    "Changing product");
            oldTemplateId = repository.findSelectedTemplateIdForProduct(scProductId);
            if (oldTemplateId.isPresent()
                    && dynamicValuesToDelete.isEmpty()
                    && !Boolean.TRUE.equals(request.confirmOverwriteDynamicValues())) {
                throw new ConflictException(
                        ErrorCode.ERR_CONFLICT,
                        "Changing product will clear the selected process template; "
                                + "pass confirmOverwriteDynamicValues=true to proceed");
            }
            if (oldTemplateId.isPresent() || !dynamicValuesToDelete.isEmpty()) {
                repository.clearProductTemplateSnapshot(scId, scProductId);
            }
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

        if (productChanged && oldTemplateId.isPresent()) {
            auditService.record(AuditEvent.of(
                    AuditAction.DELETE,
                    "size_card_product_template",
                    scProductId.toString(),
                    scId,
                    Map.of("productId", existing.productId().toString(), "templateId", oldTemplateId.get().toString()),
                    null,
                    "Product changed with confirmOverwriteDynamicValues=true"));
        }
        if (productChanged) {
            DynamicValueWipeAuditSupport.recordDeletedValuesAudit(
                    auditService,
                    scId,
                    scProductId,
                    existing.productId(),
                    lockedProduct.productName(),
                    dynamicValuesToDelete,
                    "Product changed with confirmOverwriteDynamicValues=true");
        }

        return repository.findSizeCardProductResponse(scId, scProductId)
                .orElseThrow(() -> MasterDataErrors.notFound("SizeCardProduct", scProductId));
    }

    @Transactional
    public void deleteProduct(UUID scId, UUID scProductId, long version) {
        deleteProduct(scId, scProductId, version, false);
    }

    @Transactional
    public void deleteProduct(
            UUID scId, UUID scProductId, long version, boolean confirmOverwriteDynamicValues) {
        // Unified lock order: sc_products -> sc_headers
        OrderRepository.LockedScProduct lockedProduct = repository.lockScProductForUpdate(scId, scProductId)
                .orElseThrow(() -> MasterDataErrors.notFound("SizeCardProduct", scProductId));
        lockAndRequireEditable(scId);

        SizeCardProduct existing = repository.findSizeCardProduct(scId, scProductId)
                .orElseThrow(() -> MasterDataErrors.notFound("SizeCardProduct", scProductId));
        if (existing.version() != version) {
            throw MasterDataErrors.staleVersion("SizeCardProduct", scProductId);
        }

        List<OrderRepository.DeletedDynamicValueAuditRow> dynamicValuesToDelete =
                DynamicValueWipeAuditSupport.requireConfirmationIfDynamicValuesExist(
                        repository,
                        scId,
                        scProductId,
                        confirmOverwriteDynamicValues,
                        "Deleting product");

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

        DynamicValueWipeAuditSupport.recordDeletedValuesAudit(
                auditService,
                scId,
                scProductId,
                lockedProduct.productId(),
                lockedProduct.productName(),
                dynamicValuesToDelete,
                "Product deleted with confirmOverwriteDynamicValues=true");
    }

    @Transactional
    public ProductExtensionResponse updateProductExtension(
            UUID productId, UpdateProductExtensionRequest request) {
        OrderRepository.ProductExtensionRow locked = repository.lockProductByIdForUpdate(productId)
                .orElseThrow(() -> MasterDataErrors.notFound("Product", productId));
        boolean target = Boolean.TRUE.equals(request.isExtension());
        if (locked.isExtension() == target) {
            return new ProductExtensionResponse(
                    locked.id(), locked.name(), locked.active(), locked.isExtension(), locked.updatedAt());
        }
        if (target && repository.existsDynamicValuesForProduct(productId)) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Cannot mark product as extension because dynamic values already exist for '"
                            + locked.name() + "'");
        }
        Instant now = Instant.now(clock);
        repository.updateProductExtension(productId, target, now);

        AuditDiff.DiffResult diff = AuditDiff.of(
                Map.of("isExtension", locked.isExtension()),
                Map.of("isExtension", target));
        auditService.record(AuditEvent.of(
                AuditAction.UPDATE,
                "product",
                productId.toString(),
                null,
                diff.oldValue(),
                diff.newValue(),
                null));

        return new ProductExtensionResponse(locked.id(), locked.name(), locked.active(), target, now);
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
