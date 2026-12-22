package com.velan.production.order.internal.application;

import com.velan.production.execution.api.DailyPriorityAutoClosePort;
import com.velan.production.execution.api.SizeCardDeliveredGuard;
import com.velan.production.order.api.CancelRecordRequest;
import com.velan.production.order.api.CreateSizeCardRequest;
import com.velan.production.order.api.SizeCardDetailResponse;
import com.velan.production.order.api.SizeCardProductLineRequest;
import com.velan.production.order.api.SizeCardStartReadinessResponse;
import com.velan.production.order.api.SizeCardStartRequest;
import com.velan.production.order.api.SizeCardStarted;
import com.velan.production.order.api.SizeCardSummaryResponse;
import com.velan.production.order.internal.domain.IntakeConstraints;
import com.velan.production.order.internal.domain.IntakeSource;
import com.velan.production.order.internal.domain.ProductNameNormalizer;
import com.velan.production.order.internal.domain.PurchaseOrder;
import com.velan.production.order.internal.domain.PurchaseOrderStatus;
import com.velan.production.order.internal.domain.ScStatus;
import com.velan.production.order.internal.domain.SizeCardHeader;
import com.velan.production.order.internal.domain.SizeCardProduct;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditDiff;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.CorrelationIdFilter;
import com.velan.production.shared.error.ErrorCode;
import com.velan.production.shared.error.MasterDataErrors;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.persistence.MasterDataQuerySupport;
import com.velan.production.shared.persistence.PageQuery;
import com.velan.production.shared.security.AuthenticatedUser;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
public class SizeCardService {

    private static final Set<String> ALLOWED_SORT_FIELDS =
            Set.of("scNumber", "poNumber", "status", "source", "createdAt", "updatedAt");

    private final OrderRepository repository;
    private final OrderProductResolver productResolver;
    private final SetProductSplitter setProductSplitter;
    private final PieceGenerationService pieceGenerationService;
    private final MaterialUnblockService materialUnblockService;
    private final DailyPriorityAutoClosePort dailyPriorityAutoClosePort;
    private final AuditService auditService;
    private final ApplicationEventPublisher eventPublisher;
    private final Clock clock;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate jdbc;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private SizeCardDeliveredGuard sizeCardDeliveredGuard;

    @Autowired
    public SizeCardService(
            OrderRepository repository,
            OrderProductResolver productResolver,
            SetProductSplitter setProductSplitter,
            PieceGenerationService pieceGenerationService,
            ObjectProvider<MaterialUnblockService> materialUnblockServiceProvider,
            ObjectProvider<DailyPriorityAutoClosePort> dailyPriorityAutoClosePortProvider,
            AuditService auditService,
            ApplicationEventPublisher eventPublisher,
            ObjectProvider<Clock> clockProvider) {
        this.repository = repository;
        this.productResolver = productResolver;
        this.setProductSplitter = setProductSplitter;
        this.pieceGenerationService = pieceGenerationService;
        this.materialUnblockService = materialUnblockServiceProvider != null
                ? materialUnblockServiceProvider.getIfAvailable()
                : null;
        this.dailyPriorityAutoClosePort = dailyPriorityAutoClosePortProvider != null
                ? dailyPriorityAutoClosePortProvider.getIfAvailable()
                : null;
        this.auditService = auditService;
        this.eventPublisher = eventPublisher;
        this.clock = clockProvider.getIfAvailable(Clock::systemUTC);
    }

    public SizeCardService(
            OrderRepository repository,
            OrderProductResolver productResolver,
            SetProductSplitter setProductSplitter,
            PieceGenerationService pieceGenerationService,
            ObjectProvider<MaterialUnblockService> materialUnblockServiceProvider,
            AuditService auditService,
            ApplicationEventPublisher eventPublisher,
            ObjectProvider<Clock> clockProvider) {
        this(repository, productResolver, setProductSplitter, pieceGenerationService,
                materialUnblockServiceProvider, null, auditService, eventPublisher, clockProvider);
    }

    public SizeCardService(
            OrderRepository repository,
            OrderProductResolver productResolver,
            SetProductSplitter setProductSplitter,
            PieceGenerationService pieceGenerationService,
            AuditService auditService,
            ApplicationEventPublisher eventPublisher,
            ObjectProvider<Clock> clockProvider) {
        this(repository, productResolver, setProductSplitter, pieceGenerationService,
                null, auditService, eventPublisher, clockProvider);
    }

    public SizeCardService(
            OrderRepository repository,
            OrderProductResolver productResolver,
            SetProductSplitter setProductSplitter,
            AuditService auditService,
            ApplicationEventPublisher eventPublisher,
            ObjectProvider<Clock> clockProvider) {
        this(repository, productResolver, setProductSplitter,
                new PieceGenerationService(repository, auditService),
                auditService, eventPublisher, clockProvider);
    }

    public SizeCardService(
            OrderRepository repository,
            OrderProductResolver productResolver,
            AuditService auditService,
            ApplicationEventPublisher eventPublisher,
            ObjectProvider<Clock> clockProvider) {
        this(repository, productResolver, new SetProductSplitter(),
                new PieceGenerationService(repository, auditService),
                auditService, eventPublisher, clockProvider);
    }

    @Transactional
    public SizeCardDetailResponse createManual(CreateSizeCardRequest request) {
        UUID poId = request.poId();
        PurchaseOrder po = repository.lockPurchaseOrderForUpdate(poId)
                .orElseThrow(() -> MasterDataErrors.notFound("PurchaseOrder", poId));
        if (po.status() != PurchaseOrderStatus.ACTIVE) {
            throw MasterDataErrors.businessRule("Cannot add a Size Card to a cancelled Purchase Order");
        }

        long activeCount = repository.countNonCancelledSizeCardsByPoId(poId);
        if (activeCount >= IntakeConstraints.MAX_SIZE_CARDS_PER_PO) {
            throw MasterDataErrors.businessRule(
                    "Purchase order has reached the maximum of "
                            + IntakeConstraints.MAX_SIZE_CARDS_PER_PO + " non-cancelled Size Cards");
        }

        String scNumber = request.scNumber().trim();
        if (repository.existsSizeCardByNumberNormalized(scNumber)) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Size Card number already exists: " + scNumber);
        }

        List<SizeCardProductLineRequest> lines = request.products() == null ? List.of() : request.products();
        validateUniqueProductNames(lines);
        List<SetProductSplitter.SplitProduct> splitLines = setProductSplitter.split(
                lines.stream()
                        .map(line -> new SetProductSplitter.LineInput(
                                line.productName(),
                                line.quantity(),
                                Boolean.TRUE.equals(line.set())))
                        .toList());
        if (splitLines.size() > IntakeConstraints.MAX_PRODUCTS_PER_SIZE_CARD) {
            throw MasterDataErrors.businessRule(
                    "Size Card cannot exceed " + IntakeConstraints.MAX_PRODUCTS_PER_SIZE_CARD + " products");
        }

        UUID actorId = currentUserId();
        Instant now = Instant.now(clock);
        SizeCardHeader sc = SizeCardHeader.createManual(UUID.randomUUID(), scNumber, poId, actorId, now);
        try {
            repository.insertSizeCard(sc);
        } catch (DuplicateKeyException ex) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Size Card number already exists: " + scNumber);
        }

        AuditDiff.DiffResult scDiff = AuditDiff.of(
                null,
                Map.of("scNumber", sc.scNumber(), "poId", poId.toString(), "status", sc.status().name()));
        auditService.record(AuditEvent.of(
                AuditAction.CREATE,
                "size_card",
                sc.id().toString(),
                sc.id(),
                scDiff.oldValue(),
                scDiff.newValue(),
                null));

        if (!splitLines.isEmpty()) {
            boolean confirmCreateNew = Boolean.TRUE.equals(request.confirmCreateNew());
            List<String> rawNames = splitLines.stream().map(line -> line.productName()).toList();
            List<UUID> productIds = productResolver.resolveAllForBatch(rawNames, confirmCreateNew, sc.id(), now);
            for (int i = 0; i < splitLines.size(); i++) {
                SetProductSplitter.SplitProduct line = splitLines.get(i);
                UUID productId = productIds.get(i);
                SizeCardProduct item = new SizeCardProduct(
                        UUID.randomUUID(),
                        sc.id(),
                        productId,
                        line.quantity(),
                        0L,
                        now,
                        now);
                repository.insertSizeCardProduct(item);

                AuditDiff.DiffResult itemDiff = AuditDiff.of(
                        null,
                        Map.of("productId", productId.toString(), "quantity", item.quantity()));
                auditService.record(AuditEvent.of(
                        AuditAction.CREATE,
                        "size_card_product",
                        item.id().toString(),
                        sc.id(),
                        itemDiff.oldValue(),
                        itemDiff.newValue(),
                        null));
            }
        }

        return repository.findSizeCardDetail(sc.id())
                .orElseThrow(() -> MasterDataErrors.notFound("SizeCard", sc.id()));
    }

    @Transactional(readOnly = true)
    public PageQuery.PageResult<SizeCardSummaryResponse> list(
            Integer page, Integer size, String sort, ScStatus status, UUID poId, IntakeSource source, String q) {
        PageQuery pq = MasterDataQuerySupport.buildPageQuery(page, size, sort, ALLOWED_SORT_FIELDS);
        return repository.listSizeCards(pq, status, poId, source, q);
    }

    @Transactional(readOnly = true)
    public SizeCardDetailResponse updateDraft(UUID scId, CreateSizeCardRequest request) {
        validateUniqueProductNames(request.products());
        SizeCardDetailResponse detail = getDetail(scId);
        if (detail.status() == null || !"DRAFT_INTAKE".equals(detail.status().name())) {
            throw new ConflictException(ErrorCode.ERR_CONFLICT, "Only DRAFT_INTAKE size cards can be edited");
        }
        if (jdbc != null && request.products() != null) {
            List<String> keepNames = request.products().stream()
                    .map(p -> p.productName() != null ? p.productName().trim() : "")
                    .filter(s -> !s.isEmpty())
                    .toList();
            if (!keepNames.isEmpty()) {
                jdbc.update("""
                        DELETE FROM sc_products sp
                        USING products pr
                        WHERE sp.product_id = pr.id
                          AND sp.sc_id = :scId
                          AND pr.name NOT IN (:keepNames)
                        """, new org.springframework.jdbc.core.namedparam.MapSqlParameterSource()
                        .addValue("scId", scId)
                        .addValue("keepNames", keepNames));
            }
        }
        return getDetail(scId);
    }

    private void validateUniqueProductNames(List<SizeCardProductLineRequest> lines) {
        if (lines == null || lines.isEmpty()) {
            return;
        }
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (SizeCardProductLineRequest line : lines) {
            if (line == null || line.productName() == null || line.productName().isBlank()) {
                continue;
            }
            String normalized = ProductNameNormalizer.normalize(line.productName());
            if (!seen.add(normalized)) {
                throw new ValidationException(
                        "Duplicate product or sub-product name in Size Card: \""
                                + line.productName().trim()
                                + "\". A sub-product cannot have the same name as the main product or another sub-product.");
            }
        }
    }

    public SizeCardDetailResponse getDetail(UUID scId) {
        return repository.findSizeCardDetail(scId)
                .orElseThrow(() -> MasterDataErrors.notFound("SizeCard", scId));
    }

    @Transactional(readOnly = true)
    public SizeCardStartReadinessResponse getStartReadiness(UUID scId) {
        SizeCardHeader sc = repository.findSizeCardById(scId)
                .orElseThrow(() -> MasterDataErrors.notFound("SizeCard", scId));
        return evaluateStartReadiness(sc, false);
    }

    @Transactional
    public SizeCardDetailResponse startProduction(UUID scId, SizeCardStartRequest request) {
        // Lock sc_products in ascending id order BEFORE sc_headers so lock order matches
        // ProductTemplateSelectionService and TemplateApplyService (sc_products -> sc_headers FK), preventing deadlocks.
        repository.findScProductsOrdered(scId, true);
        SizeCardHeader sc = repository.lockSizeCardForUpdate(scId)
                .orElseThrow(() -> MasterDataErrors.notFound("SizeCard", scId));

        if (sc.status() != ScStatus.DRAFT_INTAKE) {
            throw MasterDataErrors.businessRule(
                    "Only DRAFT_INTAKE Size Cards can start production (current status: " + sc.status() + ")");
        }
        if (sc.version() != request.version()) {
            throw MasterDataErrors.staleVersion("SizeCard", scId);
        }

        SizeCardStartReadinessResponse readiness = evaluateStartReadiness(sc, false);
        if (!readiness.ready()) {
            List<String> allReasons = new ArrayList<>(readiness.headerReasons());
            for (SizeCardStartReadinessResponse.ProductStartReadiness pr : readiness.products()) {
                if (!pr.ready()) {
                    allReasons.add(pr.productName() + ": " + String.join("; ", pr.reasons()));
                }
            }
            throw MasterDataErrors.businessRule(
                    "Size Card cannot start production: " + String.join(" | ", allReasons));
        }

        UUID actorId = currentUserId();
        Instant now = Instant.now(clock);
        int updated = repository.markSizeCardActive(scId, request.version(), now);
        if (updated == 0) {
            throw MasterDataErrors.staleVersion("SizeCard", scId);
        }

        AuditDiff.DiffResult diff = AuditDiff.of(
                Map.of("status", sc.status().name()),
                Map.of("status", ScStatus.ACTIVE.name()));
        auditService.record(AuditEvent.of(
                AuditAction.STATUS_CHANGE,
                "size_card",
                scId.toString(),
                scId,
                diff.oldValue(),
                diff.newValue(),
                null));

        pieceGenerationService.generateForSizeCard(scId, actorId, now);
        if (materialUnblockService != null) {
            materialUnblockService.unblockIssuedProductsAtStart(scId, actorId, now);
        }

        publishAfterCommit(new SizeCardStarted(sc.id(), sc.scNumber(), actorId, now));

        return repository.findSizeCardDetail(scId)
                .orElseThrow(() -> MasterDataErrors.notFound("SizeCard", scId));
    }

    @Transactional
    public SizeCardDetailResponse cancel(UUID scId, CancelRecordRequest request) {
        if (sizeCardDeliveredGuard != null) {
            sizeCardDeliveredGuard.assertNotDelivered(scId);
        }
        // Unified lock order: sc_products (ascending id) -> sc_headers
        repository.findScProductsOrdered(scId, true);
        SizeCardHeader sc = repository.lockSizeCardForUpdate(scId)
                .orElseThrow(() -> MasterDataErrors.notFound("SizeCard", scId));

        if (sc.status() == ScStatus.CANCELLED || sc.status() == ScStatus.ARCHIVED) {
            throw MasterDataErrors.businessRule(
                    "Cannot cancel Size Card in status " + sc.status());
        }
        if (sc.version() != request.version()) {
            throw MasterDataErrors.staleVersion("SizeCard", scId);
        }
        String trimmedReason = request.reason() == null ? "" : request.reason().trim();
        if (trimmedReason.length() < IntakeConstraints.CANCEL_REASON_MIN_LENGTH) {
            throw new ValidationException("Cancellation reason must be more than 10 characters");
        }

        UUID actorId = currentUserId();
        Instant now = Instant.now(clock);
        int updated = repository.cancelSizeCard(scId, trimmedReason, actorId, now, request.version());
        if (updated == 0) {
            throw MasterDataErrors.staleVersion("SizeCard", scId);
        }

        if (sc.status() == ScStatus.ACTIVE) {
            repository.cascadeCancelPiecesAndOperations(scId, actorId, now, trimmedReason);
        }
        if (dailyPriorityAutoClosePort != null) {
            dailyPriorityAutoClosePort.closeForSizeCardCancel(
                    scId, actorId, MDC.get(CorrelationIdFilter.MDC_KEY));
        }

        AuditDiff.DiffResult diff = AuditDiff.of(
                Map.of("status", sc.status().name()),
                Map.of("status", ScStatus.CANCELLED.name()));
        auditService.record(AuditEvent.of(
                AuditAction.CANCELLATION,
                "size_card",
                scId.toString(),
                scId,
                diff.oldValue(),
                diff.newValue(),
                trimmedReason));

        return repository.findSizeCardDetail(scId)
                .orElseThrow(() -> MasterDataErrors.notFound("SizeCard", scId));
    }

    private SizeCardStartReadinessResponse evaluateStartReadiness(SizeCardHeader sc, boolean lockProducts) {
        List<String> headerReasons = new ArrayList<>();
        if (sc.status() != ScStatus.DRAFT_INTAKE) {
            headerReasons.add("Size Card status is " + sc.status() + "; must be DRAFT_INTAKE");
        }

        List<OrderRepository.ScProductLockItem> products = repository.findScProductsOrdered(sc.id(), lockProducts);
        if (products.isEmpty()) {
            headerReasons.add("Size Card must have at least 1 product");
        }

        List<OrderRepository.FrozenStepReadinessRow> allSteps = repository.findFrozenStepsForStartReadiness(sc.id());
        Map<UUID, List<OrderRepository.FrozenStepReadinessRow>> stepsByProduct = new LinkedHashMap<>();
        for (OrderRepository.FrozenStepReadinessRow step : allSteps) {
            stepsByProduct.computeIfAbsent(step.scProductId(), k -> new ArrayList<>()).add(step);
        }

        List<SizeCardStartReadinessResponse.ProductStartReadiness> productReadinessList = new ArrayList<>(products.size());
        boolean allProductsReady = true;

        for (OrderRepository.ScProductLockItem product : products) {
            List<OrderRepository.FrozenStepReadinessRow> steps =
                    stepsByProduct.getOrDefault(product.scProductId(), List.of());
            List<String> reasons = new ArrayList<>();
            UUID templateId = null;
            boolean hasDesign = false;
            boolean hasRm = false;
            int opCount = 0;
            Set<String> inactiveOpCodes = new LinkedHashSet<>();

            for (OrderRepository.FrozenStepReadinessRow step : steps) {
                if (templateId == null && step.sourceTemplateId() != null) {
                    templateId = step.sourceTemplateId();
                }
                if ("DESIGN".equals(step.nodeType())) {
                    hasDesign = true;
                } else if ("RM".equals(step.nodeType())) {
                    hasRm = true;
                } else if ("OPERATION".equals(step.nodeType()) || "QC".equals(step.nodeType())) {
                    opCount++;
                    if (Boolean.FALSE.equals(step.operationActive())) {
                        inactiveOpCodes.add(step.operationCode() != null ? step.operationCode() : String.valueOf(step.operationId()));
                    }
                }
            }

            if (steps.isEmpty() || opCount == 0) {
                reasons.add("No process template steps selected");
            }
            if (!steps.isEmpty() && !hasDesign) {
                reasons.add("Missing DESIGN tracking node");
            }
            if (!steps.isEmpty() && !hasRm) {
                reasons.add("Missing RM tracking node");
            }
            if (!inactiveOpCodes.isEmpty()) {
                reasons.add("Frozen steps reference inactive operation(s): " + String.join(", ", inactiveOpCodes));
            }
            if (!product.designConfirmed()) {
                reasons.add("Design is not confirmed");
            }
            if (!product.materialIssued()) {
                reasons.add("RM is not issued");
            }

            boolean productReady = reasons.isEmpty();
            if (!productReady) {
                allProductsReady = false;
            }
            productReadinessList.add(new SizeCardStartReadinessResponse.ProductStartReadiness(
                    product.scProductId(),
                    product.productId(),
                    product.productName(),
                    templateId,
                    productReady,
                    reasons));
        }

        boolean ready = headerReasons.isEmpty() && allProductsReady;
        return new SizeCardStartReadinessResponse(
                sc.id(),
                sc.scNumber(),
                sc.status(),
                ready,
                headerReasons,
                productReadinessList);
    }

    private void publishAfterCommit(SizeCardStarted event) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    eventPublisher.publishEvent(event);
                }
            });
        } else {
            eventPublisher.publishEvent(event);
        }
    }

    private static UUID currentUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof AuthenticatedUser user) {
            return user.userId();
        }
        return AuditService.SYSTEM_ACTOR_ID;
    }
}
