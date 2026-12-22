package com.velan.production.order.internal.application;

import com.velan.production.order.api.CancelRecordRequest;
import com.velan.production.order.api.CreatePurchaseOrderRequest;
import com.velan.production.order.api.CreatePurchaseOrderWithSizeCardsRequest;
import com.velan.production.order.api.CreateSizeCardRequest;
import com.velan.production.order.api.PurchaseOrderDetailResponse;
import com.velan.production.order.api.PurchaseOrderSummaryResponse;
import com.velan.production.order.internal.domain.IntakeConstraints;
import com.velan.production.order.internal.domain.PurchaseOrder;
import com.velan.production.order.internal.domain.PurchaseOrderStatus;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditDiff;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ErrorCode;
import com.velan.production.shared.error.MasterDataErrors;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.persistence.MasterDataQuerySupport;
import com.velan.production.shared.persistence.PageQuery;
import com.velan.production.shared.security.AuthenticatedUser;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PurchaseOrderService {

    private static final Set<String> ALLOWED_SORT_FIELDS = Set.of("poNumber", "status", "createdAt", "updatedAt");

    private final OrderRepository repository;
    private final SizeCardService sizeCardService;
    private final AuditService auditService;
    private final Clock clock;

    @org.springframework.beans.factory.annotation.Autowired
    public PurchaseOrderService(
            OrderRepository repository,
            SizeCardService sizeCardService,
            AuditService auditService,
            ObjectProvider<Clock> clockProvider) {
        this.repository = repository;
        this.sizeCardService = sizeCardService;
        this.auditService = auditService;
        this.clock = clockProvider.getIfAvailable(Clock::systemUTC);
    }

    public PurchaseOrderService(
            OrderRepository repository,
            AuditService auditService,
            ObjectProvider<Clock> clockProvider) {
        this(repository, null, auditService, clockProvider);
    }

    @Transactional
    public PurchaseOrderDetailResponse createManual(CreatePurchaseOrderRequest request) {
        String poNumber = request.poNumber().trim();
        if (repository.existsPurchaseOrderByNumberNormalized(poNumber)) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Purchase order number already exists: " + poNumber);
        }

        UUID actorId = currentUserId();
        Instant now = Instant.now(clock);
        PurchaseOrder po = PurchaseOrder.createManual(UUID.randomUUID(), poNumber, actorId, now);
        try {
            repository.insertPurchaseOrder(po);
        } catch (DuplicateKeyException ex) {
            throw new ConflictException(
                    ErrorCode.ERR_CONFLICT,
                    "Purchase order number already exists: " + poNumber);
        }

        AuditDiff.DiffResult diff = AuditDiff.of(
                null,
                Map.of("poNumber", po.poNumber(), "source", po.source().name(), "status", po.status().name()));
        auditService.record(AuditEvent.of(
                AuditAction.CREATE,
                "purchase_order",
                po.id().toString(),
                null,
                diff.oldValue(),
                diff.newValue(),
                null));

        return repository.findPurchaseOrderDetail(po.id())
                .orElseThrow(() -> MasterDataErrors.notFound("PurchaseOrder", po.id()));
    }

    @Transactional
    public PurchaseOrderDetailResponse createManualWithSizeCards(CreatePurchaseOrderWithSizeCardsRequest request) {
        PurchaseOrderDetailResponse po = createManual(new CreatePurchaseOrderRequest(request.poNumber()));
        for (CreatePurchaseOrderWithSizeCardsRequest.SizeCardItem scItem : request.sizeCards()) {
            sizeCardService.createManual(new CreateSizeCardRequest(
                    scItem.scNumber(),
                    po.id(),
                    scItem.products(),
                    scItem.confirmCreateNew()));
        }
        return getDetail(po.id());
    }

    @Transactional(readOnly = true)
    public PageQuery.PageResult<PurchaseOrderSummaryResponse> list(
            Integer page, Integer size, String sort, PurchaseOrderStatus status, String q) {
        PageQuery pq = MasterDataQuerySupport.buildPageQuery(page, size, sort, ALLOWED_SORT_FIELDS);
        return repository.listPurchaseOrders(pq, status, q);
    }

    @Transactional(readOnly = true)
    public PurchaseOrderDetailResponse getDetail(UUID poId) {
        return repository.findPurchaseOrderDetail(poId)
                .orElseThrow(() -> MasterDataErrors.notFound("PurchaseOrder", poId));
    }

    @Transactional
    public PurchaseOrderDetailResponse cancel(UUID poId, CancelRecordRequest request) {
        PurchaseOrder po = repository.lockPurchaseOrderForUpdate(poId)
                .orElseThrow(() -> MasterDataErrors.notFound("PurchaseOrder", poId));
        if (po.status() == PurchaseOrderStatus.CANCELLED) {
            throw MasterDataErrors.businessRule("Purchase order is already cancelled");
        }
        if (po.version() != request.version()) {
            throw MasterDataErrors.staleVersion("PurchaseOrder", poId);
        }
        String trimmedReason = request.reason() == null ? "" : request.reason().trim();
        if (trimmedReason.length() < IntakeConstraints.CANCEL_REASON_MIN_LENGTH) {
            throw new ValidationException("Cancellation reason must be more than 10 characters");
        }

        long activeSizeCards = repository.countNonCancelledSizeCardsByPoId(poId);
        if (activeSizeCards > 0) {
            throw MasterDataErrors.businessRule(
                    "Cannot cancel Purchase Order while " + activeSizeCards + " non-cancelled Size Card(s) exist");
        }

        UUID actorId = currentUserId();
        Instant now = Instant.now(clock);
        int updated = repository.cancelPurchaseOrder(poId, trimmedReason, actorId, now, request.version());
        if (updated == 0) {
            throw MasterDataErrors.staleVersion("PurchaseOrder", poId);
        }

        AuditDiff.DiffResult diff = AuditDiff.of(
                Map.of("status", po.status().name()),
                Map.of("status", PurchaseOrderStatus.CANCELLED.name()));
        auditService.record(AuditEvent.of(
                AuditAction.CANCELLATION,
                "purchase_order",
                poId.toString(),
                null,
                diff.oldValue(),
                diff.newValue(),
                trimmedReason));

        return repository.findPurchaseOrderDetail(poId)
                .orElseThrow(() -> MasterDataErrors.notFound("PurchaseOrder", poId));
    }

    private static UUID currentUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof AuthenticatedUser user) {
            return user.userId();
        }
        return AuditService.SYSTEM_ACTOR_ID;
    }
}
