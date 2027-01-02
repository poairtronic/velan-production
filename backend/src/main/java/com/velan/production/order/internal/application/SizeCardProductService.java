package com.velan.production.order.internal.application;

import com.velan.production.order.api.AddSizeCardProductRequest;
import com.velan.production.order.api.ConvertSizeCardProductToSetRequest;
import com.velan.production.order.api.ProductResolveResponse;
import com.velan.production.order.api.SizeCardProductResponse;
import com.velan.production.order.api.UpdateSizeCardProductRequest;
import com.velan.production.order.internal.domain.IntakeConstraints;
import com.velan.production.order.internal.domain.ProductNameNormalizer;
import com.velan.production.order.internal.domain.ScStatus;
import com.velan.production.order.internal.domain.SetHalf;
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

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate jdbcTemplate;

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
    public SizeCardProductResponse convertToSet(
            UUID scId, UUID scProductId, ConvertSizeCardProductToSetRequest request) {
        // Unified lock order: sc_products (ascending id) -> sc_headers
        repository.findScProductsOrdered(scId, true);
        lockAndRequireEditable(scId);

        OrderRepository.RmScProductRow existing = repository.findRmScProduct(scId, scProductId)
                .orElseThrow(() -> MasterDataErrors.notFound("SizeCardProduct", scProductId));
        if (existing.version() != request.version()) {
            throw MasterDataErrors.staleVersion("SizeCardProduct", scProductId);
        }

        boolean hasStartedOps = repository.hasStartedOperationOnProduct(scProductId);
        long currentCount = repository.countProductsByScId(scId);
        List<SetProductSplitter.SplitProduct> splitLines = ConvertToSetValidator.validateAndSplit(
                existing.productName(),
                existing.quantity(),
                existing.rmItemId(),
                existing.setHalf(),
                hasStartedOps,
                currentCount,
                setProductSplitter);

        Instant now = Instant.now(clock);
        List<String> derivedNames = splitLines.stream().map(sp -> sp.productName()).toList();
        List<UUID> productIds = productResolver.resolveAllForBatch(derivedNames, true, scId, now);

        for (int i = 0; i < splitLines.size(); i++) {
            if (repository.existsProductOnSizeCard(scId, productIds.get(i), scProductId)) {
                throw new ConflictException(
                        ErrorCode.ERR_CONFLICT,
                        "Product is already on this Size Card: " + splitLines.get(i).productName());
            }
        }

        boolean confirmOverwrite = Boolean.TRUE.equals(request.confirmOverwriteDynamicValues());
        List<OrderRepository.DeletedDynamicValueAuditRow> dynamicValuesToDelete =
                DynamicValueWipeAuditSupport.requireConfirmationIfDynamicValuesExist(
                        repository,
                        scId,
                        scProductId,
                        confirmOverwrite,
                        "Converting product to set");
        Optional<UUID> oldTemplateId = repository.findSelectedTemplateIdForProduct(scProductId);
        if (oldTemplateId.isPresent() && dynamicValuesToDelete.isEmpty() && !confirmOverwrite) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Converting product to set will clear the selected process template; "
                            + "pass confirmOverwriteDynamicValues=true to proceed");
        }

        int deleted = repository.deleteSizeCardProductWithTemplateSnapshot(scId, scProductId, request.version());
        if (deleted == 0) {
            throw MasterDataErrors.staleVersion("SizeCardProduct", scProductId);
        }

        SizeCardProduct hmItem = new SizeCardProduct(
                UUID.randomUUID(), scId, productIds.get(0), splitLines.get(0).quantity(), 0L, now, now);
        SizeCardProduct lmItem = new SizeCardProduct(
                UUID.randomUUID(), scId, productIds.get(1), splitLines.get(1).quantity(), 0L, now, now);
        List<OrderRepository.RmSizeCardProductInsert> inserts = List.of(
                new OrderRepository.RmSizeCardProductInsert(hmItem, existing.rmItemId(), SetHalf.HM),
                new OrderRepository.RmSizeCardProductInsert(lmItem, existing.rmItemId(), SetHalf.LM));
        try {
            repository.insertRmSizeCardProductsBatch(inserts);
        } catch (DuplicateKeyException ex) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Set half product already exists on this Size Card");
        }

        AuditDiff.DiffResult deleteDiff = AuditDiff.of(
                Map.of(
                        "productId", existing.productId().toString(),
                        "productName", existing.productName(),
                        "quantity", existing.quantity(),
                        "rmItemId", existing.rmItemId()),
                null);
        auditService.record(AuditEvent.of(
                AuditAction.DELETE,
                "size_card_product",
                scProductId.toString(),
                scId,
                deleteDiff.oldValue(),
                deleteDiff.newValue(),
                "Converted RM product line to set (HM/LM)"));

        if (oldTemplateId.isPresent()) {
            auditService.record(AuditEvent.of(
                    AuditAction.DELETE,
                    "size_card_product_template",
                    scProductId.toString(),
                    scId,
                    Map.of(
                            "productId", existing.productId().toString(),
                            "templateId", oldTemplateId.get().toString()),
                    null,
                    "Converted RM product line to set with confirmOverwriteDynamicValues=true"));
        }
        DynamicValueWipeAuditSupport.recordDeletedValuesAudit(
                auditService,
                scId,
                scProductId,
                existing.productId(),
                existing.productName(),
                dynamicValuesToDelete,
                "Converted RM product line to set with confirmOverwriteDynamicValues=true");

        for (OrderRepository.RmSizeCardProductInsert ins : inserts) {
            AuditDiff.DiffResult addDiff = AuditDiff.of(
                    null,
                    Map.of(
                            "productId", ins.product().productId().toString(),
                            "quantity", ins.product().quantity(),
                            "rmItemId", ins.rmItemId(),
                            "setHalf", ins.setHalf().name(),
                            "convertedFromScProductId", scProductId.toString()));
            auditService.record(AuditEvent.of(
                    AuditAction.CREATE,
                    "size_card_product",
                    ins.product().id().toString(),
                    scId,
                    addDiff.oldValue(),
                    addDiff.newValue(),
                    "Converted RM product line to set"));
        }

        SizeCardProductResponse hm = repository.findSizeCardProductResponse(scId, hmItem.id())
                .orElseThrow(() -> MasterDataErrors.notFound("SizeCardProduct", hmItem.id()));
        SizeCardProductResponse lm = repository.findSizeCardProductResponse(scId, lmItem.id())
                .orElseThrow(() -> MasterDataErrors.notFound("SizeCardProduct", lmItem.id()));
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

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private org.springframework.context.ApplicationEventPublisher autoStartEventPublisher;

    @Transactional
    public void confirmDesign(UUID scId, UUID scProductId) {
        lockAndRequireProductEditable(scId, scProductId);
        repository.findSizeCardProduct(scId, scProductId)
                .orElseThrow(() -> MasterDataErrors.notFound("SizeCardProduct", scProductId));
        if (repository.findSelectedTemplateIdForProduct(scProductId).isEmpty()) {
            throw MasterDataErrors.businessRule(
                    "Select an active Process Template before confirming design");
        }
        repository.confirmScProductDesign(scId, scProductId, Instant.now(clock));
        if (autoStartEventPublisher != null) {
            autoStartEventPublisher.publishEvent(new AutoStartProductionService.AutoStartSizeCardRequestedEvent(scId));
        }
    }

    @Transactional
    public void reopenDesign(UUID scId, UUID scProductId) {
        lockAndRequireProductEditable(scId, scProductId);
        repository.findSizeCardProduct(scId, scProductId)
                .orElseThrow(() -> MasterDataErrors.notFound("SizeCardProduct", scProductId));
        repository.clearScProductDesignConfirmed(scId, scProductId, Instant.now(clock));
    }

    @Transactional
    public void confirmAllDesigns(UUID scId) {
        lockAndRequireEditable(scId);
        List<OrderRepository.ScProductLockItem> products = repository.findScProductsOrdered(scId, true);
        if (products.isEmpty()) {
            throw new ValidationException("Size Card has no products to confirm");
        }
        List<String> missing = new java.util.ArrayList<>();
        for (OrderRepository.ScProductLockItem sp : products) {
            if (!isProductStock(sp.scProductId()) && repository.findSelectedTemplateIdForProduct(sp.scProductId()).isEmpty()) {
                missing.add(sp.productName() != null && !sp.productName().isBlank()
                        ? sp.productName()
                        : sp.scProductId().toString());
            }
        }
        if (!missing.isEmpty()) {
            throw new ValidationException(
                    "Select an active Process Template for all products before saving: "
                            + String.join(", ", missing));
        }
        Instant now = Instant.now(clock);
        for (OrderRepository.ScProductLockItem sp : products) {
            repository.confirmScProductDesign(scId, sp.scProductId(), now);
        }
        if (autoStartEventPublisher != null) {
            autoStartEventPublisher.publishEvent(new AutoStartProductionService.AutoStartSizeCardRequestedEvent(scId));
        }
    }

    @Transactional
    public void setProductStock(UUID scId, UUID scProductId, boolean isStock) {
        lockAndRequireEditable(scId);
        repository.findSizeCardProduct(scId, scProductId)
                .orElseThrow(() -> MasterDataErrors.notFound("SizeCardProduct", scProductId));
        Instant now = Instant.now(clock);
        if (jdbcTemplate != null) {
            jdbcTemplate.update("""
                    UPDATE sc_products
                    SET is_stock = :isStock,
                        design_confirmed = :isStock,
                        updated_at = NOW()
                    WHERE sc_id = :scId AND id = :scProductId
                    """, new org.springframework.jdbc.core.namedparam.MapSqlParameterSource()
                    .addValue("isStock", isStock)
                    .addValue("scId", scId)
                    .addValue("scProductId", scProductId));
        } else if (isStock) {
            repository.confirmScProductDesign(scId, scProductId, now);
        }
    }

    private boolean isProductStock(UUID scProductId) {
        if (jdbcTemplate == null) {
            return false;
        }
        Boolean val = jdbcTemplate.queryForObject(
                "SELECT is_stock FROM sc_products WHERE id = :id",
                new org.springframework.jdbc.core.namedparam.MapSqlParameterSource("id", scProductId),
                Boolean.class);
        return Boolean.TRUE.equals(val);
    }

    @Transactional
    public void saveDesignDraft(UUID scId) {
        lockAndRequireEditable(scId);
        List<OrderRepository.ScProductLockItem> products = repository.findScProductsOrdered(scId, true);
        Instant now = Instant.now(clock);
        for (OrderRepository.ScProductLockItem sp : products) {
            repository.clearScProductDesignConfirmed(scId, sp.scProductId(), now);
        }
    }

    private SizeCardHeader lockAndRequireProductEditable(UUID scId, UUID scProductId) {
        SizeCardHeader sc = repository.lockSizeCardForUpdate(scId)
                .orElseThrow(() -> MasterDataErrors.notFound("SizeCard", scId));
        if (sc.status() == ScStatus.CANCELLED || sc.status() == ScStatus.ARCHIVED) {
            throw MasterDataErrors.businessRule(
                    "Size Card in status " + sc.status() + " is read-only");
        }
        if (sc.status() == ScStatus.ACTIVE && repository.hasPiecesForProduct(scProductId)) {
            throw MasterDataErrors.businessRule(
                    "Product cannot be edited once pieces exist");
        }
        return sc;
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
